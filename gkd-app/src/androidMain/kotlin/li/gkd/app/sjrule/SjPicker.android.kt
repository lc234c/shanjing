/*
 * 闪净 —— 基于 gkd-kit/gkd 修改 (GPL-3.0-only)
 *
 * 「点一下要跳过的按钮」的创建流程。
 *
 *   1. 规则页点右下角「＋」 → 屏幕右侧出现一个可拖动的小圆钮
 *   2. 切到目标应用、停在广告页（可以自由滚动），点小圆钮
 *   3. 整个界面被框出来，点哪个按钮就选中哪个
 *   4. 底部弹出一张卡：这个按钮靠什么认出来、有多稳、选错了怎么改
 *   5. 点「添加指法」→ 保存 → 卡片变成成功态，可以接着选下一个
 *
 * 三处设计针对的是「不懂自己在干什么」这个真问题：
 *
 *   · 框分三档，默认只画有文字 / 有 id / 明确可点的，屏幕不会糊成一片绿网；
 *     只剩类名和坐标的弱候选藏到「全部」里，因为它们本来就靠不住。
 *   · 选中后在卡片里把「规则靠什么认」逐条写出来（文字 / id / 位置），
 *     并且给出稳 / 一般 / 弱的判定——用户第一次知道自己建的东西有多结实。
 *   · 提供「换成外层」：广告 SDK 常把点击挂在父容器上，用户点的却是里面的
 *     文字节点。上溯一层往往就拿到带 id 的容器，比重新选一次省事得多。
 *
 * 实现上刻意不用 Compose：悬浮窗需要一个自己的 Window，而 ComposeView 要求
 * 挂 LifecycleOwner / SavedStateRegistryOwner，无障碍服务不是。原生 View 更稳，
 * 也不会因为组合重建把选择状态丢掉。
 */
package li.gkd.app.sjrule

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import app.shanjing.runtime.appScope
import li.gkd.app.META
import li.gkd.app.service.A11yService
import app.shanjing.runtime.ShanjingToast

actual fun startFingerRulePicker(): String? = SjPickerController.start()

/** 失效规则重选修复：采集后覆盖这条旧规则，而不是新建。 */
actual fun startFingerRuleReplace(spec: SjRuleSpec): String? =
    SjPickerController.startReplace(spec)

/** 任务组步骤抓取：采集结果回调给组编辑器，不落库到单条列表。 */
actual fun startFingerRuleCapture(onSpec: (SjRuleSpec) -> Unit): String? =
    SjPickerController.startCapture(onSpec)

/** 主色，与 SjColor.Green 保持一致（这里是原生 View 侧，不能引用 Compose 配色） */
private const val ACCENT = 0xFF1B713D.toInt()

/** 候选上限。排序改了之后真按钮集中在前面，240 够覆盖一屏，还留出容器的余量 */
private const val CANDIDATE_LIMIT = 240
private const val TEXT_MAIN = 0xFF14241B.toInt()
private const val TEXT_SUB = 0xFF6B7C72.toInt()
private const val WARN = 0xFFB4543F.toInt()
private const val AMBER = 0xFFA8762F.toInt()

/** 抓到的可点节点。rect 是屏幕像素坐标，保存时再换算成百分比。 */
internal data class PickTarget(
    /** 本次采集内的稳定编号，排序/去重之后仍然有效 */
    val id: Int,
    /** 最近的、同样被收录的祖先编号；-1 表示没有 */
    val parentId: Int,
    val className: String?,
    val text: String?,
    val resId: String?,
    val desc: String?,
    val clickable: Boolean,
    val longClickable: Boolean,
    val rect: Rect,
) {
    val area: Long
        get() = rect.width().toLong() * rect.height()

    /** 识别强度：决定默认是否画框，也决定卡片里的告警 */
    val quality: SjQuality
        get() = qualityOf(text, desc, resId, if (clickable) true else null)

    val hasOwnIdentity: Boolean
        get() = !text.isNullOrBlank() || !desc.isNullOrBlank() || !resId.isNullOrBlank()

    /** 卡片大标题：直接显示控件上的字，用户一眼能对上 */
    val title: String
        get() =
            when {
                !text.isNullOrBlank() -> "「$text」"
                !desc.isNullOrBlank() -> "「$desc」"
                !resId.isNullOrBlank() -> resId.substringAfterLast('/')
                else -> className?.substringAfterLast('.') ?: "这个控件"
            }

    /** 一句话说明这是个什么东西 */
    val kindText: String
        get() =
            when {
                !text.isNullOrBlank() || !desc.isNullOrBlank() -> "带文字的按钮"
                !resId.isNullOrBlank() -> "有 id 的按钮"
                clickable -> "可点击的控件"
                else -> "不可点的容器"
            }

    /** toast 用 */
    val label: String
        get() =
            when {
                !text.isNullOrBlank() -> "「$text」"
                !desc.isNullOrBlank() -> "「$desc」"
                !resId.isNullOrBlank() -> resId.substringAfterLast('/')
                else -> className?.substringAfterLast('.') ?: "这个控件"
            }
}

object SjPickerController {
    private val handler = Handler(Looper.getMainLooper())

    private var service: A11yService? = null
    private var bubble: View? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var overlay: PickerOverlay? = null
    /** 点小圆钮后要做的事。一指=打开框选，工具箱=抓树/试运行。两者共用同一个悬浮球外壳。 */
    private var onBubbleTap: (() -> Unit)? = null
    /** 重选修复：非空时，框选确认后覆盖这条旧规则而不是新建。 */
    private var pendingReplace: SjRuleSpec? = null
    /** 任务组步骤抓取：非空时，框选确认后把规则回调给组编辑器，不落库到单条列表。 */
    private var pendingCapture: ((SjRuleSpec) -> Unit)? = null

