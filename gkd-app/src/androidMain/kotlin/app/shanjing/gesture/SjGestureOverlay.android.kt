/*
 * 闪净 —— 1.8.2h 手势连点悬浮面板（Android 实现）
 *
 * 1.8.2h（对齐原点击助手口径）：
 *   · 工具栏格 38 → 34dp；▶ 启动后隐藏工具栏，停止后自动恢复；
 *   · ◎ 眼睛改为只隐藏/显示点位小窗；↝ 采集 MOVE 多点轨迹，可拐弯（PATH/SWIPE）；
 *   · 顶部状态条按帮助着色：蓝 ▶ 开始 / 绿 ▶ 恢复 / 红 ■ 停止 / 红 ‖ 暂停，⊙ 当前手势编号/总数；
 *   · ⚙ 设置卡按 #1/#2 点位独立设下一动作延迟 / 重复次数 / 持续时间，卡片可滚动。
 *
 * 1.8.1i（借鉴 TouchTool 第一 / 二期，全部为闪净自有实现）：
 *   · 系统手势排除区：状态条 / 工具栏 / 点位小窗设为排除区，避免侧滑返回抢手势
 *   · 九宫格锚点 + 相对偏移记忆：横竖屏 / 分辨率变化后按锚点重排，不再错位
 *   · 横竖屏切换重排：500ms ticker 检测屏幕尺寸变化，重算全屏层与面板位置
 *   · 闲置自动淡化：10 秒无操作降至可调透明度（设置卡可切换 关/轻淡/强淡），操作或运行时恢复
 *   · 点位长按 400ms 进入 1/5 速精调 + 坐标气泡，气泡贴底自动翻到上方
 *   · 贴边圆角切换：停靠屏幕边缘的一侧自动变直角
 *   · 录制按住不动每 100ms 补帧，长按回放时长准确
 *   · 回放轨迹可视化小窗：只占轨迹外接矩形、FLAG_NOT_TOUCHABLE、结束淡出
 *   · 页脚版本标识更新为 1.8.1i
 *
 * 1.8.1h：
 *   · 顶部状态条高度 32 → 38dp，与工具栏按钮格同为 38dp、图标占比同为 0.78
 *   · 页脚版本标识更新为 1.8.1h
 *
 * 1.8.1g：
 *   · 移除工具栏「↩ 撤回」按钮，工具栏精简为 10 个按钮
 *   · 工具栏按钮格 52 → 38dp，图标占比 0.78，与 32dp 状态条图标视觉尺寸统一
 *   · 页脚版本标识更新为 1.8.1g
 *
 * 1.8.1f：
 *   · 工具栏「＋」：点一下立即出现第 N+1 号蓝色准星，拖到目标松手（或点目标）即存并退出
 *   · 原点位可拖动：每个已布编号准星是独立 44dp 小窗，按住即可拖动改坐标并保存，不挡其他区域
 *   · 工具栏「💾」：点开「已保存手势」列表，可选择加载或删除（删除需二次确认）
 *   · 顶部状态条压到 32dp，两个按钮与工具栏同款 Canvas 自绘图标 + TEXT 颜色
 *   · 页脚版本标识更新为 1.8.1f
 *
 * 1.8.1d：
 *   · 运行态只以工具栏 ▶ 启动、顶部状态栏 ‖ 暂停 / ■ 停止为准，暂停即放行另外三路
 *   · 页脚版本标识更新为 1.8.1d
 *
 * 1.8.1c：
 *   · 工具栏按钮格 64 → 52dp、图标占比 0.76，尺寸收回适中
 *   · 原「↝」改为真正的滑动布点：绿①起点 → 红①终点，生成 SWIPE 动作
 *   · 工具栏「－」按当前模式删除最后一个点 / 最后一个滑动动作
 *
 * 1.8.1b：
 *   · 顶部状态条/工具栏改为 dispatchTouchEvent 级拖动：任意位置起拖，轻点仍是点击
 *   · 顶部默认避开状态栏并限制 y 下限，不再被状态栏盖住
 *   · 闪净自身界面也照常显示悬浮面板（不再自动卸下）
 *
 * 严格对齐 v2 渲染图：
 *   · 顶部白色圆角状态条：■ | ‖ | ↻ 00   +   ⊙ 00 / 00、00:00:00
 *   · 顶部状态条与右侧工具栏均可自由拖动，位置记忆
 *   · 右侧白色圆角竖排工具栏：▶ ● ＋ － ↝ 💾 ⚙ ◎ ✕ ⌃（全部 Canvas 自绘）
 *   · 屏幕上常驻蓝色十字编号准星 1、2、3…
 *   · 常态无底部提示卡；仅布点/录制中显示一个「■ 停止录制 / ■ 完成布点」胶囊
 *   · 页脚「息屏自动暂停，解锁后不自动续跑」
 *
 * 全部使用 TYPE_ACCESSIBILITY_OVERLAY，与 SjPicker 同口径；
 * 不引入任何签名绕过、隐藏 API 或随机漂移。
 */
package app.shanjing.gesture

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import app.shanjing.runtime.ShanjingToast
import app.shanjing.runtime.appScope
import app.shanjing.runtime.launchLogged
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlin.math.abs
import li.gkd.app.service.A11yService

private const val PANEL_POS_PREFS = "sj_gesture_panel_pos"
private const val CAPTURE_NONE = 0
private const val CAPTURE_RECORD = 2
private const val CAPTURE_SWIPE = 3
/** 1.8.1f：点一次「＋」立即落一个可拖动的第 N+1 号准星，松手即保存并退出。 */
private const val CAPTURE_POINT_ONCE = 4

/** 工具栏按钮格：1.8.2h 缩到 34dp（顶部状态条仍为 38dp），启动回放后工具栏自动隐藏。 */
private const val TOOL_CELL_DP = 34
private const val ICON_RATIO = 0.78f
private const val ICON_STROKE_DP = 2.1f

/** 闲置淡化：10 秒无操作后按设置档位降透明度，操作或运行时恢复 100%。 */
private const val IDLE_DIM_MS = 10_000L
private const val IDLE_ALPHA_KEY = "idle_alpha_level"
/** 0=不淡化、1=轻淡 0.65、2=强淡 0.40 */
private const val IDLE_ALPHA_DEFAULT = 1
private const val FINE_TUNE_HOLD_MS = 400L

private val CARD = 0xFFFFFFFF.toInt()
private val STROKE = 0xFFE2E6EA.toInt()
private val TEXT = 0xFF1B1F22.toInt()
private val SUB = 0xFF7A828A.toInt()
private val ACCENT = 0xFF2FA36B.toInt()
private val ACCENT_BG = 0x242FA36B.toInt()
private val BLUE = 0xFF2F80ED.toInt()
private val BLUE_BG = 0x242F80ED.toInt()
private val RED = 0xFFE5484D.toInt()

private const val ICON_PLAY = 1
private const val ICON_STOP = 2
private const val ICON_PAUSE = 3
private const val ICON_RECORD = 4
private const val ICON_PLUS = 5
private const val ICON_MINUS = 6
private const val ICON_SWIPE = 8
private const val ICON_GEAR = 9
private const val ICON_EYE = 10
private const val ICON_CLOSE = 11
private const val ICON_CHEVRON_UP = 12
private const val ICON_SAVE = 13

/**
 * 1.8.0w 自绘图标：统一 1.6dp 线宽、24 单位画布、同色同大小。
 * 之前用 ▶ ⊙ ＋ 💾 👁 等字符拼图标，真机上不同字符来自不同字体（emoji/几何/全角），
 * 大小粗细颜色各走各的，跟渲染图差得远；这里全部改为 Canvas 绘制。
 */
/** 可自由拖动的容器：轻点交给子按钮，移动超过阈值才进入拖动。 */
private class DraggableLayout(
    context: Context,
    private val onMove: (dx: Int, dy: Int) -> Unit,
    private val onDrop: () -> Unit,
    private val onActivity: () -> Unit = {},
) : LinearLayout(context) {
    private val slop = ViewConfiguration.get(context).scaledTouchSlop

    init {
        applyGestureExclusion()
    }
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var dragging = false
    private var tracking = false

    /**
     * 1.8.1b：在 dispatchTouchEvent 层拦截，而不是靠子 View 消费。
     * 旧实现只有按在按钮上才能进入拖动，按在数字/文字/内边距上 DOWN 没人消费，
     * 整个手势直接丢掉；现在 DOWN 先交给子按钮（轻点仍可点），自己始终接住后续事件，
     * 移动超过 touch slop 就对子 View 发 CANCEL 并开始移动窗口，面板任意位置都能拖。
     */
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                onActivity()
                downX = ev.rawX
                downY = ev.rawY
                lastX = downX
                lastY = downY
                dragging = false
                tracking = ev.pointerCount == 1
                if (!tracking) return super.dispatchTouchEvent(ev)
                super.dispatchTouchEvent(ev)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!tracking) return super.dispatchTouchEvent(ev)
                if (ev.pointerCount > 1) return true
                onActivity()
                if (!dragging) {
                    val moved =
                        abs(ev.rawX - downX) > slop || abs(ev.rawY - downY) > slop
                    if (!moved) return super.dispatchTouchEvent(ev)
                    dragging = true
                    lastX = ev.rawX
                    lastY = ev.rawY
                    val cancel = MotionEvent.obtain(ev)
                    cancel.action = MotionEvent.ACTION_CANCEL
                    super.dispatchTouchEvent(cancel)
                    cancel.recycle()
                    return true
                }
                val dx = (ev.rawX - lastX).toInt()
                val dy = (ev.rawY - lastY).toInt()
                lastX = ev.rawX
                lastY = ev.rawY
                if (dx != 0 || dy != 0) onMove(dx, dy)
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (!tracking) return super.dispatchTouchEvent(ev)
                tracking = false
                if (dragging) {
                    dragging = false
                    onDrop()
                    return true
                }
                return super.dispatchTouchEvent(ev)
            }
            MotionEvent.ACTION_CANCEL -> {
                tracking = false
                if (dragging) {
                    dragging = false
                    onDrop()
                    return true
                }
                return super.dispatchTouchEvent(ev)
            }
        }
        return super.dispatchTouchEvent(ev)
    }
}

