/*
 * 闪净 —— 1.8.0s 自有功能「手势连点」
 *
 * 纯坐标回放的独立模块，与词捕 / 明鉴 / GKD 三路识别完全隔离：
 *   · 独立文件 shanjing-gestures.json，不进三路配置、不进三路统计、旧配置零迁移；
 *   · 默认关闭；运行时暂停另外三路，避免互相抢点击；
 *   · 坐标以屏幕宽高百分比浮点存储，分辨率变化按比例缩放；
 *   · 不做随机漂移、不做任何签名绕过或隐藏 API 调用。
 *
 * 两种执行口径（每计划二选一）：
 *   · POINTS（布点连点）：工具栏 ＋ 在屏幕上落带编号的准星，－ 移除最后一个；
 *     运行时按编号 1→2→3 依次点击，这是点击助手最常用的交互。
 *   · ACTIONS（录制回放）：录制轻触/滑动/曲线轨迹，按顺序回放。
 */
package app.shanjing.gesture

import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import li.gkd.app.logging.LogUtils
import li.gkd.app.settings.FileSettingsStorage
import li.gkd.app.storage.appStorage

const val SJ_GESTURE_MODE_POINTS = "POINTS"
const val SJ_GESTURE_MODE_ACTIONS = "ACTIONS"

/** 单次手势最多允许的 stroke 条数，与上游实现一致，超过容易被系统拒绝。 */
const val SJ_GESTURE_MAX_STROKES = 20

/** 单次手势时长钳制范围（毫秒）。 */
const val SJ_GESTURE_MIN_DURATION_MS = 10L
const val SJ_GESTURE_MAX_DURATION_MS = 60_000L

/** 屏幕百分比坐标：0..1 对应整屏宽/高的比例，避免换分辨率后落点错位。 */
@Serializable
data class SjGesturePoint(
    val x: Float = 0f,
    val y: Float = 0f,
    /** 1.8.2h 点位级「轻点设定」：执行这个点位后到下一步的延迟（毫秒），0 = 沿用计划动作间隔。 */
    val delayMs: Long = 0L,
    /** 这个点位连续执行次数，1 = 点一次；与截图「重复次数」对齐。 */
    val repeat: Int = 1,
    /** 这个点位触摸和按住时长（毫秒），0 = 沿用计划 holdMs。 */
    val holdMs: Long = 0L,
) {
    val hasPointSetting: Boolean
        get() = delayMs > 0L || repeat > 1 || holdMs > 0L
}

/** 一条录制/手写的动作。 */
@Serializable
data class SjGestureAction(
    val type: String = "TAP",
    val points: List<SjGesturePoint> = emptyList(),
    val durationMs: Long = 40L,
    val pauseAfterMs: Long = 0L,
)

/** 一个手势连点计划。 */
@Serializable
data class SjGesturePlan(
    val id: String = "",
    val name: String = "手势计划",
    val mode: String = SJ_GESTURE_MODE_POINTS,
    /** POINTS 模式下的编号准星列表，工具栏 ＋/－ 直接增删。 */
    val tapPoints: List<SjGesturePoint> = emptyList(),
    /** ACTIONS 模式下的动作序列（TAP / SWIPE / PATH / BACK / HOME / RECENTS）。 */
    val actions: List<SjGestureAction> = emptyList(),
    /** 动作间隔（毫秒）。 */
    val loopIntervalMs: Long = 10L,
    /** 最多循环轮数，0 表示不限轮。 */
    val maxRounds: Int = 0,
    /** 动作执行次数上限，0 表示不限次数。 */
    val maxActions: Int = 0,
    /** 延迟启动（毫秒）。 */
    val startDelayMs: Long = 0L,
    /** 触摸和按住延迟（毫秒），TAP 的默认时长。 */
    val holdMs: Long = 50L,
    /** 回圈延迟（毫秒），一轮结束后到下一轮开始前的等待。 */
    val roundDelayMs: Long = 0L,
    val enabled: Boolean = true,
) {
    /** 当前模式下真正参与回放的步骤数。 */
    val stepCount: Int
        get() = if (mode == SJ_GESTURE_MODE_ACTIONS) actions.size else tapPoints.size
}