    /** 一指采集：复用悬浮球外壳，点球后进入框选（行为与旧版一致）。 */
    fun start(): String? {
        pendingReplace = null
        pendingCapture = null
        onBubbleTap = { openPicker() }
        return startBubble("已就绪：切到目标应用、滚到能看到按钮的位置，再点小圆钮；不想要了长按圆钮关闭")
    }

    /**
     * 失效规则重选修复：复用同一个悬浮球，采到的新规则覆盖 [original]。
     * 用户从编辑器点「重新点选替换」进来，选完即原位替换，不产生重复规则。
     */
    fun startReplace(original: SjRuleSpec): String? {
        pendingReplace = original
        pendingCapture = null
        onBubbleTap = { openPicker() }
        return startBubble("重选修复：切到目标应用、点小圆钮重新框选按钮，确认后覆盖旧规则；长按圆钮取消")
    }

    /**
     * 任务组步骤抓取：复用悬浮球外壳，采到的规则回调给 [onSpec]，不写单条规则列表。
     * 回调存活在单例里，切到目标应用再框选也不会丢。
     */
    fun startCapture(onSpec: (SjRuleSpec) -> Unit): String? {
        pendingReplace = null
        pendingCapture = onSpec
        onBubbleTap = { openPicker() }
        return startBubble("任务组步骤：切到目标应用、点小圆钮框住要点的按钮；确认后回填到步骤里；长按圆钮取消")
    }

    /**
     * 规则编写助手：复用同一个悬浮球外壳，点球后执行注入的回调。
     * [readyHint] 是启动提示，[onTap] 是点球动作（抓树 / 试运行）。
     */
    fun startTool(readyHint: String, onTap: () -> Unit): String? {
        // 工具箱的点球只做「抓当前屏幕 / 试运行」，不像一指那样进框选，
        // 所以球必须留着：用户可以连续点球抓多页，抓完切回闪净看结果。
        // 关闭统一走长按（见 attachDrag），这里绝不能移除球。
        onBubbleTap = { onTap() }
        return startBubble(readyHint)
    }

    private fun startBubble(readyHint: String): String? {
        val svc = A11yService.instance ?: return "无障碍服务没在运行，请先到「设置 → 无障碍」开启"
        service = svc
        if (overlay != null) return null
        if (bubble != null) {
            ShanjingToast.show("小圆钮已经在屏幕上了，切到目标应用再点它")
            return null
        }
        return runCatching { addBubble(svc) }
            .fold(
                onSuccess = {
                    ShanjingToast.show(readyHint)
                    null
                },
                onFailure = { "打开小圆钮失败：${it.message}" },
            )
    }

    // ---------------------------------------------------------------- 小圆钮