private class SjGestureIconView(
    context: Context,
    kind: Int,
    tint: Int,
    private val ratio: Float = ICON_RATIO,
) : View(context) {
    var kind: Int = kind
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }
    private var tintColor: Int = tint
    private val density = context.resources.displayMetrics.density
    private val stroke =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = ICON_STROKE_DP * density
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val path = Path()

    fun setTint(color: Int) {
        if (tintColor != color) {
            tintColor = color
            invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        // 工具栏用 ICON_RATIO，顶部 32dp 状态条用更大的 ratio，让两个按钮的视觉尺寸统一
        val s = minOf(width, height) * ratio / 24f
        stroke.color = tintColor
        fill.color = tintColor
        fun x(v: Float) = cx + (v - 12f) * s
        fun y(v: Float) = cy + (v - 12f) * s
        when (kind) {
            ICON_PLAY -> {
                path.reset()
                path.moveTo(x(8f), y(5.5f))
                path.lineTo(x(19f), y(12f))
                path.lineTo(x(8f), y(18.5f))
                path.close()
                canvas.drawPath(path, fill)
            }
            ICON_STOP -> {
                val r = 1.6f * s
                canvas.drawRoundRect(RectF(x(6f), y(6f), x(18f), y(18f)), r, r, fill)
            }
            ICON_PAUSE -> {
                val w = 3.4f * s
                val r = 1.2f * s
                canvas.drawRoundRect(RectF(x(7f), y(5.5f), x(7f) + w, y(18.5f)), r, r, fill)
                canvas.drawRoundRect(RectF(x(13.6f), y(5.5f), x(13.6f) + w, y(18.5f)), r, r, fill)
            }
            ICON_RECORD -> {
                canvas.drawCircle(cx, cy, 7.2f * s, stroke)
                canvas.drawCircle(cx, cy, 2.6f * s, fill)
            }
            ICON_PLUS -> {
                canvas.drawLine(x(12f), y(5.5f), x(12f), y(18.5f), stroke)
                canvas.drawLine(x(5.5f), y(12f), x(18.5f), y(12f), stroke)
            }
            ICON_MINUS -> canvas.drawLine(x(5.5f), y(12f), x(18.5f), y(12f), stroke)
            // 滑动：绿①→红① 的弧形右滑箭头（起止点小圆 + 箭头）
            ICON_SWIPE -> {
                canvas.drawCircle(x(5f), y(15.5f), 1.8f * s, fill)
                path.reset()
                path.moveTo(x(7f), y(15.5f))
                path.quadTo(x(12f), y(15.5f), x(17.5f), y(8.5f))
                canvas.drawPath(path, stroke)
                path.reset()
                path.moveTo(x(13f), y(8.5f))
                path.lineTo(x(18f), y(8f))
                path.lineTo(x(17f), y(13f))
                canvas.drawPath(path, stroke)
            }
            ICON_GEAR -> {
                canvas.drawCircle(cx, cy, 3.6f * s, stroke)
                for (i in 0 until 8) {
                    val rad = Math.toRadians(i * 45.0)
                    val cos = kotlin.math.cos(rad).toFloat()
                    val sin = kotlin.math.sin(rad).toFloat()
                    canvas.drawLine(
                        cx + cos * 5.2f * s,
                        cy + sin * 5.2f * s,
                        cx + cos * 7.4f * s,
                        cy + sin * 7.4f * s,
                        stroke,
                    )
                }
            }
            ICON_EYE -> {
                path.reset()
                path.moveTo(x(2.5f), y(12f))
                path.quadTo(x(12f), y(3.5f), x(21.5f), y(12f))
                path.quadTo(x(12f), y(20.5f), x(2.5f), y(12f))
                path.close()
                canvas.drawPath(path, stroke)
                canvas.drawCircle(cx, cy, 2.8f * s, fill)
            }
            ICON_CLOSE -> {
                canvas.drawLine(x(6f), y(6f), x(18f), y(18f), stroke)
                canvas.drawLine(x(18f), y(6f), x(6f), y(18f), stroke)
            }
            ICON_CHEVRON_UP -> {
                path.reset()
                path.moveTo(x(6f), y(15f))
                path.lineTo(x(12f), y(9f))
                path.lineTo(x(18f), y(15f))
                canvas.drawPath(path, stroke)
            }
            // 保存 / 已录制手势：软盘，点开列出已保存手势供加载或删除
            ICON_SAVE -> {
                val r = 1.8f * s
                canvas.drawRoundRect(RectF(x(4f), y(4f), x(20f), y(20f)), r, r, stroke)
                canvas.drawLine(x(8f), y(4f), x(8f), y(10f), stroke)
                canvas.drawLine(x(8f), y(10f), x(16f), y(10f), stroke)
                canvas.drawRoundRect(RectF(x(8f), y(13.5f), x(16f), y(19.5f)), 0.8f * s, 0.8f * s, stroke)
            }
        }
    }
}

@SuppressLint("AccessibilityPolicy")
object SjGestureOverlayController {
    private var svc: A11yService? = null
    private var topBar: View? = null
    private var toolbar: View? = null
    private var hintCard: View? = null
    private var footText: View? = null
    private var bubble: View? = null
    private var toolbarRestore: View? = null
    private var settingsCard: View? = null
    private var plansCard: View? = null
    private var crossLayer: PointOverlayView? = null
    private var captureLayer: PointOverlayView? = null
    /** 常态下每个已布点位的独立可拖动小窗（只覆盖准星周围，不拦截其他区域点击）。 */
    private val pointViews = mutableListOf<DraggablePointView>()
    private var draggingPoint = false
    private var captureMode = CAPTURE_NONE
    private var tickJob: Job? = null
    /** 1.8.2h：工具栏 ▶ 启动后自动隐藏，停止后自动恢复；◎ 眼睛只隐藏/显示点位小窗。 */
    private var toolbarHiddenByRun = false
    private var pointsHidden = false

    private lateinit var stopBtn: SjGestureIconView
    private lateinit var pauseBtn: SjGestureIconView
    private lateinit var loopBtn: TextView
    private lateinit var countText: TextView
    private lateinit var clockText: TextView
    private lateinit var hintStop: TextView
    private lateinit var recordBtn: SjGestureIconView
    private lateinit var pointBtn: SjGestureIconView
    private lateinit var swipeBtn: SjGestureIconView

    private val trace = mutableListOf<SjGesturePoint>()
    private var traceStartAt = 0L

    /** 1.8.1i：横竖屏重排、闲置淡化、回放轨迹小窗的状态。 */
    private var lastScreenW = 0
    private var lastScreenH = 0
    private var lastInteractionAt = 0L
    private var controlsDimmed = false
    private var replayView: ReplayTraceView? = null
    private val replayHandler = Handler(Looper.getMainLooper())
    private var replayHideRunnable: Runnable? = null
    private var coordBubble: View? = null

    fun show(service: A11yService): String? {
        val data = SjGestureStore.snapshot()
        if (!data.enabled) return "手势连点总开关未打开，请先在「手势连点」页启用"
        if (topBar != null) {
            svc = service
            noteInteraction()
            if (bubble != null) restoreFromBubble(service) else attachIfDetached(service)
            refresh()
            return null
        }
        svc = service
        return runCatching { addAll(service) }
            .fold(
                onSuccess = {
                    startTicker()
                    ShanjingToast.show("手势连点面板已打开 · 纯坐标回放，按钮挪位置不会跟着走")
                    refresh()
                    null
                },
                onFailure = { "打开手势连点面板失败：${it.message}" },
            )
    }

    fun hide() {
        val service = svc
        SjGestureRuntime.stop()
        exitCapture(refreshAfter = false)
        tickJob?.cancel()
        tickJob = null
        removeAll(service)
        svc = null
        // 1.8.2h：工具栏 ✕ 与页面「关闭悬浮面板」统一为「关闭即停用」，避免页面仍显示已启用
        if (SjGestureStore.snapshot().enabled) SjGestureStore.setEnabled(false)
    }

    /** 兜底：万一视图在但没挂上（例如被外部卸下过），重新按原 LayoutParams 挂回。 */
    private fun attachIfDetached(service: A11yService) {
        val bar = topBar ?: return
        if (bar.isAttachedToWindow) return
        if (bubble != null || toolbarRestore != null) return
        val wm = service.windowManager()
        listOfNotNull(
            if (captureLayer == null) crossLayer else null,
            captureLayer,
            topBar,
            toolbar,
            hintCard,
            footText,
            settingsCard,
            plansCard,
        ).forEach { view -> runCatching { wm.addView(view, view.layoutParams) } }
    }

    private fun addAll(service: A11yService) {
        val wm = service.windowManager()
        val (sw, sh) = service.screenSize()
        lastScreenW = sw
        lastScreenH = sh

        val cross = PointOverlayView(service)
        cross.mode = CAPTURE_NONE
        wm.addView(cross, overlayParams(sw, sh, 0, 0, touchable = false))
        crossLayer = cross

        val (barX, barY) =
            savedPanelPos(
                service,
                "bar",
                service.dp(8),
                statusBarInset(service) + service.dp(8),
                service.dp(190),
                service.dp(38),
            )
        val bar = buildTopBar(service)
        topBar = bar
        wm.addView(
            bar,
            overlayParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                barX,
                barY,
            ),
        )
        applyEdgeCorners(service, bar, "bar")

        val cell = toolbarCell(service)
        val tools = buildToolbar(service, cell)
        toolbar = tools
        val (toolX, toolY) =
            savedPanelPos(
                service,
                "tool",
                sw - cell - service.dp(8),
                maxOf(service.dp(104), statusBarInset(service) + service.dp(60)),
                cell + service.dp(6),
                cell * 10 + service.dp(10),
            )
        wm.addView(
            tools,
            overlayParams(
                cell + service.dp(6),
                WindowManager.LayoutParams.WRAP_CONTENT,
                toolX,
                toolY,
            ),
        )
        applyEdgeCorners(service, tools, "tool")

