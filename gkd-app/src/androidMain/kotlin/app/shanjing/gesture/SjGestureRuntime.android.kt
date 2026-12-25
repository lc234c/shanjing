/*
 * 闪净 —— 1.8.0s 手势连点运行时（Android 实现）
 *
 * 纯坐标回放调度，与词捕 / 明鉴 / GKD 三路完全隔离：
 *   · 运行时 running=true，A11yService 跳过另外三路，避免同一屏被两路各点一次；
 *   · 手势走 dispatchGesture + GestureResultCallback + 900ms 超时兜底，
 *     等系统确认手势完成再推进下一步（对齐 1.8.0r 的手势回调口径）；
 *   · 复用上游 isInteractive，息屏立即停机并清游标，解锁后不自动续跑；
 *   · 坐标按屏幕宽高百分比存储，执行时按当前整屏尺寸缩放。
 */
package app.shanjing.gesture

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityService.GestureResultCallback
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Path
import android.util.DisplayMetrics
import android.view.WindowManager
import app.shanjing.runtime.appScope
import app.shanjing.runtime.launchLogged
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import li.gkd.app.matching.input.isInteractive
import li.gkd.app.service.A11yService

/** 悬浮面板顶部状态条的实时数据。 */
data class SjGestureRunStatus(
    val running: Boolean = false,
    val paused: Boolean = false,
    val planName: String = "",
    val stepNo: Int = 0,
    val stepTotal: Int = 0,
    val round: Int = 0,
    val completedActions: Int = 0,
    val targetActions: Int = 0,
    val elapsedMs: Long = 0L,
)

/** 回放轨迹可视化小窗的单帧数据（百分比坐标 + 屏幕尺寸，供悬浮面板渲染）。 */
data class SjReplayVisual(
    val points: List<SjGesturePoint> = emptyList(),
    val durationMs: Long = 0L,
    val screenW: Int = 0,
    val screenH: Int = 0,
    val token: Long = 0L,
)

object SjGestureRuntime {
    private const val GESTURE_TIMEOUT_MS = 900L

    @Volatile var running: Boolean = false
        private set

    @Volatile var paused: Boolean = false
        private set

    /** 最近一次有实际进度（启动 / 步进 / 等待分片）的时间，用于看门狗自愈。 */
    @Volatile private var lastProgressAt = 0L

    private var job: Job? = null
    private var startedAt = 0L
    private var completedActions = 0
    private var completedRounds = 0
    private var currentStep = 0

    private val mutableStatus = MutableStateFlow(SjGestureRunStatus())
    val status: StateFlow<SjGestureRunStatus> get() = mutableStatus

    /** 当前正在回放的轨迹；回放结束后置空，悬浮面板据此绘制不拦截点击的轨迹小窗。 */
    private val mutableVisual = MutableStateFlow<SjReplayVisual?>(null)
    val replayVisual: StateFlow<SjReplayVisual?> get() = mutableVisual
    private var visualToken = 0L
    private var pauseStartedAt = 0L

