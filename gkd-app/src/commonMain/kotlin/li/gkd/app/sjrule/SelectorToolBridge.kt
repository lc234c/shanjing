/*
 * 闪净 —— 基于 gkd-kit/gkd 修改 (GPL-3.0-only)
 *
 * 规则编写助手「贴到目标界面操作」的结果回填通道。
 *
 * 助手页是普通 Compose 页，节点树/试运行却要读目标应用的前台界面，
 * 两者天然互斥。解法是复用一指的悬浮球：助手页请求放球后退出前台，
 * 用户在目标应用点球，androidMain 当场抓树/试运行（此刻前台正是目标应用），
 * 再把结果通过这个通道送回助手页。页面只观察结果流，不把 state 直接交给
 * 平台层，避免页面销毁后平台层还持有失效的 state 引用。
 */
package li.gkd.app.sjrule

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** 悬浮球点下后要执行的动作。 */
enum class ToolBubbleAction {
    CAPTURE_TREE,
    TEST_SELECTOR,
}

/** 悬浮球在目标界面抓到的结果，seq 用于区分 successive 两次，避免页面重复消费。 */
data class ToolBubbleResult(
    val seq: Long,
    val action: ToolBubbleAction,
    val tree: List<PickedNode>? = null,
    val test: SelectorTestResult? = null,
)

object SelectorToolBridge {
    private var seq = 0L
    private val _result = MutableStateFlow<ToolBubbleResult?>(null)
    val result: StateFlow<ToolBubbleResult?> = _result

    /** 当前结果序号，页面进入时可据此跳过历史结果，避免闪现上一次的内容。 */
    val currentSeq: Long get() = seq

    /** 试运行的选择器文本，助手页在放球前写入，平台层点球时读取。 */
    @Volatile
    var testSource: String = ""

    /** 平台层点球、抓完树/试运行后调用，把结果送回助手页。 */
    fun publish(
        action: ToolBubbleAction,
        tree: List<PickedNode>? = null,
        test: SelectorTestResult? = null,
    ) {
        _result.value = ToolBubbleResult(++seq, action, tree, test)
    }
}

/**
 * 请求放置「工具悬浮球」。返回 null 表示已放置，否则是给用户看的原因。
 * [readyHint] 是放球成功后的提示；[action] 决定点球后抓树还是试运行。
 */
expect fun startSelectorToolBubble(readyHint: String, action: ToolBubbleAction): String?