    private fun addBubble(svc: A11yService) {
        val size = svc.dp(56)
        val params =
            WindowManager.LayoutParams(
                size,
                size,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                val (sw, sh) = svc.screenSize()
                x = sw - size - svc.dp(14)
                y = (sh * 0.66f).toInt()
            }
        val view =
            TextView(svc).apply {
                text = "＋"
                textSize = 24f
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                background =
                    GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(ACCENT)
                        setStroke(svc.dp(1), 0x40FFFFFF)
                    }
                elevation = svc.dp(8).toFloat()
            }
        attachDrag(view, params, svc) { onBubbleTap?.invoke() }
        svc.wm.addView(view, params)
        bubble = view
        bubbleParams = params
    }

    /**
     * 拖动 + 轻点 + 长按三用：
     *   · 位移超过 touchSlop → 拖动；
     *   · 按住超过 550ms 不松手 → 关闭小圆钮（不触发动作）；
     *   · 松手时既没拖动也没长按 → 轻点，执行 [onClick]。
     * 长按给了用户一个"不触发抓树/框选、直接收球"的退出方式。
     */
    private fun attachDrag(
        view: View,
        params: WindowManager.LayoutParams,
        svc: A11yService,
        onClick: () -> Unit,
    ) {
        val slop = svc.dp(6)
        val longPressMs = 550L
        var downX = 0f
        var downY = 0f
        var originX = 0
        var originY = 0
        var moved = false
        var longPressed = false
        val longPress =
            Runnable {
                longPressed = true
                removeBubble()
                ShanjingToast.show("小圆钮已关闭")
            }
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    originX = params.x
                    originY = params.y
                    moved = false
                    longPressed = false
                    handler.removeCallbacks(longPress)
                    handler.postDelayed(longPress, longPressMs)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downX).toInt()
                    val dy = (event.rawY - downY).toInt()
                    if (!moved && abs(dx) + abs(dy) > slop) {
                        moved = true
                        handler.removeCallbacks(longPress)
                    }
                    if (moved) {
                        val (sw, sh) = svc.screenSize()
                        params.x = (originX + dx).coerceIn(0, (sw - params.width).coerceAtLeast(0))
                        params.y = (originY + dy).coerceIn(0, (sh - params.height).coerceAtLeast(0))
                        runCatching { svc.wm.updateViewLayout(v, params) }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    handler.removeCallbacks(longPress)
                    if (!moved && !longPressed) onClick()
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    handler.removeCallbacks(longPress)
                    true
                }
                else -> false
            }
        }
    }

    private fun removeBubble() {
        val view = bubble ?: return
        bubble = null
        bubbleParams = null
        runCatching { service?.wm?.removeView(view) }
    }

    // ---------------------------------------------------------------- 进入框选

    private fun openPicker() {
        val svc = service ?: return
        val fg = currentFingerForeground()
        if (fg == null || fg.appId.isBlank()) {
            ShanjingToast.show("没读到当前应用，先把目标应用切到前台")
            return
        }
        if (fg.appId == META.appId) {
            ShanjingToast.show("请先切到目标应用，再点小圆钮")
            return
        }
        val targets = collectTargets(svc)
        if (targets.isEmpty()) {
            ShanjingToast.show("这一屏没读到控件。可能还在加载，等画面出来再点一次")
            return
        }
        removeBubble()
        val replacing = pendingReplace
        pendingReplace = null
        val capture = pendingCapture
        pendingCapture = null
        val layer =
            PickerOverlay(svc, fg, targets, replacing, capture) {
                overlay = null
            }
        overlay = layer
        layer.show()
        // A1：进框选当场给一句明确反馈，解决"点了球、球没了、不知道发生了什么"。
        ShanjingToast.show("已进入框选：点目标按钮，点顶部「取消」退出")
    }

    /**
     * 采集可选节点。
     *
     * 不做「像按钮」的强过滤 —— 用户点哪儿就是哪儿，包括不可点的容器
     * （有些广告 SDK 把点击挂在父节点上）。只排掉三类：
     * 不可见、太小（1~2px 的分隔线）、几乎铺满整屏（那是根容器，选了没意义）。
     *
     * 每个节点记下「最近的、同样被收录的祖先」，用于卡片里的「换成外层」。
     */
    internal fun collectTargets(svc: AccessibilityService): List<PickTarget> {
        val root = runCatching { svc.rootInActiveWindow }.getOrNull() ?: return emptyList()
        val (sw, sh) = svc.screenSize()
        val screenArea = sw.toLong() * sh
        val minSide = svc.dp(8)
        val raw = ArrayList<PickTarget>(192)
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        queue.addLast(root to -1)
        var nextId = 0
        var visited = 0
        // 节点预算 2000。原先 500 在信息流类页面上会被广搜顺序提前耗尽，
        // 屏幕中上部之后（尤其是底部按钮）压根不进候选池，表现为「全部」数量偏少。
        while (queue.isNotEmpty() && visited < 2000) {
            val (node, ancestorId) = queue.removeFirst()
            visited++
            var selfId = ancestorId
            runCatching {
                if (node.isVisibleToUser) {
                    val rect = Rect()
                    node.getBoundsInScreen(rect)
                    val pkg = node.packageName?.toString()
                    val area = rect.width().toLong() * rect.height()
                    val usable =
                        pkg != null &&
                            pkg != META.appId &&
                            rect.width() >= minSide &&
                            rect.height() >= minSide &&
                            area > 0 &&
                            area <= screenArea * 95 / 100
                    if (usable) {
                        val id = nextId++
                        raw +=
                            PickTarget(
                                id = id,
                                parentId = ancestorId,
                                className = node.className?.toString(),
                                text = node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() },
                                resId = node.viewIdResourceName,
                                desc =
                                    node.contentDescription?.toString()?.trim()
                                        ?.takeIf { it.isNotEmpty() },
                                clickable = node.isClickable,
                                longClickable = node.isLongClickable,
                                rect = rect,
                            )
                        selfId = id
                    }
                }
                for (index in 0 until minOf(node.childCount, 40)) {
                    runCatching { node.getChild(index) }.getOrNull()
                        ?.let { queue.addLast(it to selfId) }
                }
            }
        }
        return tidy(raw, screenArea)
    }

    /**
     * 收拾一遍候选：
     *
     * ① 矩形完全重合的合并 —— TextView 和它外层 FrameLayout 边距一致时框会完全叠住，
     *    画两遍只是让线变粗。合并时保留有身份的那个（更可能是用户想点的）。
     * ② 按「像不像用户想点的」分级，同级的再按「从上到下、从左到右」。
     *    只按位置排的话，屏幕顶部的根布局、列表壳 top 最小，会一路占掉名额，
     *    用户点开「全部」看到的是一屏框，真按钮反而被挤到上限之外。
     * ③ 上限 240。分级之后名额基本都给真按钮了，240 足够覆盖一屏。
     */
    private fun tidy(raw: List<PickTarget>, screenArea: Long): List<PickTarget> {
        if (raw.isEmpty()) return emptyList()
        val byRect = LinkedHashMap<String, PickTarget>()
        for (target in raw) {
            val key = "${target.rect.left},${target.rect.top},${target.rect.right},${target.rect.bottom}"
            val old = byRect[key]
            byRect[key] = if (old == null) target else betterOf(old, target)
        }
        val merged = byRect.values.toList()
        val ordered =
            merged.sortedWith(
                compareBy<PickTarget> { it.pickRank(screenArea) }
                    .thenBy { it.rect.top }
                    .thenBy { it.rect.left }
                    .thenBy { it.area },
            )
        if (ordered.size <= CANDIDATE_LIMIT) return ordered
        val head = ordered.take(CANDIDATE_LIMIT)
        // 补链：被截掉的祖先可能正好是卡片里「换成外层」要用的那一层。
        // 只补一层直系父节点，列表可能略超上限，但换外层不会突然失效。
        val byId = merged.associateBy { it.id }
        val headIds = head.mapTo(HashSet(head.size)) { it.id }
        val extra = ArrayList<PickTarget>(8)
        for (target in head) {
            val parent = byId[target.parentId] ?: continue
            if (headIds.add(parent.id)) extra += parent
        }
        return if (extra.isEmpty()) head else head + extra
    }

    /**
     * 展示优先级，数字小的排前面。
     *
     * 0 可点 + 有身份 —— 真按钮，用户十有八九想点它
     * 1 可点 + 无身份 —— 盲点区域（图片按钮、自绘控件），仍然是按钮
     * 2 不可点 + 有身份 + 不超 1/4 屏 —— 文字标签、图标，选它多半是为了定位
     * 3 其余 —— 容器壳、装饰线、铺满屏的根节点，垫底
     */
    private fun PickTarget.pickRank(screenArea: Long): Int =
        when {
            clickable && hasOwnIdentity -> 0
            clickable -> 1
            hasOwnIdentity && area * 4 <= screenArea -> 2
            else -> 3
        }

    private fun betterOf(a: PickTarget, b: PickTarget): PickTarget =
        when {
            a.hasOwnIdentity && !b.hasOwnIdentity -> a
            b.hasOwnIdentity && !a.hasOwnIdentity -> b
            // 都没身份时取更深的那层（编号更大 = BFS 更晚 = 更靠里）
            else -> if (b.id > a.id) b else a
        }
}