    /** 启动回放；返回错误文案，null 表示成功。 */
    fun start(service: A11yService): String? {
        val data = SjGestureStore.snapshot()
        if (!data.enabled) return "手势连点总开关未打开"
        val plan = SjGestureStore.activePlan(data) ?: return "还没有可用的手势计划"
        val errors = sjValidatePlan(plan)
        if (errors.isNotEmpty()) return errors.first()
        if (running) return "已在运行"
        if (!isInteractive) return "屏幕已关闭，解锁后再启动"

        stopInternal()
        running = true
        paused = false
        pauseStartedAt = 0L
        startedAt = System.currentTimeMillis()
        lastProgressAt = startedAt
        completedActions = 0
        completedRounds = 0
        currentStep = 0
        emitStatus(plan)

        job =
            appScope.launchLogged {
                if (plan.startDelayMs > 0) waitInterruptible(plan.startDelayMs)
                var rounds = 0
                while (isActive && running && isInteractive) {
                    if (paused) {
                        waitInterruptible(80)
                        continue
                    }
                    val current = SjGestureStore.activePlan() ?: break
                    val steps = current.stepCount
                    if (steps == 0) break
                    while (isActive && running && isInteractive && !paused && currentStep < steps) {
                        if (current.maxActions > 0 && completedActions >= current.maxActions) break
                        val okCount = executeStep(service, current, currentStep)
                        lastProgressAt = System.currentTimeMillis()
                        currentStep++
                        completedActions += okCount
                        emitStatus(current)
                        val stepPause =
                            if (current.mode == SJ_GESTURE_MODE_ACTIONS) {
                                current.actions.getOrNull(currentStep - 1)?.pauseAfterMs ?: 0L
                            } else {
                                // 点位级「执行下一动作延迟」，0 时沿用计划动作间隔
                                current.tapPoints.getOrNull(currentStep - 1)?.delayMs ?: 0L
                            }
                        val wait = maxOf(stepPause, current.loopIntervalMs)
                        if (wait > 0 && currentStep < steps) waitInterruptible(wait)
                    }
                    val reachedActions =
                        current.maxActions > 0 && completedActions >= current.maxActions
                    // 只有完整跑完一轮才计入完成轮数；达到次数上限 / 息屏 / 停止不算整轮。
                    val fullRound =
                        !reachedActions &&
                            running &&
                            isInteractive &&
                            currentStep >= steps
                    if (fullRound) {
                        rounds++
                        completedRounds = rounds
                        emitStatus(SjGestureStore.activePlan())
                    }
                    val reachedRounds = current.maxRounds > 0 && rounds >= current.maxRounds
                    if (reachedRounds || reachedActions || !running || !isInteractive) break
                    currentStep = 0
                    if (current.roundDelayMs > 0) waitInterruptible(current.roundDelayMs)
                }
            }.also { it.invokeOnCompletion { stopInternal() } }
        return null
    }

    /** 暂停 / 继续；暂停时长不计入已运行时长，也不消耗步骤间隔等待（1.8.1i）。 */
    fun togglePause() {
        if (!running) return
        val now = System.currentTimeMillis()
        paused = !paused
        if (paused) {
            pauseStartedAt = now
        } else {
            if (pauseStartedAt > 0L) startedAt += now - pauseStartedAt
            pauseStartedAt = 0L
            lastProgressAt = now
        }
        emitStatus()
    }

    /** 停止回放（悬浮面板保留）。 */
    fun stop() {
        stopInternal()
    }

    /** 息屏停机：立即停循环并清游标，解锁后不自动续跑。 */
    fun onScreenOff() = stop()

    /** 供状态条每秒刷新已运行时长。 */
    fun refreshElapsed() = emitStatus()

    /**
     * 是否正在回放、需要暂停另外三路（1.8.1d 修复）。
     *
     * 运行口径对齐点击助手：工具栏 ▶ 启动才算运行，顶部状态栏 ‖ 暂停 / ■ 停止即放行三路；
     * 再叠加「协程确实活跃 + 30 秒内有进度」看门狗，任一不满足就自愈停机，
     * 绝不让残留状态永久吞掉词捕 / 明鉴 / GKD 三路事件。
     */
    fun isBlockingOtherChannels(): Boolean {
        val active = job
        if (!running || paused || active == null || !active.isActive) {
            if (running && active == null) stopInternal()
            return false
        }
        if (System.currentTimeMillis() - lastProgressAt > 30_000L) {
            stopInternal()
            return false
        }
        return true
    }

    /** 分片等待：每 100ms 检查一次息屏与停机；暂停期间冻结剩余等待，不吞掉间隔（1.8.1i）。 */
    private suspend fun waitInterruptible(ms: Long) {
        var remaining = ms
        while (running && remaining > 0) {
            if (!isInteractive) {
                stopInternal()
                return
            }
            val slice = minOf(remaining, 100L)
            delay(slice)
            val now = System.currentTimeMillis()
            lastProgressAt = now
            if (paused) {
                // 暂停补偿：暂停期间不推进 remaining，恢复后接着等剩下的时长
                if (pauseStartedAt > 0L) startedAt += slice
                pauseStartedAt = now
                continue
            }
            remaining -= slice
        }
    }