/** 独立快照。 */
@Serializable
data class SjGestureData(
    /** 总开关，默认关。 */
    val enabled: Boolean = false,
    val plans: List<SjGesturePlan> = emptyList(),
    /** 当前悬浮面板选中的计划 id。 */
    val activePlanId: String = "",
)

/** 纯函数：百分比坐标 → 整屏像素坐标，并钳制在屏幕内。 */
fun sjScalePoint(point: SjGesturePoint, screenWidth: Int, screenHeight: Int): Pair<Int, Int> {
    val w = screenWidth.coerceAtLeast(1)
    val h = screenHeight.coerceAtLeast(1)
    val x = (point.x.coerceIn(0f, 1f) * w).toInt().coerceIn(0, w - 1)
    val y = (point.y.coerceIn(0f, 1f) * h).toInt().coerceIn(0, h - 1)
    return x to y
}

/** 纯函数：整屏像素坐标 → 百分比坐标。 */
fun sjNormalizePoint(x: Int, y: Int, screenWidth: Int, screenHeight: Int): SjGesturePoint =
    SjGesturePoint(
        x = (x.toFloat() / screenWidth.coerceAtLeast(1)).coerceIn(0f, 1f),
        y = (y.toFloat() / screenHeight.coerceAtLeast(1)).coerceIn(0f, 1f),
    )

/** 纯函数：时长钳制。 */
fun sjClampDuration(ms: Long): Long =
    ms.coerceIn(SJ_GESTURE_MIN_DURATION_MS, SJ_GESTURE_MAX_DURATION_MS)

/** 纯函数：把一条动作规范化为系统可接受的形态。 */
fun sjNormalizeAction(action: SjGestureAction): SjGestureAction {
    val type = action.type.uppercase().ifBlank { "TAP" }
    val duration = sjClampDuration(action.durationMs)
    val points =
        action.points.map { SjGesturePoint(it.x.coerceIn(0f, 1f), it.y.coerceIn(0f, 1f)) }
    return action.copy(
        type = type,
        points = points,
        durationMs = duration,
        pauseAfterMs = action.pauseAfterMs.coerceAtLeast(0L),
    )
}

/** 纯函数：点位级设定规范化，旧配置缺省值等价「沿用计划参数」。 */
fun sjNormalizePointOption(point: SjGesturePoint): SjGesturePoint =
    SjGesturePoint(
        x = point.x.coerceIn(0f, 1f),
        y = point.y.coerceIn(0f, 1f),
        delayMs = point.delayMs.coerceIn(0L, 600_000L),
        repeat = point.repeat.coerceIn(1, 100),
        holdMs = point.holdMs.coerceIn(0L, 60_000L),
    )

/** 纯函数：把计划参数规范化。 */
fun sjNormalizePlan(plan: SjGesturePlan): SjGesturePlan {
    val mode = if (plan.mode == SJ_GESTURE_MODE_ACTIONS) SJ_GESTURE_MODE_ACTIONS else SJ_GESTURE_MODE_POINTS
    return plan.copy(
        name = plan.name.ifBlank { "手势计划" },
        mode = mode,
        tapPoints = plan.tapPoints.map(::sjNormalizePointOption),
        actions = plan.actions.map(::sjNormalizeAction),
        loopIntervalMs = plan.loopIntervalMs.coerceIn(0L, 600_000L),
        maxRounds = plan.maxRounds.coerceIn(0, 10_000),
        maxActions = plan.maxActions.coerceIn(0, 100_000),
        startDelayMs = plan.startDelayMs.coerceIn(0L, 600_000L),
        holdMs = sjClampDuration(plan.holdMs),
        roundDelayMs = plan.roundDelayMs.coerceIn(0L, 600_000L),
    )
}

