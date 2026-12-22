/*
 * 闪净 —— 基于 gkd-kit/gkd 修改 (GPL-3.0-only)
 *
 * 「规则编写助手」Android 实现：抓当前窗口节点树 + 真机试运行选择器。
 * 都读无障碍服务当前根节点，不经过规则引擎（助手是编辑工具，不该被规则状态影响）。
 */
package li.gkd.app.sjrule

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.launch
import app.shanjing.runtime.appScope
import li.gkd.app.META
import li.gkd.app.matching.query.A11yQueryContext
import li.gkd.app.service.A11yService
import app.shanjing.runtime.ShanjingToast
import li.gkd.selector.MatchOptions
import li.gkd.selector.Selector
import li.gkd.selector.SelectorCompileResult
import li.gkd.selector.SelectorEvaluation
import li.gkd.selector.SelectorEvaluationKind
import li.gkd.selector.SelectorObserver

private const val MAX_TREE_DEPTH = 14
private const val MAX_TREE_NODES = 400

/** 统计快照树的节点总数，用于点球后的 Toast 反馈。 */
private fun countNodes(node: PickedNode): Int =
    1 + node.children.sumOf(::countNodes)

/** 递归把无障碍节点转成快照树，限制深度与总数，避免大页面卡死。 */
private fun snapshotTree(
    node: AccessibilityNodeInfo,
    depth: Int,
    selfPackage: String?,
    counter: IntArray,
): PickedNode? {
    if (depth > MAX_TREE_DEPTH || counter[0] >= MAX_TREE_NODES) return null
    val rect = Rect()
    runCatching { node.getBoundsInScreen(rect) }.getOrNull() ?: return null
    counter[0]++

    val children = mutableListOf<PickedNode>()
    val count = runCatching { node.childCount }.getOrDefault(0)
    for (i in 0 until minOf(count, 40)) {
        val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
        snapshotTree(child, depth + 1, selfPackage, counter)?.let { children += it }
    }

    return PickedNode(
        depth = depth,
        className = node.className?.toString(),
        text = node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() },
        resId = node.viewIdResourceName,
        desc = node.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() },
        clickable = node.isClickable,
        longClickable = node.isLongClickable,
        left = rect.left,
        top = rect.top,
        right = rect.right,
        bottom = rect.bottom,
        children = children,
    )
}

actual suspend fun captureNodeTree(): List<PickedNode> {
    val service = A11yService.instance ?: return emptyList()
    val root = runCatching { service.windowNodeInfo }.getOrNull() ?: return emptyList()
    val tree = snapshotTree(root, 0, META.appId, intArrayOf(0)) ?: return emptyList()
    return listOf(tree)
}

/** 把一个命中的无障碍节点转成快照（不带子树），供 UI 展示。 */
private fun snapshotOne(node: AccessibilityNodeInfo): PickedNode {
    val rect = Rect()
    runCatching { node.getBoundsInScreen(rect) }
    return PickedNode(
        depth = 0,
        className = node.className?.toString(),
        text = node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() },
        resId = node.viewIdResourceName,
        desc = node.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() },
        clickable = node.isClickable,
        longClickable = node.isLongClickable,
        left = rect.left,
        top = rect.top,
        right = rect.right,
        bottom = rect.bottom,
    )
}

/** 把求值事件里的值安全地转成短文本：绝不调用任意节点的 toString。 */
private fun diagValue(value: Any?): String? =
    when (value) {
        null -> null
        is String -> value.take(60)
        is Boolean -> value.toString()
        is Number -> value.toString()
        else -> value.javaClass.simpleName
    }

private fun kindLabel(kind: SelectorEvaluationKind): String =
    when (kind) {
        SelectorEvaluationKind.Name -> "节点名"
        SelectorEvaluationKind.Comparison -> "属性比较"
        SelectorEvaluationKind.Logical -> "逻辑组合"
        SelectorEvaluationKind.Skipped -> "跳过"
        SelectorEvaluationKind.FastQueryScope -> "快查范围"
        SelectorEvaluationKind.NoCandidates -> "没有候选节点"
        SelectorEvaluationKind.SelectorShortCircuit -> "选择器短路"
        SelectorEvaluationKind.SelectorNot -> "排除条件"
        SelectorEvaluationKind.CachedFailure -> "缓存未命中"
        SelectorEvaluationKind.RelationExhausted -> "关系遍历耗尽"
        SelectorEvaluationKind.RelationSearch -> "关系查找"
        SelectorEvaluationKind.LimitReached -> "达到上限"
    }