        val hint = buildHintCard(service)
        hintCard = hint
        hint.applyGestureExclusion()
        // 常态不显示；仅布点/录制中作为「停止」胶囊出现，不再有整块底部提示卡。
        hint.visibility = View.GONE
        wm.addView(
            hint,
            overlayParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                0,
                -service.dp(28),
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
            ),
        )

        val foot =
            TextView(service).apply {
                text = "1.8.2i · 取帧跟随点击方式，授权只此一处"
                textSize = 10.5f
                setTextColor(SUB)
                gravity = Gravity.CENTER
            }
        footText = foot
        wm.addView(foot, overlayParams(sw, service.dp(16), 0, sh - service.dp(20), touchable = false))
        noteInteraction()
    }

    /** 九宫格锚点基准：col=左/中/右，row=上/中/下。 */
    private fun anchorBase(
        anchor: Int,
        sw: Int,
        sh: Int,
        w: Int,
        h: Int,
        minY: Int,
    ): Pair<Int, Int> {
        val bx =
            when (anchor % 3) {
                0 -> 0
                1 -> (sw - w) / 2
                else -> sw - w
            }
        val maxY = (sh - h).coerceAtLeast(minY)
        val by =
            when (anchor / 3) {
                0 -> minY
                1 -> (minY + maxY) / 2
                else -> maxY
            }
        return bx.coerceAtLeast(0) to by.coerceIn(minY, maxY)
    }

    private fun nearestAnchor(
        x: Int,
        y: Int,
        sw: Int,
        sh: Int,
        w: Int,
        h: Int,
        minY: Int,
    ): Int {
        var best = 0
        var bestDist = Long.MAX_VALUE
        for (a in 0..8) {
            val (bx, by) = anchorBase(a, sw, sh, w, h, minY)
            val d = (x - bx).toLong() * (x - bx) + (y - by).toLong() * (y - by)
            if (d < bestDist) {
                bestDist = d
                best = a
            }
        }
        return best
    }

    /**
     * 按「九宫格锚点 + 相对偏移」恢复位置（1.8.1i）。
     * 兼容旧版只保存绝对 _x/_y 的配置：按屏幕比例换算一次，之后自动迁移为锚点坐标。
     */
    private fun savedPanelPos(
        service: A11yService,
        key: String,
        defX: Int,
        defY: Int,
        w: Int,
        h: Int,
    ): Pair<Int, Int> {
        val prefs = service.getSharedPreferences(PANEL_POS_PREFS, Context.MODE_PRIVATE)
        val (sw, sh) = service.screenSize()
        val minY = statusBarInset(service)
        val maxX = (sw - w).coerceAtLeast(0)
        val maxY = (sh - h).coerceAtLeast(minY)
        if (!prefs.contains("${key}_anchor")) {
            val oldX = prefs.getInt("${key}_x", defX)
            val oldY = prefs.getInt("${key}_y", defY)
            val oldW = prefs.getInt("${key}_w", sw)
            val oldH = prefs.getInt("${key}_h", sh)
            val rx = oldX / oldW.coerceAtLeast(1).toFloat()
            val ry = oldY / oldH.coerceAtLeast(1).toFloat()
            return (rx * sw).toInt().coerceIn(0, maxX) to (ry * sh).toInt().coerceIn(minY, maxY)
        }
        val anchor = prefs.getInt("${key}_anchor", 0).coerceIn(0, 8)
        val (bx, by) = anchorBase(anchor, sw, sh, w, h, minY)
        val dx = prefs.getInt("${key}_dx", 0)
        val dy = prefs.getInt("${key}_dy", 0)
        return (bx + dx).coerceIn(0, maxX) to (by + dy).coerceIn(minY, maxY)
    }

    /** 松手后按最近锚点保存相对偏移，并应用贴边直角。 */
    private fun savePanelPos(service: A11yService, view: View, key: String) {
        val lp = view.layoutParams as? WindowManager.LayoutParams ?: return
        val (sw, sh) = service.screenSize()
        val w = if (view.width > 0) view.width else service.dp(64)
        val h = if (view.height > 0) view.height else service.dp(64)
        val minY = statusBarInset(service)
        val anchor = nearestAnchor(lp.x, lp.y, sw, sh, w, h, minY)
        val (bx, by) = anchorBase(anchor, sw, sh, w, h, minY)
        service
            .getSharedPreferences(PANEL_POS_PREFS, Context.MODE_PRIVATE)
            .edit()
            .putInt("${key}_anchor", anchor)
            .putInt("${key}_dx", lp.x - bx)
            .putInt("${key}_dy", lp.y - by)
            .putInt("${key}_w", sw)
            .putInt("${key}_h", sh)
            .apply()
        applyEdgeCorners(service, view, key)
    }

    /** 贴边圆角：停靠屏幕边缘的一侧变直角，其余保持圆角。 */
    private fun applyEdgeCorners(service: A11yService, view: View, key: String) {
        val lp = view.layoutParams as? WindowManager.LayoutParams ?: return
        val (sw, sh) = service.screenSize()
        val w = if (view.width > 0) view.width else lp.width
        val h = if (view.height > 0) view.height else lp.height
        val edge = service.dp(6)
        view.background =
            edgeRounded(
                if (key == "bar") service.dp(10) else service.dp(14),
                CARD,
                STROKE,
                squareLeft = lp.x <= edge,
                squareRight = lp.x + w >= sw - edge,
                squareTop = lp.y <= statusBarInset(service) + edge,
                squareBottom = lp.y + h >= sh - edge,
            )
    }

    private fun idleAlphaLevel(service: A11yService): Int =
        service
            .getSharedPreferences(PANEL_POS_PREFS, Context.MODE_PRIVATE)
            .getInt(IDLE_ALPHA_KEY, IDLE_ALPHA_DEFAULT)
            .coerceIn(0, 2)

    private fun idleAlphaLabel(level: Int): String =
        when (level) {
            0 -> "关闭"
            1 -> "轻淡 65%"
            else -> "强淡 40%"
        }

    private fun noteInteraction() {
        lastInteractionAt = SystemClock.elapsedRealtime()
        if (controlsDimmed) {
            controlsDimmed = false
            svc?.let { applyControlsAlpha(it) }
        }
    }

    /** 闲置 10 秒后按档位淡化面板；运行中、捕获中或拖动中保持 100% 不透明。 */
    private fun applyControlsAlpha(service: A11yService) {
        val level = idleAlphaLevel(service)
        val alpha =
            if (level == 0 || !controlsDimmed || SjGestureRuntime.running || captureMode != CAPTURE_NONE) {
                1f
            } else if (level == 1) {
                0.65f
            } else {
                0.40f
            }
        listOfNotNull(topBar, toolbar, toolbarRestore, hintCard).forEach { it.alpha = alpha }
        pointViews.forEach { it.alpha = alpha }
    }

    /** 横竖屏 / 分辨率变化后重排全屏层与锚点面板。 */
    private fun reapplyLayout(service: A11yService) {
        val wm = service.windowManager()
        val (sw, sh) = service.screenSize()
        lastScreenW = sw
        lastScreenH = sh
        crossLayer?.let { view ->
            val lp = view.layoutParams as? WindowManager.LayoutParams ?: return@let
            lp.width = sw
            lp.height = sh
            lp.x = 0
            lp.y = 0
            runCatching { wm.updateViewLayout(view, lp) }
        }
        captureLayer?.let { view ->
            val lp = view.layoutParams as? WindowManager.LayoutParams ?: return@let
            lp.width = sw
            lp.height = sh
            lp.x = 0
            lp.y = 0
            runCatching { wm.updateViewLayout(view, lp) }
        }
        footText?.let { view ->
            val lp = view.layoutParams as? WindowManager.LayoutParams ?: return@let
            lp.width = sw
            lp.y = sh - service.dp(20)
            runCatching { wm.updateViewLayout(view, lp) }
        }
        val cell = toolbarCell(service)
        topBar?.let { view ->
            val barW = if (view.width > 0) view.width else service.dp(190)
            val barH = if (view.height > 0) view.height else service.dp(38)
            val (bx, by) =
                savedPanelPos(
                    service,
                    "bar",
                    service.dp(8),
                    statusBarInset(service) + service.dp(8),
                    barW,
                    barH,
                )
            val lp = view.layoutParams as? WindowManager.LayoutParams ?: return@let
            lp.x = bx
            lp.y = by
            runCatching { wm.updateViewLayout(view, lp) }
            applyEdgeCorners(service, view, "bar")
        }
        toolbar?.let { view ->
            val toolW = if (view.width > 0) view.width else cell + service.dp(6)
            val toolH = if (view.height > 0) view.height else cell * 10 + service.dp(10)
            val (bx, by) =
                savedPanelPos(
                    service,
                    "tool",
                    sw - cell - service.dp(8),
                    maxOf(service.dp(104), statusBarInset(service) + service.dp(60)),
                    toolW,
                    toolH,
                )
            val lp = view.layoutParams as? WindowManager.LayoutParams ?: return@let
            lp.x = bx
            lp.y = by
            runCatching { wm.updateViewLayout(view, lp) }
            applyEdgeCorners(service, view, "tool")
        }
        syncPointViews(service)
    }

    private fun movePanel(service: A11yService, view: View, dx: Int, dy: Int) {
        val lp = view.layoutParams as? WindowManager.LayoutParams ?: return
        val (sw, sh) = service.screenSize()
        val w = if (view.width > 0) view.width else service.dp(64)
        val h = if (view.height > 0) view.height else service.dp(64)
        val minY = statusBarInset(service)
        lp.x = (lp.x + dx).coerceIn(0, (sw - w).coerceAtLeast(0))
        lp.y = (lp.y + dy).coerceIn(minY, (sh - h).coerceAtLeast(minY))
        runCatching { service.windowManager().updateViewLayout(view, lp) }
    }

    /** 工具栏按钮格：默认 34dp；屏幕不够高时按 10 个图标等分自动缩小，避免整条超出屏幕。 */
    private fun toolbarCell(service: A11yService): Int {
        val (_, sh) = service.screenSize()
        val avail = sh - statusBarInset(service) - service.dp(28)
        val fit = (avail - service.dp(8)) / 10
        return minOf(service.dp(TOOL_CELL_DP), fit.coerceAtLeast(service.dp(30)))
    }

    private fun overlayParams(
        w: Int,
        h: Int,
        x: Int,
        y: Int,
        touchable: Boolean = true,
        gravity: Int = Gravity.TOP or Gravity.START,
    ) = WindowManager.LayoutParams(
        w,
        h,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT,
    ).apply {
        this.gravity = gravity
        this.x = x
        this.y = y
        if (!touchable) flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
    }

    private fun iconBtn(
        text: String,
        service: A11yService,
        size: Int = 56,
        onClick: () -> Unit,
    ): TextView =
        TextView(service).apply {
            this.text = text
            textSize = 17f
            setTextColor(TEXT)
            gravity = Gravity.CENTER
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(size, size)
        }

    private fun drawIconBtn(
        kind: Int,
        service: A11yService,
        size: Int = 56,
        tint: Int = TEXT,
        ratio: Float = ICON_RATIO,
        onClick: () -> Unit,
    ): SjGestureIconView =
        SjGestureIconView(service, kind, tint, ratio).apply {
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(size, size)
        }

    /** 顶部白色圆角状态条（1.8.1h 与工具条同为 38dp）：▶ | ‖ | ↻ 00   +   ⊙ 00 / 00、00:00:00 */
    private fun buildTopBar(service: A11yService): View {
        val barH = service.dp(38)
        val row =
            DraggableLayout(
                service,
                onMove = { dx, dy -> topBar?.let { movePanel(service, it, dx, dy) } },
                onDrop = { topBar?.let { savePanelPos(service, it, "bar") } },
                onActivity = { noteInteraction() },
            ).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = rounded(service.dp(10), CARD, STROKE)
                minimumHeight = barH
                setPadding(service.dp(4), 0, service.dp(10), 0)
                elevation = service.dp(4).toFloat()
            }
        // 与工具栏完全同款 Canvas 自绘图标 + TEXT 颜色，38dp 格内按 0.78 比例画满
        stopBtn =
            drawIconBtn(ICON_PLAY, service, barH, TEXT, ICON_RATIO) {
                if (SjGestureRuntime.running) {
                    SjGestureRuntime.stop()
                } else {
                    val err = SjGestureRuntime.start(service)
                    if (err != null) ShanjingToast.show(err)
                }
                refresh()
            }
        pauseBtn =
            drawIconBtn(ICON_PAUSE, service, barH, TEXT, ICON_RATIO) {
                SjGestureRuntime.togglePause()
                refresh()
            }
        loopBtn =
            TextView(service).apply {
                text = "↻ 00"
                textSize = 12f
                setTextColor(TEXT)
                gravity = Gravity.CENTER
                minWidth = service.dp(48)
                minHeight = barH
                setPadding(service.dp(4), 0, service.dp(2), 0)
                setOnClickListener { cycleLoopMode() }
            }
        val sep =
            View(service).apply {
                layoutParams = LinearLayout.LayoutParams(1, service.dp(20))
                setBackgroundColor(STROKE)
            }
        val sep2 =
            View(service).apply {
                layoutParams = LinearLayout.LayoutParams(1, service.dp(20))
                setBackgroundColor(STROKE)
            }
        val nums =
            LinearLayout(service).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.END
                // 不再用 weight 撑满整行，状态条按内容收紧成胶囊
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                )
                setPadding(service.dp(8), 0, 0, 0)
            }
        countText =
            TextView(service).apply {
                text = "⊙ 00 / 00"
                textSize = 10f
                setTextColor(SUB)
                gravity = Gravity.END
            }
        clockText =
            TextView(service).apply {
                text = "00:00:00"
                textSize = 13f
                setTextColor(TEXT)
                gravity = Gravity.END
                setTypeface(null, Typeface.BOLD)
            }
        nums.addView(countText)
        nums.addView(clockText)
        row.addView(stopBtn)
        row.addView(sep)
        row.addView(pauseBtn)
        row.addView(sep2)
        row.addView(loopBtn)
        row.addView(nums)
        return row
    }

    /** 循环模式：不限 / 最多 5 轮 / 最多 10 轮 / 最多 10 次 / 最多 50 次。 */
    private fun loopLabel(maxRounds: Int, maxActions: Int): String =
        when {
            maxRounds > 0 -> "↻ ${maxRounds}轮"
            maxActions > 0 -> "↻ ${maxActions}次"
            else -> "↻ 00"
        }

    private fun cycleLoopMode() {
        val plan = SjGestureStore.activePlan() ?: return
        val (rounds, actions, label) =
            when {
                plan.maxRounds == 0 && plan.maxActions == 0 -> Triple(5, 0, "循环模式：最多 5 轮")
                plan.maxRounds == 5 -> Triple(10, 0, "循环模式：最多 10 轮")
                plan.maxRounds == 10 -> Triple(0, 10, "循环模式：最多 10 次动作")
                plan.maxRounds == 0 && plan.maxActions == 10 -> Triple(0, 50, "循环模式：最多 50 次动作")
                else -> Triple(0, 0, "循环模式：不限轮次")
            }
        SjGestureStore.updatePlanFields(plan.id) {
            it.copy(maxRounds = rounds, maxActions = actions)
        }
        ShanjingToast.show(label)
        refresh()
    }

    /** 右侧白色圆角竖排纯图标工具栏：▶ ● ＋ － ↝ 💾 ⚙ ◎ ✕ ⌃ */
    private fun buildToolbar(service: A11yService, cell: Int): View {
        val column =
            DraggableLayout(
                service,
                onMove = { dx, dy -> toolbar?.let { movePanel(service, it, dx, dy) } },
                onDrop = { toolbar?.let { savePanelPos(service, it, "tool") } },
                onActivity = { noteInteraction() },
            ).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                background = rounded(service.dp(14), CARD, STROKE)
                setPadding(service.dp(3), service.dp(5), service.dp(3), service.dp(5))
                elevation = service.dp(6).toFloat()
            }
        recordBtn =
            drawIconBtn(ICON_RECORD, service, cell) {
                if (captureMode == CAPTURE_RECORD) finishCapture()
                else enterCapture(CAPTURE_RECORD)
            }
        pointBtn =
            drawIconBtn(ICON_PLUS, service, cell) {
                // 1.8.1f：点一下「＋」立即落一个可拖动的第 N+1 号准星，松手即存并退出
                if (captureMode == CAPTURE_POINT_ONCE) exitCapture()
                else enterCapture(CAPTURE_POINT_ONCE)
            }
        swipeBtn =
            drawIconBtn(ICON_SWIPE, service, cell) {
                if (captureMode == CAPTURE_SWIPE) finishCapture()
                else enterCapture(CAPTURE_SWIPE)
            }
        val items =
            listOf(
                drawIconBtn(ICON_PLAY, service, cell) {
                    val err = SjGestureRuntime.start(service)
                    if (err != null) ShanjingToast.show(err)
                    else collapseToolbarForRun(service)
                },
                recordBtn,
                pointBtn,
                drawIconBtn(ICON_MINUS, service, cell) { deleteLastStep() },
                swipeBtn,
                drawIconBtn(ICON_SAVE, service, cell) { togglePlansCard(service) },
                drawIconBtn(ICON_GEAR, service, cell) { toggleSettingsCard(service) },
                drawIconBtn(ICON_EYE, service, cell) { togglePointsVisible(service) },
                drawIconBtn(ICON_CLOSE, service, cell) { hide() },
                drawIconBtn(ICON_CHEVRON_UP, service, cell) { collapseToolbar(service) },
            )
        items.forEach { column.addView(it) }
        return column
    }

    /** 底部白色提示卡：常态说明 ＋/－，捕获态提供醒目的「■ 停止录制 / ■ 完成布点」。 */
    /** 仅布点/录制中出现：「■ 停止录制 / ■ 完成布点」胶囊；常态完全隐藏。 */
    private fun buildHintCard(service: A11yService): View {
        val stop =
            TextView(service).apply {
                text = "■ 停止录制"
                textSize = 15f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                background = rounded(service.dp(26), ACCENT)
                minHeight = service.dp(52)
                minWidth = service.dp(176)
                setPadding(service.dp(28), service.dp(10), service.dp(28), service.dp(10))
                elevation = service.dp(8).toFloat()
                visibility = View.GONE
                setOnClickListener { finishCapture() }
            }
        hintStop = stop
        return stop
    }

    /** ⚙ 设置卡：直接在悬浮面板上调整当前计划模式与五项运行参数。 */
    private fun toggleSettingsCard(service: A11yService) {
        dismissPlansCard()
        if (settingsCard != null) {
            dismissSettingsCard()
            return
        }
        exitCapture(refreshAfter = false)
        val plan = SjGestureStore.activePlan()
        if (plan == null) {
            ShanjingToast.show("还没有可用的手势计划")
            return
        }
        val col =
            LinearLayout(service).apply {
                orientation = LinearLayout.VERTICAL
                background = rounded(service.dp(12), CARD, STROKE)
                setPadding(service.dp(16), service.dp(14), service.dp(16), service.dp(12))
                elevation = service.dp(8).toFloat()
            }
        val title =
            TextView(service).apply {
                text = "设置 · ${plan.name}"
                textSize = 15f
                setTextColor(TEXT)
                setTypeface(null, Typeface.BOLD)
                setPadding(0, 0, 0, service.dp(6))
            }
        col.addView(title)

        val modeRow =
            LinearLayout(service).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, service.dp(4), 0, service.dp(4))
            }
        val modeButtons = mutableListOf<Pair<TextView, String>>()
        listOf("布点连点" to SJ_GESTURE_MODE_POINTS, "录制回放" to SJ_GESTURE_MODE_ACTIONS)
            .forEach { (label, mode) ->
                val b =
                    TextView(service).apply {
                        text = label
                        textSize = 13f
                        minHeight = service.dp(44)
                        gravity = Gravity.CENTER
                        setPadding(service.dp(14), service.dp(10), service.dp(14), service.dp(10))
                        setOnClickListener {
                            val id = SjGestureStore.activePlan()?.id ?: return@setOnClickListener
                            SjGestureStore.setPlanMode(id, mode)
                            paintModeButtons(modeButtons)
                            refresh()
                        }
                    }
                modeButtons += b to mode
                modeRow.addView(b)
            }
        paintModeButtons(modeButtons)
        col.addView(modeRow)

        // 1.8.2h 对齐原点击助手「轻点设定」：按 #1/#2 点位独立设延迟 / 重复次数 / 持续时间
        val initialPlan = plan
        if (initialPlan.mode == SJ_GESTURE_MODE_POINTS && initialPlan.tapPoints.isNotEmpty()) {
            var selectedIndex = 0
            val pointTitle =
                TextView(service).apply {
                    text = "轻点设定 · 点编号切换点位"
                    textSize = 12f
                    setTextColor(SUB)
                    setPadding(0, service.dp(8), 0, service.dp(2))
                }
            col.addView(pointTitle)
            val pointRow =
                LinearLayout(service).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, service.dp(2), 0, service.dp(4))
                }
            val pointButtons = mutableListOf<Pair<TextView, Int>>()
            val pointRepainters = mutableListOf<() -> Unit>()
            fun paintPointButtons() {
                val current = SjGestureStore.activePlan()
                pointButtons.forEach { (view, idx) ->
                    val active = idx == selectedIndex && idx < (current?.tapPoints?.size ?: 0)
                    view.setTextColor(if (active) ACCENT else SUB)
                    view.setBackgroundResource(0)
                    view.background = if (active) rounded(service.dp(6), ACCENT_BG) else null
                }
            }
            initialPlan.tapPoints.indices.forEach { idx ->
                val b =
                    TextView(service).apply {
                        text = "#${idx + 1}"
                        textSize = 13f
                        minWidth = service.dp(40)
                        minHeight = service.dp(38)
                        gravity = Gravity.CENTER
                        setOnClickListener {
                            selectedIndex = idx
                            paintPointButtons()
                            pointRepainters.forEach { it() }
                        }
                    }
                pointButtons += b to idx
                pointRow.addView(b)
            }
            paintPointButtons()
            col.addView(pointRow)

            fun pointParamRow(
                label: String,
                read: (SjGesturePoint) -> String,
                step: (SjGesturePoint, Int) -> SjGesturePoint,
            ) {
                val row =
                    LinearLayout(service).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, service.dp(2), 0, service.dp(2))
                    }
                val valueText =
                    TextView(service).apply {
                        textSize = 13f
                        setTextColor(TEXT)
                        layoutParams =
                            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    }
                fun repaint() {
                    val current = SjGestureStore.activePlan()
                    val p = current?.tapPoints?.getOrNull(selectedIndex)
                    valueText.text = if (p == null) label else "$label  ${read(p)}"
                }
                repaint()
                pointRepainters += ::repaint
                fun applyStep(delta: Int) {
                    val id = SjGestureStore.activePlan()?.id ?: return
                    val idx = selectedIndex
                    SjGestureStore.updatePlanFields(id) { planNow ->
                        val pts = planNow.tapPoints.toMutableList()
                        val p = pts.getOrNull(idx) ?: return@updatePlanFields planNow
                        pts[idx] = sjNormalizePointOption(step(p, delta))
                        planNow.copy(tapPoints = pts)
                    }
                    repaint()
                    refresh()
                }
                val minus = iconBtn("－", service, 48) { applyStep(-1) }
                val plus = iconBtn("＋", service, 48) { applyStep(1) }
                row.addView(valueText)
                row.addView(minus)
                row.addView(plus)
                col.addView(row)
            }
            pointParamRow(
                "下一动作延迟",
                { if (it.delayMs == 0L) "沿用计划" else "${it.delayMs} 毫秒" },
                { p, d -> p.copy(delayMs = (p.delayMs + d * 10).coerceIn(0L, 600_000L)) },
            )
            pointParamRow(
                "重复次数",
                { "${it.repeat} 次" },
                { p, d -> p.copy(repeat = (p.repeat + d).coerceIn(1, 100)) },
            )
            pointParamRow(
                "持续时间",
                { if (it.holdMs == 0L) "沿用计划" else "${it.holdMs} 毫秒" },
                { p, d -> p.copy(holdMs = (p.holdMs + d * 10).coerceIn(0L, 60_000L)) },
            )
        }

        fun paramRow(
            label: String,
            read: (SjGesturePlan) -> String,
            step: (SjGesturePlan, Int) -> SjGesturePlan,
        ) {
            val row =
                LinearLayout(service).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, service.dp(2), 0, service.dp(2))
                }
            val valueText =
                TextView(service).apply {
                    textSize = 13f
                    setTextColor(TEXT)
                    layoutParams =
                        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
            fun repaint() {
                val current = SjGestureStore.activePlan()
                valueText.text = if (current == null) label else "$label  ${read(current)}"
            }
            repaint()
            val minus =
                iconBtn("－", service, 56) {
                    val id = SjGestureStore.activePlan()?.id ?: return@iconBtn
                    SjGestureStore.updatePlanFields(id) { step(it, -1) }
                    repaint()
                    refresh()
                }
            val plus =
                iconBtn("＋", service, 56) {
                    val id = SjGestureStore.activePlan()?.id ?: return@iconBtn
                    SjGestureStore.updatePlanFields(id) { step(it, 1) }
                    repaint()
                    refresh()
                }
            row.addView(valueText)
            row.addView(minus)
            row.addView(plus)
            col.addView(row)
        }

        val idleRow =
            LinearLayout(service).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, service.dp(2), 0, service.dp(2))
            }
        val idleText =
            TextView(service).apply {
                textSize = 13f
                setTextColor(TEXT)
                layoutParams =
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
        fun repaintIdle() {
            idleText.text = "闲置淡化  ${idleAlphaLabel(idleAlphaLevel(service))}"
        }
        repaintIdle()
        val idleBtn =
            TextView(service).apply {
                text = "切换"
                textSize = 13f
                setTextColor(ACCENT)
                minHeight = service.dp(44)
                gravity = Gravity.CENTER
                setPadding(service.dp(14), 0, service.dp(14), 0)
                setOnClickListener {
                    val next = (idleAlphaLevel(service) + 1) % 3
                    service
                        .getSharedPreferences(PANEL_POS_PREFS, Context.MODE_PRIVATE)
                        .edit()
                        .putInt(IDLE_ALPHA_KEY, next)
                        .apply()
                    repaintIdle()
                    noteInteraction()
                }
            }
        idleRow.addView(idleText)
        idleRow.addView(idleBtn)
        col.addView(idleRow)

        paramRow(
            "动作间隔",
            { "${it.loopIntervalMs} 毫秒" },
            { p, d -> p.copy(loopIntervalMs = (p.loopIntervalMs + d * 10).coerceIn(0L, 600_000L)) },
        )
        paramRow(
            "执行次数",
            { if (it.maxActions == 0) "不限" else "${it.maxActions} 次" },
            { p, d -> p.copy(maxActions = (p.maxActions + d).coerceIn(0, 100_000)) },
        )
        paramRow(
            "按住延迟",
            { "${it.holdMs} 毫秒" },
            { p, d -> p.copy(holdMs = sjClampDuration(p.holdMs + d * 10)) },
        )
        paramRow(
            "回圈延迟",
            { "${it.roundDelayMs} 毫秒" },
            { p, d -> p.copy(roundDelayMs = (p.roundDelayMs + d * 10).coerceIn(0L, 600_000L)) },
        )
        paramRow(
            "延迟启动",
            { "${it.startDelayMs / 1000} 秒" },
            { p, d -> p.copy(startDelayMs = (p.startDelayMs + d * 1000).coerceIn(0L, 600_000L)) },
        )
        val close =
            TextView(service).apply {
                text = "完成"
                textSize = 15f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                minHeight = service.dp(52)
                background = rounded(service.dp(8), ACCENT)
                setPadding(0, service.dp(8), 0, service.dp(8))
                setOnClickListener { dismissSettingsCard() }
            }
        close.layoutParams =
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = service.dp(8) }
        col.addView(close)

        val (sw, sh) = service.screenSize()
        val card =
            ScrollView(service).apply {
                addView(col)
                layoutParams =
                    overlayParams(
                        sw - service.dp(88),
                        (sh - statusBarInset(service) - service.dp(150)).coerceAtLeast(service.dp(240)),
                        service.dp(16),
                        service.dp(116),
                    )
            }
        service.windowManager().addView(card, card.layoutParams)
        settingsCard = card
        bringControlsToFront(service)
    }

    private fun paintModeButtons(buttons: List<Pair<TextView, String>>) {
        val current = SjGestureStore.activePlan()?.mode
        buttons.forEach { (view, mode) ->
            val active = mode == current
            view.setTextColor(if (active) ACCENT else SUB)
            view.setBackgroundColor(if (active) ACCENT_BG else Color.TRANSPARENT)
        }
    }

    private fun dismissSettingsCard() {
        val view = settingsCard ?: return
        runCatching { svc?.windowManager()?.removeView(view) }
        settingsCard = null
    }

    /** 💾 保存按钮：列出已保存手势，可直接加载或删除（1.8.1f）。 */
    private fun togglePlansCard(service: A11yService) {
        if (plansCard != null) {
            dismissPlansCard()
            return
        }
        dismissSettingsCard()
        exitCapture(refreshAfter = false)
        val data = SjGestureStore.snapshot()
        val col =
            LinearLayout(service).apply {
                orientation = LinearLayout.VERTICAL
                background = rounded(service.dp(12), CARD, STROKE)
                setPadding(service.dp(14), service.dp(12), service.dp(14), service.dp(10))
                elevation = service.dp(8).toFloat()
            }
        col.addView(
            TextView(service).apply {
                text = "已保存手势 · ${data.plans.size}"
                textSize = 15f
                setTextColor(TEXT)
                setTypeface(null, Typeface.BOLD)
                setPadding(0, 0, 0, service.dp(8))
            },
        )
        if (data.plans.isEmpty()) {
            col.addView(
                TextView(service).apply {
                    text = "还没有保存的手势，点「＋」布点或「●」录制"
                    textSize = 12.5f
                    setTextColor(SUB)
                    setPadding(0, service.dp(10), 0, service.dp(10))
                },
            )
        }
        var confirmDeleteId: String? = null
        data.plans.forEach { plan ->
            val active = plan.id == data.activePlanId
            val row =
                LinearLayout(service).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = rounded(service.dp(8), if (active) ACCENT_BG else Color.TRANSPARENT)
                    setPadding(service.dp(8), service.dp(6), service.dp(4), service.dp(6))
                }
            val info =
                LinearLayout(service).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams =
                        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
            val stepText =
                if (plan.mode == SJ_GESTURE_MODE_ACTIONS) "${plan.actions.size} 条动作"
                else "${plan.tapPoints.size} 个点"
            info.addView(
                TextView(service).apply {
                    text = plan.name.ifBlank { "手势计划" } + if (active) "  ● 当前" else ""
                    textSize = 13.5f
                    setTextColor(if (active) ACCENT else TEXT)
                    setTypeface(null, Typeface.BOLD)
                },
            )
            info.addView(
                TextView(service).apply {
                    text = stepText + (if (plan.enabled) " · 已启用" else " · 未启用")
                    textSize = 11f
                    setTextColor(SUB)
                },
            )
            row.addView(info)
            val loadBtn =
                TextView(service).apply {
                    text = "加载"
                    textSize = 12.5f
                    setTextColor(ACCENT)
                    minHeight = service.dp(40)
                    gravity = Gravity.CENTER
                    setPadding(service.dp(10), 0, service.dp(10), 0)
                    setOnClickListener {
                        SjGestureStore.setActivePlanId(plan.id)
                        if (!plan.enabled) {
                            SjGestureStore.updatePlanFields(plan.id) { it.copy(enabled = true) }
                        }
                        ShanjingToast.show("已加载「${plan.name.ifBlank { "手势计划" }}」· $stepText")
                        dismissPlansCard()
                        refresh()
                    }
                }
            val delBtn =
                TextView(service).apply {
                    text = "删除"
                    textSize = 12.5f
                    setTextColor(SUB)
                    minHeight = service.dp(40)
                    gravity = Gravity.CENTER
                    setPadding(service.dp(10), 0, service.dp(10), 0)
                    setOnClickListener {
                        if (confirmDeleteId != plan.id) {
                            confirmDeleteId = plan.id
                            text = "确认删"
                            setTextColor(0xFFD64545.toInt())
                            return@setOnClickListener
                        }
                        SjGestureStore.removePlan(plan.id)
                        ShanjingToast.show("已删除「${plan.name.ifBlank { "手势计划" }}」")
                        dismissPlansCard()
                        togglePlansCard(service)
                        refresh()
                    }
                }
            row.addView(loadBtn)
            row.addView(delBtn)
            col.addView(
                row,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = service.dp(4) },
            )
        }
        val close =
            TextView(service).apply {
                text = "完成"
                textSize = 14f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                minHeight = service.dp(44)
                background = rounded(service.dp(8), ACCENT)
                setOnClickListener { dismissPlansCard() }
            }
        col.addView(
            close,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = service.dp(8) },
        )

        val (sw, sh) = service.screenSize()
        val scroll =
            ScrollView(service).apply {
                addView(col)
            }
        val card =
            scroll.apply {
                layoutParams =
                    overlayParams(
                        sw - service.dp(88),
                        if (data.plans.size > 5) (sh - service.dp(180)).coerceAtLeast(service.dp(240))
                        else WindowManager.LayoutParams.WRAP_CONTENT,
                        service.dp(16),
                        service.dp(80),
                    )
            }
        service.windowManager().addView(card, card.layoutParams)
        plansCard = card
        bringControlsToFront(service)
    }

    private fun dismissPlansCard() {
        val view = plansCard ?: return
        runCatching { svc?.windowManager()?.removeView(view) }
        plansCard = null
    }

    private fun rounded(radius: Int, fill: Int, stroke: Int? = null) =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius.toFloat()
            setColor(fill)
            if (stroke != null) setStroke(1, stroke)
        }

    /** 工具栏「－」：按当前计划模式删除最后一个点或最后一个动作（滑动 / 录制）。 */
    private fun deleteLastStep() {
        val plan = SjGestureStore.activePlan()
        if (plan == null) {
            ShanjingToast.show("还没有手势计划")
            return
        }
        if (plan.mode == SJ_GESTURE_MODE_ACTIONS && plan.actions.isNotEmpty()) {
            SjGestureStore.removeLastAction(plan.id)
            ShanjingToast.show("已删除最后一个动作，剩 ${plan.actions.size - 1} 个")
        } else {
            val left = SjGestureStore.removeLastPoint(plan.id)
            ShanjingToast.show("已移除最后一个点，剩 $left 个")
        }
        refresh()
    }

    private fun collapseAll(service: A11yService) {
        toolbarHiddenByRun = false
        pointsHidden = false
        exitCapture(refreshAfter = false)
        dismissSettingsCard()
        dismissPlansCard()
        removePointViews(service)
        listOfNotNull(
            topBar,
            toolbar,
            toolbarRestore,
            hintCard,
            footText,
            bubble,
            crossLayer,
        ).forEach { runCatching { service.windowManager().removeView(it) } }
        val b =
            TextView(service).apply {
                text = "手"
                textSize = 24f
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                background = rounded(service.dp(28), ACCENT)
                elevation = service.dp(6).toFloat()
                setOnClickListener { restoreFromBubble(service) }
            }
        val size = service.dp(56)
        val (sw, sh) = service.screenSize()
        service.windowManager().addView(
            b,
            overlayParams(size, size, sw - size - service.dp(14), (sh * 0.72f).toInt()),
        )
        bubble = b
    }

    private fun restoreFromBubble(service: A11yService) {
        val wm = service.windowManager()
        bubble?.let { runCatching { wm.removeView(it) } }
        bubble = null
        val tools = if (toolbarRestore != null) toolbarRestore else toolbar
        listOfNotNull(crossLayer, topBar, tools, hintCard, footText).forEach {
            runCatching { wm.addView(it, it.layoutParams) }
        }
        refresh()
    }

    /** ⌃ 只收起工具栏，状态条 / 提示卡 / 准星继续保留；点右侧「☰」恢复。 */
    private fun collapseToolbar(service: A11yService) {
        dismissSettingsCard()
        val wm = service.windowManager()
        toolbar?.let { runCatching { wm.removeView(it) } }
        toolbarRestore?.let { runCatching { wm.removeView(it) } }
        val size = service.dp(56)
        val (sw, _) = service.screenSize()
        val b =
            TextView(service).apply {
                text = "☰"
                textSize = 23f
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                background = rounded(service.dp(10), ACCENT)
                elevation = service.dp(6).toFloat()
                setOnClickListener { restoreToolbar(service) }
            }
        wm.addView(b, overlayParams(size, size, sw - service.dp(64), service.dp(104)))
        toolbarRestore = b
        ShanjingToast.show("工具栏已收起，点右侧「☰」恢复")
    }

    private fun restoreToolbar(service: A11yService) {
        val wm = service.windowManager()
        toolbarRestore?.let { runCatching { wm.removeView(it) } }
        toolbarRestore = null
        toolbar?.let { runCatching { wm.addView(it, it.layoutParams) } }
        bringControlsToFront(service)
    }

    /** 1.8.2h：工具栏 ▶ 启动后隐藏工具栏，暂停/停止归顶部状态条。 */
    private fun collapseToolbarForRun(service: A11yService) {
        dismissSettingsCard()
        dismissPlansCard()
        val wm = service.windowManager()
        toolbarRestore?.let { runCatching { wm.removeView(it) } }
        toolbarRestore = null
        toolbar?.let { runCatching { wm.removeView(it) } }
        toolbarHiddenByRun = true
        // 启动后工具栏离场，必须把顶部状态条重新置顶，否则会被全屏透明层压住点不到停止/暂停
        bringControlsToFront(service)
        noteInteraction()
    }

    /** 停止后自动恢复工具栏到原位置，避免找不到布点/设置入口。 */
    private fun restoreToolbarAfterRun(service: A11yService) {
        if (!toolbarHiddenByRun) return
        toolbarHiddenByRun = false
        toolbar?.let { runCatching { service.windowManager().addView(it, it.layoutParams) } }
        bringControlsToFront(service)
        noteInteraction()
    }

    /** ◎ 眼睛：只隐藏/显示所有点位小窗，不动状态条与工具栏。 */
    private fun togglePointsVisible(service: A11yService) {
        pointsHidden = !pointsHidden
        if (pointsHidden) {
            removePointViews(service)
            ShanjingToast.show("已隐藏所有点位，再点 ◎ 恢复")
        } else {
            syncPointViews(service)
            ShanjingToast.show("已显示所有点位")
        }
        noteInteraction()
    }

    private fun enterCapture(mode: Int) {
        val service = svc ?: return
        dismissSettingsCard()
        dismissPlansCard()
        val wm = service.windowManager()
        crossLayer?.let { runCatching { wm.removeView(it) } }
        captureLayer?.let { runCatching { wm.removeView(it) } }
        val (sw, sh) = service.screenSize()
        val layer = PointOverlayView(service)
        layer.mode = mode
        layer.onActivity = { noteInteraction() }
        if (mode == CAPTURE_POINT_ONCE) {
            // 点「＋」立即出现第 N+1 号蓝色准星；拖到目标松手，或直接点目标位置即保存
            layer.pendingPoint = SjGesturePoint(0.5f, 0.5f)
            layer.onPlacePoint = { p ->
                val plan = SjGestureStore.activePlan()
                if (plan != null) {
                    val index = SjGestureStore.addPoint(plan.id, p)
                    ShanjingToast.show("已布第 $index 个点")
                } else {
                    ShanjingToast.show("还没有可用的手势计划")
                }
                exitCapture()
            }
            layer.onCancelPoint = { exitCapture() }
        }
        layer.onRecordFinish = { points, duration ->
            val action = sjActionFromTrace(points, duration, SjGestureStore.activePlan()?.holdMs ?: 40L)
            val plan = SjGestureStore.activePlan()
            if (action != null && plan != null) {
                SjGestureStore.addAction(plan.id, action)
                ShanjingToast.show("已记录 ${action.type} 动作")
            }
            refresh()
        }
        layer.onSwipeFinish = { action ->
            val plan = SjGestureStore.activePlan()
            if (plan != null) {
                SjGestureStore.addAction(plan.id, action)
                ShanjingToast.show("已添加${if (action.type == "PATH") "曲线" else "滑动"}轨迹 ①(绿)→①(红) · 继续画或点 ■ 完成")
                // 刚布的新点位应可见，避免眼睛隐藏状态下画完找不到
                if (pointsHidden) {
                    pointsHidden = false
                    syncPointViews(service)
                }
            }
            refresh()
        }
        captureMode = mode
        wm.addView(layer, overlayParams(sw, sh, 0, 0, touchable = true))
        captureLayer = layer
        // 全屏捕获层必须在最底层，否则会盖住工具栏与「■ 停止录制」按钮。
        bringControlsToFront(service)
        refresh()
    }

    /** 把状态条 / 工具栏 / 提示卡 / 页脚提到 WindowManager 最上层。 */
    private fun bringControlsToFront(service: A11yService) {
        val wm = service.windowManager()
        // 点位小窗排在状态条/工具栏之下，避免挡住按钮；拖动中的点位不动，防止打断手势
        if (!draggingPoint) {
            pointViews.forEach { view ->
                runCatching {
                    val lp = view.layoutParams
                    wm.removeView(view)
                    wm.addView(view, lp)
                }
            }
        }
        // 运行期间工具栏已隐藏，不能再挂回，否则「启动即隐」失效
        listOfNotNull(topBar, if (toolbarHiddenByRun) null else toolbar, toolbarRestore, hintCard, footText, settingsCard, plansCard).forEach { view ->
            runCatching {
                val lp = view.layoutParams
                wm.removeView(view)
                wm.addView(view, lp)
            }
        }
    }

    /** 常态下把每个已布点位渲染成独立可拖动小窗，按住即可拖动改坐标。 */
    private fun syncPointViews(service: A11yService) {
        if (draggingPoint || pointsHidden) return
        val points =
            if (bubble == null && captureMode == CAPTURE_NONE) {
                SjGestureStore.activePlan()?.tapPoints.orEmpty()
            } else {
                emptyList()
            }
        val wm = service.windowManager()
        val (sw, sh) = service.screenSize()
        val cell = service.dp(44)
        if (points.size != pointViews.size) {
            removePointViews(service)
            points.forEachIndexed { idx, p ->
                val view =
                    DraggablePointView(
                        service,
                        idx,
                        cell,
                        onDragState = { draggingPoint = it },
                        onMoved = { i, np -> movePointAt(i, np) },
                        onDragging = { sx, sy, fine -> showCoordBubble(service, sx, sy, fine) },
                        onActivity = { noteInteraction() },
                    )
                val lp =
                    overlayParams(
                        cell,
                        cell,
                        (p.x * sw).toInt() - cell / 2,
                        (p.y * sh).toInt() - cell / 2,
                    )
                runCatching { wm.addView(view, lp) }
                pointViews += view
            }
            bringControlsToFront(service)
            return
        }
        points.forEachIndexed { idx, p ->
            val view = pointViews[idx]
            val lp = view.layoutParams as? WindowManager.LayoutParams ?: return@forEachIndexed
            val nx = (p.x * sw).toInt() - cell / 2
            val ny = (p.y * sh).toInt() - cell / 2
            if (lp.x != nx || lp.y != ny) {
                lp.x = nx
                lp.y = ny
                runCatching { wm.updateViewLayout(view, lp) }
            }
        }
    }

    private fun removePointViews(service: A11yService) {
        val wm = service.windowManager()
        pointViews.forEach { runCatching { wm.removeView(it) } }
        pointViews.clear()
    }

    /** 拖动已有点位后写回百分比坐标并持久化。 */
    private fun movePointAt(index: Int, point: SjGesturePoint) {
        val plan = SjGestureStore.activePlan() ?: return
        val list = plan.tapPoints.toMutableList()
        if (index !in list.indices) return
        list[index] = point
        SjGestureStore.updatePlanFields(plan.id) { it.copy(tapPoints = list) }
        ShanjingToast.show("已移动第 ${index + 1} 个点")
        refresh()
    }

    /** 拖动点位时的坐标气泡：贴底自动翻到上方，并显示 1/5 精调标记。 */
    private fun showCoordBubble(service: A11yService, sx: Int, sy: Int, fine: Boolean) {
        if (sx < 0 || sy < 0) {
            hideCoordBubble(service)
            return
        }
        val wm = service.windowManager()
        val (sw, sh) = service.screenSize()
        val label =
            "${(sx * 100f / sw.coerceAtLeast(1)).toInt()}%, ${(sy * 100f / sh.coerceAtLeast(1)).toInt()}%" +
                if (fine) " · 1/5" else ""
        val view =
            (coordBubble as? TextView)
                ?: TextView(service).apply {
                    textSize = 11f
                    setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER
                    background = rounded(service.dp(8), 0xEE1B1F22.toInt())
                    setPadding(service.dp(8), service.dp(4), service.dp(8), service.dp(4))
                    coordBubble = this
                    runCatching {
                        wm.addView(
                            this,
                            overlayParams(
                                WindowManager.LayoutParams.WRAP_CONTENT,
                                WindowManager.LayoutParams.WRAP_CONTENT,
                                0,
                                0,
                                touchable = false,
                            ),
                        )
                    }
                }
        view.text = label
        val lp = view.layoutParams as? WindowManager.LayoutParams ?: return
        val bw = if (view.width > 0) view.width else service.dp(120)
        val bh = if (view.height > 0) view.height else service.dp(28)
        lp.x = (sx - bw / 2).coerceIn(0, (sw - bw).coerceAtLeast(0))
        val by =
            if (sy + service.dp(48) > sh) {
                sy - bh - service.dp(34)
            } else {
                sy + service.dp(28)
            }
        lp.y = by.coerceIn(statusBarInset(service), (sh - bh).coerceAtLeast(0))
        runCatching { wm.updateViewLayout(view, lp) }
    }

    private fun hideCoordBubble(service: A11yService) {
        val view = coordBubble ?: return
        coordBubble = null
        runCatching { service.windowManager().removeView(view) }
    }

    /** 停止录制 / 完成布点 / 完成滑动：显式保存并退出捕获态。 */
    private fun finishCapture() {
        val mode = captureMode
        exitCapture()
        if (mode != CAPTURE_NONE) {
            ShanjingToast.show(
                when (mode) {
                    CAPTURE_RECORD -> "已停止录制并保存"
                    CAPTURE_SWIPE -> "已完成滑动添加"
                    CAPTURE_POINT_ONCE -> "已取消布点"
                    else -> "已完成布点"
                },
            )
        }
    }

    private fun exitCapture(refreshAfter: Boolean = true) {
        val service = svc
        captureLayer?.let { view ->
            runCatching { service?.windowManager()?.removeView(view) }
        }
        captureLayer = null
        // 恢复常驻准星层（保持最底层），再把控件提到上层
        if (bubble == null && crossLayer != null && service != null) {
            runCatching {
                crossLayer?.layoutParams?.let { service.windowManager().addView(crossLayer, it) }
            }
            bringControlsToFront(service)
        }
        captureMode = CAPTURE_NONE
        trace.clear()
        if (refreshAfter) refresh()
    }

    private fun removeAll(service: A11yService?) {
        if (service == null) return
        removePointViews(service)
        hideCoordBubble(service)
        replayHideRunnable?.let { replayHandler.removeCallbacks(it) }
        replayHideRunnable = null
        replayView?.let { runCatching { service.windowManager().removeView(it) } }
        replayView = null
        controlsDimmed = false
        draggingPoint = false
        toolbarHiddenByRun = false
        pointsHidden = false
        val wm = service.windowManager()
        listOfNotNull(
            topBar,
            toolbar,
            toolbarRestore,
            hintCard,
            footText,
            bubble,
            settingsCard,
            plansCard,
            crossLayer,
            captureLayer,
        ).forEach { runCatching { wm.removeView(it) } }
        topBar = null
        toolbar = null
        toolbarRestore = null
        hintCard = null
        footText = null
        bubble = null
        settingsCard = null
        plansCard = null
        crossLayer = null
        captureLayer = null
    }

    private fun startTicker() {
        tickJob?.cancel()
        tickJob =
            appScope.launchLogged {
                launchLogged { collectReplayVisual() }
                while (true) {
                    delay(500)
                    val service = svc ?: continue
                    val (sw, sh) = service.screenSize()
                    if (sw != lastScreenW || sh != lastScreenH) reapplyLayout(service)
                    if (toolbarHiddenByRun && !SjGestureRuntime.running) {
                        restoreToolbarAfterRun(service)
                    }
                    val dimNow =
                        !SjGestureRuntime.running &&
                            captureMode == CAPTURE_NONE &&
                            SystemClock.elapsedRealtime() - lastInteractionAt > IDLE_DIM_MS
                    if (dimNow != controlsDimmed) {
                        controlsDimmed = dimNow
                        applyControlsAlpha(service)
                    }
                    refresh()
                }
            }
    }

    private suspend fun collectReplayVisual() {
        SjGestureRuntime.replayVisual.collect { visual ->
            val service = svc ?: return@collect
            updateReplayVisual(service, visual)
        }
    }

    /** 回放轨迹小窗：只占轨迹外接矩形，FLAG_NOT_TOUCHABLE，结束后淡出移除。 */
    private fun updateReplayVisual(
        service: A11yService,
        visual: SjReplayVisual?,
    ) {
        val wm = service.windowManager()
        replayHideRunnable?.let { replayHandler.removeCallbacks(it) }
        replayHideRunnable = null
        if (visual == null || visual.points.isEmpty()) {
            val view = replayView ?: return
            replayView = null
            view.animate().alpha(0f).setDuration(220L).start()
            replayHideRunnable =
                Runnable {
                    runCatching { wm.removeView(view) }
                }.also { replayHandler.postDelayed(it, 240L) }
            return
        }
        val (sw, sh) = service.screenSize()
        val pad = service.dp(28)
        val px = visual.points.map { sjScalePoint(it, sw, sh) }
        val minX = px.minOf { it.first } - pad
        val minY = px.minOf { it.second } - pad
        val maxX = px.maxOf { it.first } + pad
        val maxY = px.maxOf { it.second } + pad
        val x = minX.coerceAtLeast(0)
        val y = minY.coerceAtLeast(0)
        val w = (maxX - x).coerceIn(service.dp(56), sw - x).coerceAtMost(sw)
        val h = (maxY - y).coerceIn(service.dp(56), sh - y).coerceAtMost(sh)
        val view = replayView ?: ReplayTraceView(service).also { replayView = it }
        view.animate().cancel()
        view.points = px.map { (it.first - x).toFloat() to (it.second - y).toFloat() }
        view.alpha = 1f
        val lp =
            overlayParams(
                w,
                h,
                x,
                y,
                touchable = false,
            ).apply { flags = flags or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS }
        if (view.isAttachedToWindow) {
            runCatching { wm.updateViewLayout(view, lp) }
        } else {
            runCatching { wm.addView(view, lp) }
        }
        view.invalidate()
    }

    private fun refresh() {
        val status = SjGestureRuntime.status.value
        val plan = SjGestureStore.activePlan()
        if (::stopBtn.isInitialized) {
            // 1.8.2h 对齐原点击助手顶部状态条帮助：蓝 ▶ 开始 / 绿 ▶ 恢复 / 红 ■ 停止 / 红 ‖ 暂停
            stopBtn.kind = if (status.running) ICON_STOP else ICON_PLAY
            stopBtn.setTint(if (status.running) RED else BLUE)
            pauseBtn.kind = if (status.paused) ICON_PLAY else ICON_PAUSE
            pauseBtn.setTint(if (status.paused) ACCENT else if (status.running) RED else SUB)
            loopBtn.text = loopLabel(plan?.maxRounds ?: 0, plan?.maxActions ?: 0)
            val total = plan?.stepCount ?: status.stepTotal
            val currentNo = status.stepNo.coerceIn(0, total.coerceAtLeast(0))
            countText.text = "⊙ ${currentNo.toString().padStart(2, '0')} / ${total.toString().padStart(2, '0')}"
            val totalSec = status.elapsedMs / 1000
            clockText.text =
                "%02d:%02d:%02d".format(totalSec / 3600, (totalSec / 60) % 60, totalSec % 60)
            val recActive = captureMode == CAPTURE_RECORD
            val pointActive = captureMode == CAPTURE_POINT_ONCE
            val swipeActive = captureMode == CAPTURE_SWIPE
            val activeBg = svc?.let { rounded(it.dp(6), ACCENT_BG) }
            recordBtn.setTint(if (recActive) ACCENT else TEXT)
            pointBtn.setTint(if (pointActive) ACCENT else TEXT)
            swipeBtn.setTint(if (swipeActive) ACCENT else TEXT)
            recordBtn.background = if (recActive) activeBg else null
            pointBtn.background = if (pointActive) activeBg else null
            swipeBtn.background = if (swipeActive) activeBg else null
        }
        if (::hintStop.isInitialized) {
            when (captureMode) {
                CAPTURE_POINT_ONCE -> {
                    hintStop.text = "✕ 取消布点"
                    hintStop.visibility = View.VISIBLE
                    hintCard?.visibility = View.VISIBLE
                }
                CAPTURE_RECORD -> {
                    hintStop.text = "■ 停止录制"
                    hintStop.visibility = View.VISIBLE
                    hintCard?.visibility = View.VISIBLE
                }
                CAPTURE_SWIPE -> {
                    hintStop.text = "■ 完成滑动"
                    hintStop.visibility = View.VISIBLE
                    hintCard?.visibility = View.VISIBLE
                }
                else -> {
                    hintStop.visibility = View.GONE
                    hintCard?.visibility = View.GONE
                }
            }
        }
        // 布点拖动中保留 trace 预览（否则 500ms 刷新会把它清掉）；录制态保留刚录完的轨迹。
        val shownPoints =
            when (captureMode) {
                CAPTURE_RECORD -> trace.toList()
                CAPTURE_POINT_ONCE -> plan?.tapPoints.orEmpty()
                CAPTURE_SWIPE -> emptyList()
                // 常态由独立可拖动点位小窗绘制，避免与十字层重影
                else -> emptyList()
            }
        crossLayer?.let { layer ->
            layer.points = shownPoints
            layer.invalidate()
        }
        captureLayer?.let { layer ->
            layer.points = shownPoints
            layer.swipeActions =
                if (captureMode == CAPTURE_SWIPE) {
                    plan?.actions.orEmpty().filter {
                        (it.type == "SWIPE" || it.type == "PATH") && it.points.size >= 2
                    }
                } else {
                    emptyList()
                }
            layer.invalidate()
        }
        svc?.let { syncPointViews(it) }
    }

    /** 全屏蓝色十字编号准星 / 轨迹捕获层。 */
    private class PointOverlayView(context: Context) : View(context) {
        var mode: Int = CAPTURE_NONE
        var points: List<SjGesturePoint> = emptyList()
        /** 滑动模式：已保存的 SWIPE 动作，用于画绿①→红① 箭头。 */
        var swipeActions: List<SjGestureAction> = emptyList()
        var onRecordFinish: (List<SjGesturePoint>, Long) -> Unit = { _, _ -> }
        var onSwipeFinish: (SjGestureAction) -> Unit = {}
        /** 单次布点（1.8.1f）：点「＋」立即出现的可拖动准星，松手即保存。 */
        var pendingPoint: SjGesturePoint? = null
        var onPlacePoint: (SjGesturePoint) -> Unit = {}
        var onCancelPoint: () -> Unit = {}
        var onActivity: () -> Unit = {}
        /** 1.8.2h：↝ 改为采多点轨迹，可拐弯；起点绿①、终点红①。 */
        private var swipeStart: SjGesturePoint? = null
        private val swipeTrace = mutableListOf<SjGesturePoint>()
        private var swipeStartAt = 0L
        /** 录制按住不动每 100ms 补一帧，长按回放时长不塌缩（1.8.1i）。 */
        private val traceFillHandler = Handler(Looper.getMainLooper())
        private var recording = false
        private var lastSampleX = 0f
        private var lastSampleY = 0f
        private val traceFillTask =
            object : Runnable {
                override fun run() {
                    if (!recording) return
                    val last = trace.lastOrNull()
                    if (last != null &&
                        kotlin.math.abs(last.x - lastSampleX) < 0.0001f &&
                        kotlin.math.abs(last.y - lastSampleY) < 0.0001f &&
                        trace.size < SJ_GESTURE_MAX_TRACE_POINTS
                    ) {
                        trace += SjGesturePoint(lastSampleX, lastSampleY)
                        points = trace.toList()
                        invalidate()
                    }
                    lastSampleX = trace.lastOrNull()?.x ?: lastSampleX
                    lastSampleY = trace.lastOrNull()?.y ?: lastSampleY
                    traceFillHandler.postDelayed(this, 100L)
                }
            }

        private val density = context.resources.displayMetrics.density
        private val crossPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = BLUE
                style = Paint.Style.STROKE
                strokeWidth = 1.5f * density
            }
        private val ringPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = BLUE
                style = Paint.Style.STROKE
                strokeWidth = 2f * density
            }
        private val haloPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = BLUE_BG
                style = Paint.Style.FILL
            }
        private val centerPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = CARD
                style = Paint.Style.FILL
            }
        private val numPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = TEXT
                textSize = 13f * density
                textAlign = Paint.Align.CENTER
                typeface = Typeface.DEFAULT_BOLD
            }
        private val linePaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = BLUE
                style = Paint.Style.STROKE
                strokeWidth = 3f * density
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
        private val ringRadius = context.dp(21).toFloat()
        private val centerRadius = context.dp(12).toFloat()
        private val arm = context.dp(28).toFloat()
        private val swipeRadius = context.dp(15).toFloat()
        private val swipeGreenPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = ACCENT
                style = Paint.Style.FILL
            }
        private val swipeRedPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = RED
                style = Paint.Style.FILL
            }
        private val swipeArrowPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = BLUE
                style = Paint.Style.STROKE
                strokeWidth = 2.6f * density
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
        private val swipeLabelPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 13f * density
                textAlign = Paint.Align.CENTER
                typeface = Typeface.DEFAULT_BOLD
            }
        private val bubblePaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xEE1B1F22.toInt() }
        private val bubbleTextPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 11f * density
                textAlign = Paint.Align.CENTER
            }
        private val arrowPath = Path()

        /** 一条轨迹：绿色 ① 起点 → 逐段折线（可拐弯）→ 蓝色箭头 → 红色 ① 终点。 */
        private fun drawSwipe(canvas: Canvas, points: List<SjGesturePoint>) {
            if (points.size < 2) return
            val sx = points.first().x * width
            val sy = points.first().y * height
            val ex = points.last().x * width
            val ey = points.last().y * height
            for (i in 0 until points.size - 1) {
                canvas.drawLine(
                    points[i].x * width,
                    points[i].y * height,
                    points[i + 1].x * width,
                    points[i + 1].y * height,
                    swipeArrowPaint,
                )
            }
            val prev = points[points.size - 2]
            val dx = ex - prev.x * width
            val dy = ey - prev.y * height
            val dist = kotlin.math.hypot(dx, dy)
            if (dist > 1f) {
                val ux = dx / dist
                val uy = dy / dist
                val ax = ex - ux * (swipeRadius + 3f * density)
                val ay = ey - uy * (swipeRadius + 3f * density)
                val head = 10f * density
                val wing = 5.5f * density
                arrowPath.reset()
                arrowPath.moveTo(ax - ux * head - uy * wing, ay - uy * head + ux * wing)
                arrowPath.lineTo(ax, ay)
                arrowPath.lineTo(ax - ux * head + uy * wing, ay - uy * head - ux * wing)
                canvas.drawPath(arrowPath, swipeArrowPaint)
            }
            canvas.drawCircle(sx, sy, swipeRadius, swipeGreenPaint)
            canvas.drawCircle(ex, ey, swipeRadius, swipeRedPaint)
            val baseline = -(swipeLabelPaint.descent() + swipeLabelPaint.ascent()) / 2
            canvas.drawText("①", sx, sy + baseline, swipeLabelPaint)
            canvas.drawText("①", ex, ey + baseline, swipeLabelPaint)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (mode == CAPTURE_SWIPE) {
                swipeActions.forEach { action -> drawSwipe(canvas, action.points) }
                if (swipeTrace.size >= 2) drawSwipe(canvas, swipeTrace)
                swipeStart?.let { start ->
                    // 已按下起点、尚未移动：先画绿色起点
                    canvas.drawCircle(
                        start.x * width,
                        start.y * height,
                        swipeRadius,
                        swipeGreenPaint,
                    )
                    canvas.drawText(
                        "①",
                        start.x * width,
                        start.y * height - (swipeLabelPaint.descent() + swipeLabelPaint.ascent()) / 2,
                        swipeLabelPaint,
                    )
                }
                return
            }
            if (mode == CAPTURE_RECORD) {
                if (points.size == 1) {
                    canvas.drawCircle(
                        points[0].x * width,
                        points[0].y * height,
                        6f * density,
                        linePaint,
                    )
                    return
                }
                if (points.size >= 2) {
                    // 逐段连线：drawLines 每 4 个 float 才连一段，直接传点序列会漏掉隔段轨迹。
                    for (i in 0 until points.size - 1) {
                        canvas.drawLine(
                            points[i].x * width,
                            points[i].y * height,
                            points[i + 1].x * width,
                            points[i + 1].y * height,
                            linePaint,
                        )
                    }
                    return
                }
            }
            points.forEachIndexed { index, p ->
                val x = p.x * width
                val y = p.y * height
                canvas.drawLine(x - arm, y, x + arm, y, crossPaint)
                canvas.drawLine(x, y - arm, x, y + arm, crossPaint)
                canvas.drawCircle(x, y, ringRadius, haloPaint)
                canvas.drawCircle(x, y, ringRadius, ringPaint)
                canvas.drawCircle(x, y, centerRadius, centerPaint)
                canvas.drawText(
                    "${index + 1}",
                    x,
                    y - (numPaint.descent() + numPaint.ascent()) / 2,
                    numPaint,
                )
            }
            pendingPoint?.let { p ->
                val x = p.x * width
                val y = p.y * height
                canvas.drawCircle(x, y, ringRadius * 1.15f, centerPaint)
                canvas.drawCircle(x, y, ringRadius * 1.15f, haloPaint)
                canvas.drawCircle(x, y, ringRadius * 1.15f, ringPaint)
                canvas.drawCircle(x, y, centerRadius, centerPaint)
                canvas.drawText(
                    "${points.size + 1}",
                    x,
                    y - (numPaint.descent() + numPaint.ascent()) / 2,
                    numPaint,
                )
                // 坐标气泡：贴底自动翻到准星上方，避免被屏幕边缘裁掉
                val label = "${(p.x * 100).toInt()}%, ${(p.y * 100).toInt()}%"
                val bw = bubbleTextPaint.measureText(label) + 16f * density
                val bh = 22f * density
                val bx = (x - bw / 2f).coerceIn(4f * density, (width - bw - 4f * density).coerceAtLeast(4f * density))
                val rawBy = if (y + 56f * density > height) y - bh - 34f * density else y + 28f * density
                val by = rawBy.coerceIn(4f * density, (height - bh - 4f * density).coerceAtLeast(4f * density))
                canvas.drawRoundRect(RectF(bx, by, bx + bw, by + bh), 8f * density, 8f * density, bubblePaint)
                canvas.drawText(
                    label,
                    bx + bw / 2f,
                    by + bh / 2f - (bubbleTextPaint.descent() + bubbleTextPaint.ascent()) / 2,
                    bubbleTextPaint,
                )
            }
        }

        override fun onDetachedFromWindow() {
            recording = false
            traceFillHandler.removeCallbacks(traceFillTask)
            super.onDetachedFromWindow()
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (mode == CAPTURE_NONE) return false
            onActivity()
            val x = event.x.coerceIn(0f, width.toFloat()) / width.coerceAtLeast(1)
            val y = event.y.coerceIn(0f, height.toFloat()) / height.coerceAtLeast(1)
            if (mode == CAPTURE_POINT_ONCE) {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                        pendingPoint = SjGesturePoint(x, y)
                        invalidate()
                    }
                    MotionEvent.ACTION_UP -> {
                        onPlacePoint(SjGesturePoint(x, y))
                    }
                    MotionEvent.ACTION_CANCEL -> onCancelPoint()
                }
                return true
            }
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (mode == CAPTURE_SWIPE) {
                        // 1.8.2h：按下记绿①起点，MOVE 采多点轨迹，抬起生成可拐弯的 PATH / 直线 SWIPE
                        val p = SjGesturePoint(x, y)
                        swipeStart = p
                        swipeStartAt = SystemClock.elapsedRealtime()
                        swipeTrace.clear()
                        swipeTrace += p
                        invalidate()
                        return true
                    }
                    traceStartAt = SystemClock.elapsedRealtime()
                    trace.clear()
                    trace += SjGesturePoint(x, y)
                    lastSampleX = x
                    lastSampleY = y
                    recording = true
                    traceFillHandler.removeCallbacks(traceFillTask)
                    traceFillHandler.postDelayed(traceFillTask, 100L)
                    points = trace.toList()
                    invalidate()
                }
                MotionEvent.ACTION_MOVE -> {
                    if (mode == CAPTURE_SWIPE) {
                        val last = swipeTrace.lastOrNull()
                        if (last == null || kotlin.math.hypot((x - last.x) * width, (y - last.y) * height) > 8f) {
                            swipeTrace += SjGesturePoint(x, y)
                            invalidate()
                        }
                        return true
                    }
                    val last = trace.lastOrNull()
                    if (last == null || kotlin.math.hypot((x - last.x) * width, (y - last.y) * height) > 8f) {
                        trace += SjGesturePoint(x, y)
                        points = trace.toList()
                        invalidate()
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (mode == CAPTURE_SWIPE) {
                        val start = swipeStart
                        swipeStart = null
                        val end = SjGesturePoint(x, y)
                        if (swipeTrace.lastOrNull() != end) {
                            val last = swipeTrace.lastOrNull()
                            if (last == null || kotlin.math.hypot((x - last.x) * width, (y - last.y) * height) > 1f) {
                                swipeTrace += end
                            }
                        }
                        val duration = (SystemClock.elapsedRealtime() - swipeStartAt).coerceIn(10L, 60_000L)
                        val action =
                            sjActionFromTrace(
                                swipeTrace.toList(),
                                duration,
                                SjGestureStore.activePlan()?.holdMs ?: 40L,
                            )
                        swipeTrace.clear()
                        if (action != null) onSwipeFinish(action)
                        invalidate()
                        return true
                    }
                    recording = false
                    traceFillHandler.removeCallbacks(traceFillTask)
                    val duration = (SystemClock.elapsedRealtime() - traceStartAt).coerceAtLeast(10L)
                    val recorded = trace.toList()
                    onRecordFinish(recorded, duration)
                    // 保留刚录完的轨迹，不闪回旧准星；下一次 ACTION_DOWN 或退出捕获态时清空。
                    points = recorded
                    invalidate()
                }
                MotionEvent.ACTION_CANCEL -> {
                    recording = false
                    traceFillHandler.removeCallbacks(traceFillTask)
                    swipeStart = null
                    swipeTrace.clear()
                }
            }
            return true
        }
    }
}