    private fun stopInternal() {
        val wasActive = running || paused || job != null
        running = false
        paused = false
        pauseStartedAt = 0L
        job?.cancel()
        job = null
        currentStep = 0
        mutableVisual.value = null
        if (wasActive) emitStatus()
    }

    /** 发出当前回放轨迹给悬浮可视化小窗；points 为空表示结束。 */
    private fun emitVisual(points: List<SjGesturePoint>, durationMs: Long, sw: Int, sh: Int) {
        visualToken++
        mutableVisual.value =
            if (points.isEmpty()) null
            else SjReplayVisual(points, durationMs, sw, sh, visualToken)
    }

    private fun emitStatus(plan: SjGesturePlan? = SjGestureStore.activePlan()) {
        mutableStatus.value =
            SjGestureRunStatus(
                running = running,
                paused = paused,
                planName = plan?.name.orEmpty(),
                stepNo = currentStep,
                stepTotal = plan?.stepCount ?: 0,
                round = completedRounds + 1,
                completedActions = completedActions,
                targetActions = plan?.maxActions ?: 0,
                elapsedMs = if (startedAt > 0L && running) System.currentTimeMillis() - startedAt else 0L,
            )
    }

    /** 返回本次步骤实际成功派发的动作数（点位 repeat > 1 时可能大于 1）。 */
    private suspend fun executeStep(
        service: A11yService,
        plan: SjGesturePlan,
        index: Int,
    ): Int {
        val (sw, sh) = service.screenSize()
        if (plan.mode == SJ_GESTURE_MODE_POINTS) {
            val p = plan.tapPoints.getOrNull(index) ?: return 0
            val (x, y) = sjScalePoint(p, sw, sh)
            val hold = if (p.holdMs > 0L) p.holdMs else plan.holdMs
            val gap = maxOf(p.delayMs, plan.loopIntervalMs)
            val times = p.repeat.coerceAtLeast(1)
            var okCount = 0
            for (i in 0 until times) {
                if (!running || paused || !isInteractive) break
                if (plan.maxActions > 0 && completedActions + okCount >= plan.maxActions) break
                emitVisual(listOf(p), hold, sw, sh)
                if (dispatchTap(service, x, y, hold)) okCount++
                emitVisual(emptyList(), 0L, sw, sh)
                if (i < times - 1 && gap > 0L) waitInterruptible(gap)
            }
            return okCount
        }
        val action = plan.actions.getOrNull(index) ?: return 0
        return when (action.type) {
            "BACK" -> if (runCatching { service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK) }.getOrDefault(false)) 1 else 0
            "HOME" -> if (runCatching { service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME) }.getOrDefault(false)) 1 else 0
            "RECENTS" -> if (runCatching { service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS) }.getOrDefault(false)) 1 else 0
            else -> {
                emitVisual(action.points, action.durationMs, sw, sh)
                val ok = dispatchAction(service, action, sw, sh, plan.holdMs)
                emitVisual(emptyList(), 0L, sw, sh)
                if (ok) 1 else 0
            }
        }
    }

    private suspend fun dispatchTap(
        service: A11yService,
        x: Int,
        y: Int,
        durationMs: Long,
    ): Boolean {
        // 起终点相同保护：Path 没有位移时系统可能不认为是一次有效手势，补 1px（1.8.1i）。
        val path = Path().apply {
            moveTo(x.toFloat(), y.toFloat())
            lineTo((x + 1).toFloat(), y.toFloat())
        }
        val stroke = GestureDescription.StrokeDescription(path, 0, sjClampDuration(durationMs))
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return dispatchAndWait(service, gesture)
    }

    private suspend fun dispatchAction(
        service: A11yService,
        action: SjGestureAction,
        screenWidth: Int,
        screenHeight: Int,
        holdMs: Long,
    ): Boolean {
        val points = action.points
        if (points.isEmpty()) return true
        val builder = GestureDescription.Builder()
        // 多点 TAP：每个点一条 stroke；SWIPE / PATH：一条多点轨迹 stroke。
        val strokes: List<List<SjGesturePoint>> =
            if (action.type == "TAP" && points.size > 1) points.map { listOf(it) } else listOf(points)
        val duration = sjClampDuration(if (action.type == "TAP") holdMs else action.durationMs)
        strokes.take(SJ_GESTURE_MAX_STROKES).forEach { group ->
            val scaled = group.map { sjScalePoint(it, screenWidth, screenHeight) }
            builder.addStroke(buildStroke(scaled, duration))
        }
        return dispatchAndWait(service, builder.build())
    }

    /**
     * 构造单条手势 stroke（1.8.1i）：
     *  · 起终点相同补 1px，避免纯点击 / 短按不生效；
     *  · 多点长轨迹用 continueStroke + willContinue 分段续接，保证轨迹连续、不重新 DOWN。
     */
    private fun buildStroke(
        pts: List<Pair<Int, Int>>,
        durationMs: Long,
    ): GestureDescription.StrokeDescription {
        val safe = pts.toMutableList()
        if (safe.size == 1) {
            val (x, y) = safe.first()
            safe += (x + 1) to y
        } else if (safe.all { it == safe.first() }) {
            val (x, y) = safe.first()
            safe[safe.lastIndex] = (x + 1) to y
        }
        val canContinue =
            android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O
        if (!canContinue || safe.size < 4 || durationMs < 120L) {
            val path = Path()
            safe.forEachIndexed { i, (x, y) ->
                if (i == 0) path.moveTo(x.toFloat(), y.toFloat())
                else path.lineTo(x.toFloat(), y.toFloat())
            }
            return GestureDescription.StrokeDescription(path, 0, durationMs)
        }
        val segments = minOf(8, maxOf(2, safe.size / 3))
        val per = maxOf(20L, durationMs / segments)
        var stroke: GestureDescription.StrokeDescription? = null
        var startIdx = 0
        for (s in 0 until segments) {
            val endIdx =
                if (s == segments - 1) {
                    safe.lastIndex
                } else {
                    (startIdx + (safe.size - 1 - startIdx) / (segments - s))
                        .coerceIn(startIdx + 1, safe.size - 1)
                }
            val path = Path()
            for (i in startIdx..endIdx) {
                val (x, y) = safe[i]
                if (i == startIdx) path.moveTo(x.toFloat(), y.toFloat())
                else path.lineTo(x.toFloat(), y.toFloat())
            }
            val willContinue = s < segments - 1
            val startTime = s * per
            val segDuration =
                if (s == segments - 1) maxOf(20L, durationMs - startTime) else per
            val prev = stroke
            stroke =
                if (prev == null) {
                    GestureDescription.StrokeDescription(path, startTime, segDuration, willContinue)
                } else {
                    prev.continueStroke(path, startTime, segDuration, willContinue)
                }
            startIdx = endIdx
        }
        return stroke!!
    }

    /** 提交手势并等回调确认；900ms 超时兜底，避免系统吞回调导致调度挂死。 */
    private suspend fun dispatchAndWait(
        service: A11yService,
        gesture: GestureDescription,
    ): Boolean {
        var done = false
        var ok = false
        val submitted =
            runCatching {
                service.dispatchGesture(
                    gesture,
                    object : GestureResultCallback() {
                        override fun onCompleted(gestureDescription: GestureDescription) {
                            ok = true
                            done = true
                        }

                        override fun onCancelled(gestureDescription: GestureDescription) {
                            done = true
                        }
                    },
                    null,
                )
            }.getOrDefault(false)
        if (!submitted) return false
        val deadline = System.currentTimeMillis() + GESTURE_TIMEOUT_MS
        while (!done && System.currentTimeMillis() < deadline && running) {
            if (!isInteractive) {
                stopInternal()
                return false
            }
            delay(20)
        }
        return ok
    }
}

/** 整屏像素（含状态栏、导航栏），与无障碍节点 boundsInScreen 同坐标系。 */
internal fun Context.screenSize(): Pair<Int, Int> {
    val wm = getSystemService(Context.WINDOW_SERVICE) as? WindowManager
    if (wm != null && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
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