/** 收集试运行每一步求值，转成可展示的诊断；只留有限条并去重，避免刷屏。 */
private class CollectDiagObserver : SelectorObserver<AccessibilityNodeInfo> {
    override val enabled = true
    private val items = mutableListOf<MatchDiag>()
    private val seen = HashSet<String>()

    override fun record(event: SelectorEvaluation<AccessibilityNodeInfo>) {
        if (items.size >= 24) return
        // Name/Logical 这类事件信息量低且重复多，只保留失败的比较和结构性原因。
        val informative =
            event.kind == SelectorEvaluationKind.Comparison ||
                event.kind == SelectorEvaluationKind.NoCandidates ||
                event.kind == SelectorEvaluationKind.RelationExhausted ||
                event.kind == SelectorEvaluationKind.SelectorNot ||
                event.kind == SelectorEvaluationKind.SelectorShortCircuit ||
                event.kind == SelectorEvaluationKind.LimitReached ||
                (event.kind == SelectorEvaluationKind.Name && event.matched == false)
        if (!informative) return
        val key = "${event.kind.key}|${event.expression}|${event.matched}|${event.left}|${event.right}"
        if (!seen.add(key)) return
        items +=
            MatchDiag(
                expression = event.expression.take(80),
                matched = event.matched,
                left = diagValue(event.left),
                right = diagValue(event.right),
                operator = event.operator,
                kindLabel = kindLabel(event.kind),
            )
    }

    fun snapshot(): List<MatchDiag> = items.toList()
}

actual suspend fun testSelectorOnScreen(source: String): SelectorTestResult {
    val selector =
        when (val compiled = Selector.compile(source)) {
            is SelectorCompileResult.Success -> compiled.value
            is SelectorCompileResult.Failure ->
                return SelectorTestResult.Error(compiled.error.message ?: "选择器语法错误")
        }
    val service = A11yService.instance ?: return SelectorTestResult.NoService
    val root = runCatching { service.windowNodeInfo }.getOrNull() ?: return SelectorTestResult.NoService
    return try {
        val context = A11yQueryContext(getRoot = { root }, interruptable = false)
        val observer = CollectDiagObserver()
        // 先试根节点自身，再向整棵树快查（querySingleSelector 内部已含 rootOnly + 快查回退）。
        val hit =
            context.querySelfOrSelectorExplained(
                root,
                selector,
                MatchOptions(fastQuery = true),
                observer,
            )
        if (hit == null) {
            SelectorTestResult.Miss(observer.snapshot())
        } else {
            SelectorTestResult.Hit(
                matched = listOf(snapshotOne(hit)),
                total = 1,
                diag = observer.snapshot(),
            )
        }
    } catch (e: Throwable) {
        SelectorTestResult.Error(e.message ?: "试运行出错")
    }
}

actual fun startSelectorToolBubble(readyHint: String, action: ToolBubbleAction): String? =
    SjPickerController.startTool(readyHint) {
        // 此刻前台正是用户切过去的目标应用。抓树/试运行必须在这一刻做，
        // 若等切回助手页再抓，前台变成闪净自己，抓到的就是错误窗口。
        appScope.launch {
            when (action) {
                ToolBubbleAction.CAPTURE_TREE -> {
                    val tree = captureNodeTree()
                    SelectorToolBridge.publish(action, tree = tree)
                    val count = tree.sumOf { countNodes(it) }
                    ShanjingToast.show(
                        if (count > 0) "已抓取 $count 个控件，返回闪净查看节点树"
                        else "没读到控件，请确认无障碍已开、点球时停在目标应用界面",
                    )
                }
                ToolBubbleAction.TEST_SELECTOR -> {
                    val result = testSelectorOnScreen(SelectorToolBridge.testSource)
                    SelectorToolBridge.publish(action, test = result)
                    val summary =
                        when (result) {
                            is SelectorTestResult.Hit -> "试运行命中 ${result.matched.size} 个节点，返回闪净查看诊断"
                            is SelectorTestResult.Miss -> "未命中，返回闪净看匹配诊断找原因"
                            is SelectorTestResult.Error -> "试运行出错：${result.message}"
                            SelectorTestResult.NoService -> "无障碍服务不可用"
                        }
                    ShanjingToast.show(summary)
                }
            }
        }
    }