// ------------------------------------------------------------------ 全屏框选层

private class PickerOverlay(
    private val svc: A11yService,
    private val fg: SjForeground,
    initialTargets: List<PickTarget>,
    private val replaceOriginal: SjRuleSpec? = null,
    private val capture: ((SjRuleSpec) -> Unit)? = null,
    private val onClosed: () -> Unit,
) {
    private val wm = svc.wm
    private var targets = initialTargets
    private var selectedId = -1
    private var showAll = initialTargets.none { it.quality != SjQuality.Weak }
    private var saving = false
    private var added = false
    private var closed = false

    private val root = FrameLayout(svc)
    private val canvasView = PickCanvas(svc)
    private val topBox = LinearLayout(svc)
    private val hint = TextView(svc)
    private val chipOnly = TextView(svc)
    private val chipAll = TextView(svc)
    private val cancelChip = TextView(svc)
    private val sheet = LinearLayout(svc)
    private val done = LinearLayout(svc)
    private val side = LinearLayout(svc)

    private val params =
        WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.START }

    private var built = false

    /** 视图是懒建的：详情卡里的控件声明在类中段，构造函数里建会拿到 null */
    private fun ensureBuilt() {
        if (built) return
        built = true
        // 画布必须第一个加 —— 后加的盖在上面，放最后会把卡片和筛选条挡住，
        // 而且它自己是全屏可点的，会吞掉所有按钮的触摸。
        root.addView(canvasView, FrameLayout.LayoutParams(-1, -1))
        buildTop()
        buildSide()
        buildSheet()
        buildDone()
    }

    // ------------------------------------------------------------ 顶部提示 + 筛选

    private fun buildTop() {
        topBox.orientation = LinearLayout.VERTICAL
        topBox.gravity = Gravity.CENTER_HORIZONTAL

        hint.apply {
            // 两行强引导：第一行说做什么，第二行告诉用户选错了怎么退出，
            // 避免用户进框选后不知道发生了什么、也不敢乱点。
            text = "点一下要自动点的按钮\n点「取消」退出，不会误建规则"
            textSize = 13f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(svc.dp(14), svc.dp(9), svc.dp(14), svc.dp(9))
            background = roundBg(0xCC1A1A1A.toInt(), svc.dp(18).toFloat())
            elevation = svc.dp(4).toFloat()
        }

        val bar = LinearLayout(svc).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(svc.dp(3), svc.dp(3), svc.dp(3), svc.dp(3))
            background = roundBg(0xCC1A1A1A.toInt(), svc.dp(16).toFloat())
            elevation = svc.dp(4).toFloat()
        }
        chipOnly.apply {
            textSize = 12f
            gravity = Gravity.CENTER
            setPadding(svc.dp(12), svc.dp(6), svc.dp(12), svc.dp(6))
            isClickable = true
            setOnClickListener { setFilter(false) }
        }
        chipAll.apply {
            textSize = 12f
            gravity = Gravity.CENTER
            setPadding(svc.dp(12), svc.dp(6), svc.dp(12), svc.dp(6))
            isClickable = true
            setOnClickListener { setFilter(true) }
        }
        bar.addView(chipOnly, LinearLayout.LayoutParams(-2, -2))
        bar.addView(chipAll, LinearLayout.LayoutParams(-2, -2))
        // 常驻「取消」：和筛选同一条黑底，但用暖色区分，选中节点后仍可见
        // （选中时 hint 会隐藏、右下角 ✕ 也会隐藏，顶部取消是唯一明确的退出入口）。
        cancelChip.apply {
            text = "✕ 取消"
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(0xFFFFB4A2.toInt())
            setPadding(svc.dp(12), svc.dp(6), svc.dp(12), svc.dp(6))
            isClickable = true
            setOnClickListener { close() }
        }
        bar.addView(
            cancelChip,
            LinearLayout.LayoutParams(-2, -2).apply { leftMargin = svc.dp(4) },
        )

        topBox.addView(hint, LinearLayout.LayoutParams(-2, -2))
        topBox.addView(
            bar,
            LinearLayout.LayoutParams(-2, -2).apply { topMargin = svc.dp(8) },
        )
        root.addView(
            topBox,
            FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
                topMargin = svc.statusBarHeight() + svc.dp(10)
            },
        )
    }

    // ------------------------------------------------------------ 右侧按钮

    private fun buildSide() {
        side.orientation = LinearLayout.VERTICAL
        side.gravity = Gravity.END
        val refresh =
            circleButton("↻", 0xFFF3F7F4.toInt(), ACCENT).apply {
                setOnClickListener { refreshTargets() }
            }
        val close =
            circleButton("✕", 0xFFF3F7F4.toInt(), 0xFF4A5A50.toInt()).apply {
                setOnClickListener { close() }
            }
        side.addView(
            refresh,
            LinearLayout.LayoutParams(svc.dp(48), svc.dp(48)).apply { bottomMargin = svc.dp(12) },
        )
        side.addView(close, LinearLayout.LayoutParams(svc.dp(48), svc.dp(48)))
        root.addView(
            side,
            FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply {
                rightMargin = svc.dp(18)
                bottomMargin = svc.navBarHeight() + svc.dp(28)
            },
        )
    }

    private fun circleButton(text: String, bg: Int, fgColor: Int): TextView =
        TextView(svc).apply {
            this.text = text
            textSize = 20f
            gravity = Gravity.CENTER
            setTextColor(fgColor)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(bg) }
            elevation = svc.dp(6).toFloat()
            isClickable = true
        }

    // ------------------------------------------------------------ 选中后的详情卡

    private val detailTitle = TextView(svc)
    private val detailKind = TextView(svc)
    private val detailBadge = TextView(svc)
    private val detailFacts = TextView(svc)
    private val detailQuality = TextView(svc)
    private val detailActions = LinearLayout(svc)
    private val prevBtn = TextView(svc)
    private val nextBtn = TextView(svc)
    private val parentBtn = TextView(svc)
    private val confirmBtn = TextView(svc)

    private fun buildSheet() {
        sheet.orientation = LinearLayout.VERTICAL
        sheet.setPadding(svc.dp(18), svc.dp(16), svc.dp(18), svc.dp(12))
        sheet.background = roundBg(Color.WHITE, svc.dp(18).toFloat())
        sheet.elevation = svc.dp(10).toFloat()
        sheet.visibility = View.GONE

        val head =
            LinearLayout(svc).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
        detailTitle.apply {
            textSize = 19f
            setTextColor(TEXT_MAIN)
            setTypeface(typeface, Typeface.BOLD)
        }
        detailBadge.apply {
            textSize = 11f
            gravity = Gravity.CENTER
            setPadding(svc.dp(8), svc.dp(3), svc.dp(8), svc.dp(3))
        }
        // 关闭放在卡片里：选中时右下角的 ✕ 被卡片挡住了，没有别的退出路径
        val closeBtn =
            TextView(svc).apply {
                text = "✕"
                textSize = 15f
                gravity = Gravity.CENTER
                setTextColor(TEXT_SUB)
                setPadding(svc.dp(12), svc.dp(2), 0, svc.dp(2))
                isClickable = true
                setOnClickListener { finish() }
            }
        head.addView(detailTitle, LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(
            detailBadge,
            LinearLayout.LayoutParams(-2, -2).apply { marginStart = svc.dp(6) },
        )
        head.addView(closeBtn, LinearLayout.LayoutParams(-2, -2))

        detailKind.apply {
            textSize = 12f
            setTextColor(TEXT_SUB)
            setPadding(0, svc.dp(3), 0, svc.dp(10))
        }

        detailFacts.apply {
            textSize = 13f
            setTextColor(TEXT_MAIN)
            setLineSpacing(svc.dp(4).toFloat(), 1f)
        }

        detailQuality.apply {
            textSize = 12f
            setPadding(svc.dp(10), svc.dp(8), svc.dp(10), svc.dp(8))
            setLineSpacing(svc.dp(3).toFloat(), 1f)
        }

        detailActions.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setPadding(0, svc.dp(10), 0, 0)
        }
        prevBtn.apply {
            text = "‹"
            textSize = 18f
            gravity = Gravity.CENTER
            setTextColor(TEXT_SUB)
            setPadding(svc.dp(14), svc.dp(6), svc.dp(14), svc.dp(6))
            isClickable = true
            setOnClickListener { step(-1) }
        }
        nextBtn.apply {
            text = "›"
            textSize = 18f
            gravity = Gravity.CENTER
            setTextColor(TEXT_SUB)
            setPadding(svc.dp(14), svc.dp(6), svc.dp(14), svc.dp(6))
            isClickable = true
            setOnClickListener { step(1) }
        }
        parentBtn.apply {
            text = "换成外层"
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(AMBER)
            setPadding(svc.dp(12), svc.dp(9), svc.dp(12), svc.dp(9))
            isClickable = true
            setOnClickListener { toParent() }
        }
        confirmBtn.apply {
            text =
                if (capture != null) "回填步骤"
                else if (replaceOriginal == null) "添加指法"
                else "替换指法"
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(svc.dp(18), svc.dp(10), svc.dp(18), svc.dp(10))
            background = roundBg(ACCENT, svc.dp(10).toFloat())
            isClickable = true
            setOnClickListener { confirm() }
        }
        detailActions.addView(prevBtn, LinearLayout.LayoutParams(-2, -2))
        detailActions.addView(nextBtn, LinearLayout.LayoutParams(-2, -2))
        detailActions.addView(
            parentBtn,
            LinearLayout.LayoutParams(-2, -2).apply { marginStart = svc.dp(4) },
        )
        detailActions.addView(
            confirmBtn,
            LinearLayout.LayoutParams(-2, -2).apply { marginStart = svc.dp(8) },
        )

        sheet.addView(head, LinearLayout.LayoutParams(-1, -2))
        sheet.addView(detailKind, LinearLayout.LayoutParams(-1, -2))
        sheet.addView(detailFacts, LinearLayout.LayoutParams(-1, -2))
        sheet.addView(
            detailQuality,
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = svc.dp(10) },
        )
        sheet.addView(detailActions, LinearLayout.LayoutParams(-1, -2))
        root.addView(
            sheet,
            FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
                leftMargin = svc.dp(14)
                rightMargin = svc.dp(14)
                bottomMargin = svc.navBarHeight() + svc.dp(14)
            },
        )
    }

    // ------------------------------------------------------------ 成功卡

    private fun buildDone() {
        done.orientation = LinearLayout.VERTICAL
        done.setPadding(svc.dp(18), svc.dp(18), svc.dp(18), svc.dp(12))
        done.background = roundBg(Color.WHITE, svc.dp(18).toFloat())
        done.elevation = svc.dp(10).toFloat()
        done.visibility = View.GONE
        root.addView(
            done,
            FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
                leftMargin = svc.dp(14)
                rightMargin = svc.dp(14)
                bottomMargin = svc.navBarHeight() + svc.dp(14)
            },
        )
    }

    // ------------------------------------------------------------ 交互

    fun show() {
        ensureBuilt()
        val ok =
            runCatching {
                wm.addView(root, params)
                added = true
            }.isSuccess
        if (!ok) {
            ShanjingToast.show("打开选择层失败，请重试")
            finish()
            return
        }
        updateUi()
    }

    /** 当前画在屏幕上的候选：默认滤掉弱身份，但全屏都弱时全部显示 */
    private fun visible(): List<PickTarget> {
        if (showAll) return targets
        val strong = targets.filter { it.quality != SjQuality.Weak }
        return strong.ifEmpty { targets }
    }

    private fun selected(): PickTarget? = targets.firstOrNull { it.id == selectedId }

    /**
     * 切换筛选。选中项如果被筛掉了就取消选中 —— 否则卡片上说"选了它"，
     * 画布上却找不到框，用户会以为界面出错。
     */
    private fun setFilter(all: Boolean) {
        if (showAll == all) return
        showAll = all
        if (visible().none { it.id == selectedId }) selectedId = -1
        updateUi()
    }

    private fun step(delta: Int) {
        val list = visible()
        if (list.isEmpty()) return
        val current = list.indexOfFirst { it.id == selectedId }
        val next =
            when {
                current < 0 -> if (delta > 0) 0 else list.size - 1
                else -> ((current + delta) % list.size + list.size) % list.size
            }
        selectedId = list[next].id
        updateUi()
    }

    private fun select(id: Int) {
        selectedId = id
        updateUi()
    }

    private fun updateUi() {
        canvasView.invalidate()
        val onlyCount = targets.count { it.quality != SjQuality.Weak }
        chipOnly.text = if (onlyCount > 0) "只看按钮 $onlyCount" else "只看按钮"
        chipAll.text = "全部 ${targets.size}"
        paintChip(chipOnly, !showAll)
        paintChip(chipAll, showAll)

        val picked = selected()
        if (picked == null) {
            sheet.visibility = View.GONE
            done.visibility = View.GONE
            topBox.visibility = View.VISIBLE
            hint.visibility = View.VISIBLE
            side.visibility = View.VISIBLE
            // 两行引导：第一行说明当前状态，第二行固定告诉用户选错了怎么安全退出。
            // 这里必须带上第二行——buildTop() 里设的两行文本会被本方法覆盖，
            // 若此处只写单行，用户进框选后看到的就只剩第一行，误建规则的顾虑无法消除。
            val exitHint = "点「取消」退出，不会误建规则"
            hint.text = if (onlyCount == 0) {
                "这一屏没有带文字的按钮 · 已显示全部 ${targets.size} 个，点一个试试\n$exitHint"
            } else {
                "点一下你要自动点的那个按钮\n$exitHint"
            }
            return
        }
        fillSheet(picked)
        sheet.visibility = View.VISIBLE
        done.visibility = View.GONE
        // 顶部筛选留着：选中了想改成「全部」看看别的，得有入口
        topBox.visibility = View.VISIBLE
        hint.visibility = View.GONE
        side.visibility = View.GONE
    }

    private fun paintChip(chip: TextView, active: Boolean) {
        chip.setTextColor(if (active) Color.WHITE else 0xFFB9C4BD.toInt())
        chip.background =
            if (active) roundBg(ACCENT, svc.dp(13).toFloat()) else null
    }

    private fun fillSheet(picked: PickTarget) {
        val (sw, sh) = svc.screenSize()
        detailTitle.text = picked.title
        detailKind.text = "${picked.kindText} · ${fg.activityId?.substringAfterLast('.') ?: fg.appId}"
        paintBadge(picked.quality)

        val facts = mutableListOf<String>()
        if (!picked.text.isNullOrBlank()) facts += "文字  ${picked.text}"
        if (!picked.desc.isNullOrBlank()) facts += "描述  ${picked.desc}"
        if (!picked.resId.isNullOrBlank()) facts += "id  ${picked.resId.substringAfterLast('/')}"
        if (facts.isEmpty()) facts += "没有文字、没有 id"
        facts += "位置  ${positionText(picked, sw, sh)}"
        facts += if (picked.clickable) "可点击" else "本身不可点（引擎会往上找可点的外层）"
        detailFacts.text = facts.joinToString("\n") { "· $it" }

        detailQuality.text = "${picked.quality.shortTitle}：${picked.quality.explain}"
        detailQuality.setTextColor(
            when (picked.quality) {
                SjQuality.Strong -> 0xFF1B713D.toInt()
                SjQuality.Medium -> AMBER
                SjQuality.Weak -> WARN
            }
        )
        detailQuality.background =
            roundBg(
                when (picked.quality) {
                    SjQuality.Strong -> 0x141B713D
                    SjQuality.Medium -> 0x16A8762F
                    SjQuality.Weak -> 0x16B4543F
                },
                svc.dp(10).toFloat(),
            )

        val hasParent = targets.any { it.id == picked.parentId }
        parentBtn.visibility = if (hasParent) View.VISIBLE else View.GONE
        val list = visible()
        val multi = list.size > 1
        prevBtn.visibility = if (multi) View.VISIBLE else View.GONE
        nextBtn.visibility = if (multi) View.VISIBLE else View.GONE
        confirmBtn.isEnabled = !saving
    }

    private fun paintBadge(quality: SjQuality) {
        detailBadge.text = quality.shortTitle
        detailBadge.setTextColor(Color.WHITE)
        detailBadge.background =
            roundBg(
                when (quality) {
                    SjQuality.Strong -> ACCENT
                    SjQuality.Medium -> AMBER
                    SjQuality.Weak -> WARN
                },
                svc.dp(9).toFloat(),
            )
    }

    /** "右上角 · 水平 92% 垂直 6% · 8%×4%" */
    private fun positionText(picked: PickTarget, sw: Int, sh: Int): String {
        val cx = picked.rect.centerX() * 100f / sw
        val cy = picked.rect.centerY() * 100f / sh
        val w = picked.rect.width() * 100f / sw
        val h = picked.rect.height() * 100f / sh
        val vertical = if (cy < 33f) "上" else if (cy > 67f) "下" else "中"
        val horizontal = if (cx < 33f) "左" else if (cx > 67f) "右" else "中"
        val corner = "${vertical}${horizontal}角"
        return "$corner · ${cx.roundToInt()}% / ${cy.roundToInt()}% · ${
            w.roundToInt()
        }%×${h.roundToInt()}%"
    }

    /** 换成外层：沿采集时记下的祖先链上移一层 */
    private fun toParent() {
        val picked = selected() ?: return
        val parent = targets.firstOrNull { it.id == picked.parentId } ?: return
        selectedId = parent.id
        updateUi()
        ShanjingToast.show("已换成外层：${parent.label}")
    }

    private fun refreshTargets() {
        // 覆盖层本身也是一个无障碍窗口，挂着的时候 rootInActiveWindow 会读到它。
        // 先摘下来再采集，采完立刻挂回去 —— 中间只有一帧，用户基本看不到。
        val wasAdded = added
        if (wasAdded) {
            runCatching { wm.removeView(root) }
            added = false
        }
        val list = SjPickerController.collectTargets(svc)
        if (wasAdded) {
            val back =
                runCatching {
                    wm.addView(root, params)
                    added = true
                }.isSuccess
            if (!back) {
                ShanjingToast.show("选择层恢复失败")
                finish()
                return
            }
        }
        if (list.isEmpty()) {
            ShanjingToast.show("这一屏没读到控件")
            return
        }
        targets = list
        selectedId = -1
        showAll = list.none { it.quality != SjQuality.Weak }
        updateUi()
        ShanjingToast.show("已刷新，共 ${list.size} 个控件")
    }

    private fun confirm() {
        if (saving) return
        val picked = selected() ?: return
        saving = true
        confirmBtn.isEnabled = false
        confirmBtn.text = "保存中…"
        val original = replaceOriginal
        appScope.launch {
            val spec = buildSpec(picked)
            val errors: List<String> =
                if (capture != null) {
                    // 任务组步骤：回调给编辑器，不落库到单条规则列表。
                    runCatching { capture(spec); emptyList<String>() }
                        .getOrElse { listOf(it.message ?: "回填失败") }
                } else {
                    runCatching { app.shanjing.finger.SjFingerStore.upsert(spec, original) }
                        .getOrElse { listOf(it.message ?: "保存失败") }
                }
            saving = false
            confirmBtn.isEnabled = true
            confirmBtn.text =
                if (capture != null) "回填步骤"
                else if (replaceOriginal == null) "添加指法"
                else "替换指法"
            if (errors.isEmpty()) {
                showDone(picked)
            } else {
                detailQuality.text = "保存失败：${errors.first()}"
                detailQuality.setTextColor(WARN)
            }
        }
    }

    private fun showDone(picked: PickTarget) {
        sheet.visibility = View.GONE
        topBox.visibility = View.GONE
        side.visibility = View.GONE
        canvasView.visibility = View.INVISIBLE
        done.removeAllViews()

        val title =
            TextView(svc).apply {
                text = "✓ 已记住"
                textSize = 19f
                setTextColor(ACCENT)
                setTypeface(typeface, Typeface.BOLD)
            }
        val body =
            TextView(svc).apply {
                text =
                    "${picked.title} · 只在 ${fg.appId} 生效\n" +
                        "下次这个应用出现同样的按钮，这条指法会替你点它。"
                textSize = 13f
                setTextColor(TEXT_SUB)
                setLineSpacing(svc.dp(4).toFloat(), 1f)
                setPadding(0, svc.dp(8), 0, svc.dp(4))
            }
        val row =
            LinearLayout(svc).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
                setPadding(0, svc.dp(10), 0, 0)
            }
        row.addView(
            actionText("再选一个") {
                done.visibility = View.GONE
                canvasView.visibility = View.VISIBLE
                refreshTargets()
            },
        )
        row.addView(
            filledText("完成") { finish() },
            LinearLayout.LayoutParams(-2, -2).apply { marginStart = svc.dp(8) },
        )

        done.addView(title, LinearLayout.LayoutParams(-1, -2))
        done.addView(body, LinearLayout.LayoutParams(-1, -2))
        done.addView(row, LinearLayout.LayoutParams(-1, -2))
        done.visibility = View.VISIBLE
    }

    private fun buildSpec(picked: PickTarget): SjRuleSpec {
        val (sw, sh) = svc.screenSize()
        fun pct(value: Int, total: Int): Int =
            (value * 100.0 / total.coerceAtLeast(1)).roundToInt().coerceIn(0, 100)
        return SjRuleSpec(
            packageName = fg.appId,
            activityName = fg.activityId?.takeIf { it.isNotBlank() },
            className = picked.className,
            text = picked.text,
            resId = picked.resId,
            contentDescription = picked.desc,
            clickable = if (picked.clickable) true else null,
            longClickable = if (picked.longClickable) true else null,
            centerX = pct(picked.rect.centerX(), sw),
            centerY = pct(picked.rect.centerY(), sh),
            width = pct(picked.rect.width(), sw),
            height = pct(picked.rect.height(), sh),
            remark = picked.label.trim('「', '」'),
        )
    }

    private fun actionText(text: String, onClick: () -> Unit): TextView =
        TextView(svc).apply {
            this.text = text
            textSize = 14f
            setTextColor(ACCENT)
            setPadding(svc.dp(14), svc.dp(9), svc.dp(14), svc.dp(9))
            isClickable = true
            setOnClickListener { onClick() }
        }

    private fun filledText(text: String, onClick: () -> Unit): TextView =
        TextView(svc).apply {
            this.text = text
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(svc.dp(18), svc.dp(9), svc.dp(18), svc.dp(9))
            background = roundBg(ACCENT, svc.dp(10).toFloat())
            isClickable = true
            setOnClickListener { onClick() }
        }

    private fun close() {
        finish()
    }

    private fun finish() {
        if (closed) return
        closed = true
        if (added) runCatching { wm.removeView(root) }
        added = false
        onClosed()
    }

    // ------------------------------------------------------------ 画框

    private inner class PickCanvas(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        /** 窗口左上角在屏幕中的位置。框是屏幕坐标，绘制前要减掉它 */
        private val origin = IntArray(2)

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            getLocationOnScreen(origin)
            canvas.save()
            canvas.translate(-origin[0].toFloat(), -origin[1].toFloat())
            val list = visible()
            val (sw, sh) = svc.screenSize()
            val screenArea = (sw.toFloat() * sh).coerceAtLeast(1f)
            val selectedArea = selected()?.let { RectF(it.rect) }
            for (target in list) {
                if (target.id == selectedId) continue
                val area = RectF(target.rect)
                val weak = target.quality == SjQuality.Weak
                // 框的浓度按占屏面积递减：跳过按钮通常只占几个百分点，画实；
                // 整屏容器画到几乎看不见 —— 不然一屏五十多个框又糊成一片。
                val ratio = target.area / screenArea
                val alpha =
                    when {
                        weak -> 0x66
                        ratio > 0.5f -> 0x3A
                        ratio > 0.15f -> 0x72
                        else -> 0xCC
                    }
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = if (ratio > 0.15f || weak) svc.dp(1) + 0.5f else svc.dp(1) + 1f
                paint.color = (alpha shl 24) or (if (weak) 0xB4543F else 0x2F9E63)
                paint.pathEffect =
                    if (weak) {
                        android.graphics.DashPathEffect(
                            floatArrayOf(svc.dp(4).toFloat(), svc.dp(4).toFloat()),
                            0f,
                        )
                    } else {
                        null
                    }
                canvas.drawRoundRect(area, svc.dp(3).toFloat(), svc.dp(3).toFloat(), paint)
            }
            paint.pathEffect = null
            if (selectedArea != null) {
                paint.style = Paint.Style.FILL
                paint.color = 0x261B713D
                canvas.drawRoundRect(selectedArea, svc.dp(4).toFloat(), svc.dp(4).toFloat(), paint)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = svc.dp(2) + 1f
                paint.color = ACCENT
                canvas.drawRoundRect(selectedArea, svc.dp(4).toFloat(), svc.dp(4).toFloat(), paint)
                // 四角加粗，做成"取景框"的手感
                val len = minOf(selectedArea.width(), selectedArea.height()) * 0.28f
                paint.strokeWidth = svc.dp(3) + 1f
                val path = android.graphics.Path()
                path.moveTo(selectedArea.left, selectedArea.top + len)
                path.lineTo(selectedArea.left, selectedArea.top)
                path.lineTo(selectedArea.left + len, selectedArea.top)
                path.moveTo(selectedArea.right - len, selectedArea.top)
                path.lineTo(selectedArea.right, selectedArea.top)
                path.lineTo(selectedArea.right, selectedArea.top + len)
                path.moveTo(selectedArea.right, selectedArea.bottom - len)
                path.lineTo(selectedArea.right, selectedArea.bottom)
                path.lineTo(selectedArea.right - len, selectedArea.bottom)
                path.moveTo(selectedArea.left + len, selectedArea.bottom)
                path.lineTo(selectedArea.left, selectedArea.bottom)
                path.lineTo(selectedArea.left, selectedArea.bottom - len)
                canvas.drawPath(path, paint)
            }
            canvas.restore()
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_UP) {
                getLocationOnScreen(origin)
                val x = event.x.toInt() + origin[0]
                val y = event.y.toInt() + origin[1]
                var best: PickTarget? = null
                for (target in visible()) {
                    val rect = target.rect
                    if (rect.contains(x, y)) {
                        // 嵌套时取最里面的那个：广告的「跳过」往往在容器里
                        if (best == null || target.area <= best.area) best = target
                    }
                }
                // 点空白处不动已选中的框，避免手滑把选择清掉
                if (best != null) select(best.id)
            }
            return true
        }
    }
}