/** 回放轨迹可视化小窗：只占轨迹外接矩形、FLAG_NOT_TOUCHABLE，结束淡出。 */
private class ReplayTraceView(context: Context) : View(context) {
    var points: List<Pair<Float, Float>> = emptyList()
    private val density = context.resources.displayMetrics.density
    private val linePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = BLUE
            style = Paint.Style.STROKE
            strokeWidth = 3f * density
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
    private val dotPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ACCENT; style = Paint.Style.FILL }
    private val haloPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply { color = BLUE_BG; style = Paint.Style.FILL }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (points.isEmpty()) return
        if (points.size == 1) {
            val (x, y) = points.first()
            canvas.drawCircle(x, y, 14f * density, haloPaint)
            canvas.drawCircle(x, y, 6f * density, dotPaint)
            return
        }
        for (i in 0 until points.size - 1) {
            canvas.drawLine(
                points[i].first,
                points[i].second,
                points[i + 1].first,
                points[i + 1].second,
                linePaint,
            )
        }
        val (x, y) = points.last()
        canvas.drawCircle(x, y, 8f * density, dotPaint)
    }
}

/**
 * 常态下单个已布点位的独立可拖动小窗（1.8.1f，1.8.1i 增加长按 1/5 速精调 + 坐标气泡）。
 * 只覆盖准星周围 44dp，其他区域完全不拦截；快速拖动为 1:1，按住 400ms 再拖为 1/5 精调。
 */