/** 单条轨迹最多记录的采样点数（不是 stroke 数；stroke 上限由运行时按 20 条钳制）。 */
const val SJ_GESTURE_MAX_TRACE_POINTS = 200

/** 纯函数：把一次录制轨迹转换为动作。 */
fun sjActionFromTrace(
    points: List<SjGesturePoint>,
    durationMs: Long,
    holdMs: Long,
    maxPoints: Int = SJ_GESTURE_MAX_TRACE_POINTS,
): SjGestureAction? {
    if (points.isEmpty()) return null
    val clamped = points.take(maxPoints.coerceAtLeast(1))
    if (clamped.size == 1) {
        return SjGestureAction(type = "TAP", points = clamped, durationMs = sjClampDuration(holdMs))
    }
    val dx = clamped.last().x - clamped.first().x
    val dy = clamped.last().y - clamped.first().y
    // 近似直线用 SWIPE，明显弯曲用 PATH；两者回放形态相同，仅用于列表展示区分。
    var maxDeviation = 0f
    val span = kotlin.math.sqrt(dx * dx + dy * dy)
    if (span > 0.001f) {
        clamped.forEach { p ->
            val cross = kotlin.math.abs((p.x - clamped.first().x) * dy - (p.y - clamped.first().y) * dx)
            maxDeviation = maxOf(maxDeviation, cross / span)
        }
    }
    val type = if (maxDeviation > 0.02f || clamped.size > 2) "PATH" else "SWIPE"
    return SjGestureAction(type = type, points = clamped, durationMs = sjClampDuration(durationMs))
}

/** 纯函数：计划合法性检查，返回错误文案列表（空表示可运行）。 */
fun sjValidatePlan(plan: SjGesturePlan): List<String> {
    val errors = mutableListOf<String>()
    if (plan.name.isBlank()) errors += "计划名不能为空"
    if (plan.stepCount == 0) {
        errors += if (plan.mode == SJ_GESTURE_MODE_ACTIONS) "还没有录制动作" else "还没有布点"
    }
    if (plan.actions.any { it.points.size > SJ_GESTURE_MAX_TRACE_POINTS }) {
        errors += "单次手势最多 $SJ_GESTURE_MAX_TRACE_POINTS 个轨迹点"
    }
    return errors
}

object SjGestureStore {
    private const val FILENAME = "shanjing-gestures.json"
    private val json = Json { ignoreUnknownKeys = true }
    private val storage by lazy { FileSettingsStorage(appStorage().store) }
    private val loaded = AtomicBoolean(false)

    private val mutableState = MutableStateFlow(SjGestureData())
    val state: StateFlow<SjGestureData>
        get() {
            ensureLoaded()
            return mutableState
        }

    /** 同步读一次；文件很小，损坏时另存 .corrupt-* 后以空表启动。 */
    fun ensureLoaded() {
        if (!loaded.compareAndSet(false, true)) return
        val text = runCatching { storage.read(FILENAME) }.getOrNull() ?: return
        val decoded =
            try {
                json.decodeFromString<SjGestureData>(text)
            } catch (error: Throwable) {
                val recovery = "$FILENAME.corrupt-${UUID.randomUUID()}"
                runCatching { storage.writeAtomically(recovery, text) }
                LogUtils.w("SjGestureStore decode failed; saved as $recovery", error)
                SjGestureData()
            }
        val normalized =
            decoded.copy(
                plans = decoded.plans.map(::sjNormalizePlan),
                activePlanId =
                    decoded.activePlanId.ifBlank { decoded.plans.firstOrNull()?.id.orEmpty() },
            )
        mutableState.value = normalized
    }

    fun snapshot(): SjGestureData {
        ensureLoaded()
        return mutableState.value
    }

    fun activePlan(data: SjGestureData = snapshot()): SjGesturePlan? =
        data.plans.firstOrNull { it.id == data.activePlanId && it.enabled }
            ?: data.plans.firstOrNull { it.enabled }