// ------------------------------------------------------------------ 小工具

private fun roundBg(color: Int, radius: Float): GradientDrawable =
    GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = radius
        setColor(color)
    }

internal fun Context.dp(value: Int): Int =
    (value * resources.displayMetrics.density + 0.5f).toInt()

/**
 * 整屏像素（含状态栏、导航栏）。
 *
 * 不能用 resources.displayMetrics：那是不含系统栏的可用区域，而无障碍节点的
 * boundsInScreen 是整屏坐标，两者混用会让百分比往右下偏几个点。
 */
private fun Context.screenSize(): Pair<Int, Int> {
    val wm = getSystemService(Context.WINDOW_SERVICE) as? WindowManager
    if (wm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        runCatching {
            val bounds = wm.currentWindowMetrics.bounds
            if (bounds.width() > 0 && bounds.height() > 0) {
                return bounds.width() to bounds.height()
            }
        }
    }
    if (wm != null) {
        runCatching {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(metrics)
            if (metrics.widthPixels > 0 && metrics.heightPixels > 0) {
                return metrics.widthPixels to metrics.heightPixels
            }
        }
    }
    val metrics = resources.displayMetrics
    return metrics.widthPixels.coerceAtLeast(1) to metrics.heightPixels.coerceAtLeast(1)
}

private fun Context.statusBarHeight(): Int = systemDimen("status_bar_height", 24)

private fun Context.navBarHeight(): Int = systemDimen("navigation_bar_height", 48)

private fun Context.systemDimen(name: String, fallbackDp: Int): Int {
    val id = resources.getIdentifier(name, "dimen", "android")
    if (id > 0) {
        val value = runCatching { resources.getDimensionPixelSize(id) }.getOrDefault(0)
        if (value > 0) return value
    }
    return dp(fallbackDp)
}