private class DraggablePointView(
    context: Context,
    private val index: Int,
    private val cell: Int,
    private val onDragState: (Boolean) -> Unit,
    private val onMoved: (Int, SjGesturePoint) -> Unit,
    private val onDragging: (Int, Int, Boolean) -> Unit,
    private val onActivity: () -> Unit,
) : View(context) {
    private val density = context.resources.displayMetrics.density
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val handler = Handler(Looper.getMainLooper())
    private val crossPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = BLUE
            style = Paint.Style.STROKE
            strokeWidth = 1.5f * density
        }
    private val ringPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = BLUE
            style = Paint.Style.STROKE
            strokeWidth = 2f * density
        }
    private val haloPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = BLUE_BG
            style = Paint.Style.FILL
        }
    private val centerPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = CARD
            style = Paint.Style.FILL
        }
    private val numPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = TEXT
            textSize = 13f * density
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
        }
    private val ringRadius = context.dp(21).toFloat()
    private val centerRadius = context.dp(12).toFloat()
    private val arm = context.dp(28).toFloat()

    init {
        applyGestureExclusion()
    }

    private var pressed = false
    private var dragging = false
    private var fineMode = false
    private var downRawX = 0f
    private var downRawY = 0f
    private var lastRawX = 0f
    private var lastRawY = 0f
    private var fineBaseX = 0
    private var fineBaseY = 0
    private var fineRawX = 0f
    private var fineRawY = 0f
    private var startX = 0
    private var startY = 0
    private var curX = 0
    private var curY = 0

    private val fineTimer =
        Runnable {
            if (pressed && !dragging) {
                fineMode = true
                fineBaseX = curX
                fineBaseY = curY
                fineRawX = lastRawX
                fineRawY = lastRawY
                invalidate()
            }
        }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        canvas.drawLine(cx - arm, cy, cx + arm, cy, crossPaint)
        canvas.drawLine(cx, cy - arm, cx, cy + arm, crossPaint)
        canvas.drawCircle(cx, cy, ringRadius, haloPaint)
        canvas.drawCircle(cx, cy, ringRadius, ringPaint)
        canvas.drawCircle(cx, cy, centerRadius, centerPaint)
        canvas.drawText(
            "${index + 1}",
            cx,
            cy - (numPaint.descent() + numPaint.ascent()) / 2,
            numPaint,
        )
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        onActivity()
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pressed = true
                downRawX = ev.rawX
                downRawY = ev.rawY
                lastRawX = ev.rawX
                lastRawY = ev.rawY
                val lp = layoutParams as? WindowManager.LayoutParams ?: return true
                startX = lp.x
                startY = lp.y
                curX = lp.x
                curY = lp.y
                dragging = false
                fineMode = false
                handler.removeCallbacks(fineTimer)
                handler.postDelayed(fineTimer, FINE_TUNE_HOLD_MS)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                lastRawX = ev.rawX
                lastRawY = ev.rawY
                if (!dragging &&
                    (abs(ev.rawX - downRawX) > slop || abs(ev.rawY - downRawY) > slop)
                ) {
                    dragging = true
                    onDragState(true)
                }
                if (dragging) {
                    val lp = layoutParams as? WindowManager.LayoutParams ?: return true
                    val (sw, sh) = context.screenSize()
                    lp.x =
                        if (fineMode) {
                            fineBaseX + ((ev.rawX - fineRawX) / 5f).toInt()
                        } else {
                            startX + (ev.rawX - downRawX).toInt()
                        }
                    lp.y =
                        if (fineMode) {
                            fineBaseY + ((ev.rawY - fineRawY) / 5f).toInt()
                        } else {
                            startY + (ev.rawY - downRawY).toInt()
                        }
                    lp.x = lp.x.coerceIn(-cell / 2, sw - cell / 2)
                    lp.y = lp.y.coerceIn(-cell / 2, sh - cell / 2)
                    curX = lp.x
                    curY = lp.y
                    runCatching { context.windowManager().updateViewLayout(this, lp) }
                    onDragging(curX + cell / 2, curY + cell / 2, fineMode)
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val moved = dragging
                pressed = false
                dragging = false
                fineMode = false
                handler.removeCallbacks(fineTimer)
                if (moved) {
                    onDragState(false)
                    onDragging(-1, -1, false)
                    if (ev.actionMasked == MotionEvent.ACTION_UP) {
                        val (sw, sh) = context.screenSize()
                        val p =
                            SjGesturePoint(
                                ((curX + cell / 2f) / sw.coerceAtLeast(1)).coerceIn(0f, 1f),
                                ((curY + cell / 2f) / sh.coerceAtLeast(1)).coerceIn(0f, 1f),
                            )
                        onMoved(index, p)
                    }
                }
                return true
            }
        }
        return super.dispatchTouchEvent(ev)
    }
}