    fun newPlanId(): String = "gp-" + UUID.randomUUID().toString().take(8)

    private fun persist(data: SjGestureData) {
        mutableState.value = data
        val text = json.encodeToString(SjGestureData.serializer(), data)
        runCatching { storage.writeAtomically(FILENAME, text) }
            .onFailure { LogUtils.w("SjGestureStore write failed", it) }
    }

    private fun updatePlan(planId: String, transform: (SjGesturePlan) -> SjGesturePlan) {
        val current = snapshot()
        val next =
            current.copy(
                plans =
                    current.plans.map { if (it.id == planId) sjNormalizePlan(transform(it)) else it },
            )
        persist(next)
    }

    fun setEnabled(value: Boolean) = persist(snapshot().copy(enabled = value))

    fun setActivePlanId(planId: String) = persist(snapshot().copy(activePlanId = planId))

    fun upsertPlan(plan: SjGesturePlan): SjGesturePlan {
        val normalized = sjNormalizePlan(plan.copy(id = plan.id.ifBlank { newPlanId() }))
        val current = snapshot()
        val idx = current.plans.indexOfFirst { it.id == normalized.id }
        val plans =
            if (idx >= 0) current.plans.toMutableList().also { it[idx] = normalized }
            else current.plans + normalized
        persist(
            current.copy(
                plans = plans,
                activePlanId = current.activePlanId.ifBlank { normalized.id },
            ),
        )
        return normalized
    }

    fun removePlan(planId: String) {
        val current = snapshot()
        val plans = current.plans.filterNot { it.id == planId }
        persist(
            current.copy(
                plans = plans,
                activePlanId = if (current.activePlanId == planId) plans.firstOrNull()?.id.orEmpty() else current.activePlanId,
            ),
        )
    }

    /** 计划 ↑↓ 调序。delta = -1 上移，+1 下移。 */
    fun movePlan(planId: String, delta: Int) {
        val current = snapshot()
        val idx = current.plans.indexOfFirst { it.id == planId }
        val target = idx + delta
        if (idx < 0 || target !in current.plans.indices) return
        val plans = current.plans.toMutableList()
        val item = plans.removeAt(idx)
        plans.add(target, item)
        persist(current.copy(plans = plans))
    }

    /** 工具栏 ＋：追加一个编号准星，返回新编号（从 1 开始）。 */
    fun addPoint(planId: String, point: SjGesturePoint): Int {
        var index = 0
        updatePlan(planId) { plan ->
            val next = plan.copy(mode = SJ_GESTURE_MODE_POINTS, tapPoints = plan.tapPoints + point)
            index = next.tapPoints.size
            next
        }
        return index
    }

    /** 工具栏 －：移除最后一个编号准星，返回剩余数量。 */
    fun removeLastPoint(planId: String): Int {
        var remaining = 0
        updatePlan(planId) { plan ->
            val next = plan.copy(tapPoints = plan.tapPoints.dropLast(1))
            remaining = next.tapPoints.size
            next
        }
        return remaining
    }

    fun addAction(planId: String, action: SjGestureAction) =
        updatePlan(planId) { plan ->
            plan.copy(mode = SJ_GESTURE_MODE_ACTIONS, actions = plan.actions + sjNormalizeAction(action))
        }

    fun removeLastAction(planId: String) =
        updatePlan(planId) { plan -> plan.copy(actions = plan.actions.dropLast(1)) }

    fun clearPoints(planId: String) = updatePlan(planId) { it.copy(tapPoints = emptyList()) }

    fun clearActions(planId: String) = updatePlan(planId) { it.copy(actions = emptyList()) }

    fun setPlanMode(planId: String, mode: String) =
        updatePlan(planId) { it.copy(mode = mode) }

    fun updatePlanFields(planId: String, transform: (SjGesturePlan) -> SjGesturePlan) =
        updatePlan(planId, transform)
}