/** 系统手势排除区：只给小控件自身设置，避免系统侧滑返回抢走拖动与按钮点击。 */
private fun View.applyGestureExclusion() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
    fun apply() {
        if (width > 0 && height > 0) {
            runCatching { setSystemGestureExclusionRects(listOf(Rect(0, 0, width, height))) }
        }
    }
    addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> apply() }
    apply()
}

/** 贴边圆角：停靠屏幕边缘的一侧变直角，其余保持圆角（对齐 TouchTool 视觉细节）。 */
private fun edgeRounded(
    radius: Int,
    fill: Int,
    stroke: Int? = null,
    squareLeft: Boolean = false,
    squareTop: Boolean = false,
    squareRight: Boolean = false,
    squareBottom: Boolean = false,
): GradientDrawable {
    val r = radius.toFloat()
    val lt = if (squareLeft || squareTop) 0f else r
    val rt = if (squareRight || squareTop) 0f else r
    val rb = if (squareRight || squareBottom) 0f else r
    val lb = if (squareLeft || squareBottom) 0f else r
    return GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadii = floatArrayOf(lt, lt, rt, rt, rb, rb, lb, lb)
        setColor(fill)
        if (stroke != null) setStroke(1, stroke)
    }
}

private fun Context.windowManager(): WindowManager =
    getSystemService(Context.WINDOW_SERVICE) as WindowManager

private fun Context.dp(value: Int): Int =
    (value * resources.displayMetrics.density + 0.5f).toInt()

/** 系统状态栏高度：悬浮窗用了 FLAG_LAYOUT_IN_SCREEN，不避让的话顶部会被状态栏盖住、拖不动。 */
private fun statusBarInset(context: Context): Int {
    val res = context.resources
    val id = res.getIdentifier("status_bar_height", "dimen", "android")
    return if (id > 0) res.getDimensionPixelSize(id) else context.dp(28)
}
