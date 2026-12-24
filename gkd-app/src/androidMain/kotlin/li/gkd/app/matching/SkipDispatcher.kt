/*
 * 闪净 —— 基于 gkd-kit/gkd 修改 (GPL-3.0-only)
 *
 * SkipDispatcher：整个应用里唯一真正执行点击的地方。
 *
 * 它只管一件事：**跨通道去重**。通道共四个：
 *   "keyword"   认词
 *   "rule"      订阅规则（所有规则算同一个通道）
 *   "finger"    明鉴指法与任务组（自有运行时）
 *   "manual"    手动测试
 *
 * 为什么规则不按 ruleId 区分：一条"多步"规则在 GKD 里就是同一个组里的多条规则
 * （gkd-xa 的豆瓣开屏：点坐标① → 123ms 后点坐标②）。按 ruleId 分源等于把多步动作
 * 拆成两条通道，第二枪被当成"别人在点"而串行化 —— 那是 3.9.2 的真实回归。
 *
 * 门禁规则：
 *   ① 别的通道正在点这个应用的这个界面 → 让路（只挡点击真正在飞的那几毫秒）。
 *   ② 别的通道刚刚（700ms 内）在同一个落点（90px 内）动过手 → 让路。
 *      广告已经关掉、规则手里还是旧坐标的那种补枪。
 *   ③ 同一个通道一律放行，不排队、不等待、不做任何时间限制。
 *
 * 租约在**点击发出去的那一刻就释放**，绝不等"页面变没变"的验证 ——
 * 验证只是记账，不能成为下一枪的前置条件。
 */
package li.gkd.app.matching

import android.graphics.Rect
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import kotlin.math.abs
import li.gkd.app.matching.input.currentTopActivity

object SkipDispatcher {
    /** 认词通道 */
    const val SOURCE_KEYWORD = "keyword"

    /** 订阅规则通道：所有规则共用一个，多步动作才能背靠背执行 */
    const val SOURCE_RULE = "rule"

    /** 手动测试（用户在规则详情里点"执行"） */
    const val SOURCE_MANUAL = "manual"

    /** 一次点击的处理结果 */
    enum class Result {
        /** 真发出去了 */
        Dispatched,

        /** 被另一条通道挡下（没有点击） */
        Blocked,

        /** 该点，但点击本身失败了 */
        Failed,
    }

    /**
     * 一次点击的身份。
     *
     * `source` 决定门禁怎么判重；`x/y` 用来判断"是不是同一个落点"。
     * 故意不带 viewId / 文字：同一个节点上两个不同 position 的动作
     * （豆瓣开屏就是这种）身份会完全一样，拿它判重会把合法的第二枪拦掉。
     */
    data class Target(
        val appId: String,
        val activityId: String?,
        val source: String,
        val x: Int = -1,
        val y: Int = -1,
    ) {
        /** 页面范围：应用 + 界面。构造时算一次，判重时直接比字符串 */
        val scope: String = "$appId/${activityId.orEmpty()}"

        /** 同一个落点（不同通道对"同一颗按钮"的判断可能不一致，位置是最后一道判据） */
        fun near(other: Target): Boolean {
            if (x < 0 || y < 0 || other.x < 0 || other.y < 0) return false
            return abs(x - other.x) <= NEAR_PX && abs(y - other.y) <= NEAR_PX
        }
    }

    private const val NEAR_PX = 90

    /** 别的通道的落点在这么近、这么短时间内，就别再补一枪 */
    private const val CROSS_NEAR_MS = 700L

    /** `handledByOther` 的默认观察窗口 */
    private const val HANDLED_WINDOW_MS = 700L

    /** 兜底：点击回调异常时不让一次点击永久占位（正常路径是点击返回即释放） */
    private const val CLAIM_TIMEOUT_MS = 1_000L

    private class Mark(val source: String, val target: Target, val at: Long) {
        val scope: String = target.scope
    }

    /** 正在点的那些"枪"。只挡别的通道，通常 0 个 */
    private val claims = ArrayList<Mark>(2)

    /** 最近一次点完的记录，用来挡住"旧坐标补枪" */
    private var lastAction: Mark? = null

    // ------------------------------------------------------------ 对外入口

    /**
     * 订阅规则通道（可挂起：点击本身可能是 awaitGesture / 注入）。
     * 租约在点击返回后**立即**释放。
     */
    suspend fun dispatch(target: Target, click: suspend () -> Boolean): Result {
        val claim = acquire(target)
        if (claim == null) return Result.Blocked
        val clicked =
            try {
                click()
            } catch (error: Throwable) {
                release(claim, dispatched = false)
                return Result.Failed
            }
        release(claim, dispatched = clicked)
        return if (clicked) Result.Dispatched else Result.Failed
    }

    /** 认词通道（同步：跑在无障碍回调线程上，不能阻塞） */
    fun dispatchNow(target: Target, click: () -> Boolean): Result {
        val claim = acquire(target)
        if (claim == null) return Result.Blocked
        val clicked =
            try {
                click()
            } catch (error: Throwable) {
                release(claim, dispatched = false)
                return Result.Failed
            }
        release(claim, dispatched = clicked)
        return if (clicked) Result.Dispatched else Result.Failed
    }

    /**
     * 这个应用里，**别的通道**是不是刚刚动过手。
     * 订阅规则用它否决"拿着点击前的旧树再点一次"。
     */
    fun handledByOther(
        appId: String,
        source: String,
        windowMs: Long = HANDLED_WINDOW_MS,
    ): Boolean {
        if (appId.isEmpty()) return false
        val now = SystemClock.elapsedRealtime()
        synchronized(this) {
            prune(now)
            if (claims.any { it.target.appId == appId && it.source != source }) return true
            val last = lastAction ?: return false
            return last.target.appId == appId &&
                last.source != source &&
                now - last.at < windowMs
        }
    }

    /** 从无障碍节点构造 Target（订阅规则通道用） */
    fun targetOf(node: AccessibilityNodeInfo, source: String): Target {
        val rect = Rect()
        runCatching { node.getBoundsInScreen(rect) }
        val top = currentTopActivity
        return Target(
            appId = node.packageName?.toString().orEmpty().ifEmpty { top.appId },
            activityId = top.activityId,
            source = source,
            x = if (rect.isEmpty) -1 else rect.centerX(),
            y = if (rect.isEmpty) -1 else rect.centerY(),
        )
    }

    // ------------------------------------------------------------ 门禁

    private fun acquire(target: Target): Mark? {
        if (target.appId.isEmpty()) return null
        val source = target.source.ifEmpty { "unknown" }
        val now = SystemClock.elapsedRealtime()
        synchronized(this) {
            prune(now)
            // ① 别的通道正在点这个界面 → 让路（同一个通道直接过）
            if (claims.any { it.scope == target.scope && it.source != source }) return null
            // ② 别的通道刚刚在同一个点动过手 → 让路
            val last = lastAction
            if (last != null &&
                last.scope == target.scope &&
                last.source != source &&
                now - last.at < CROSS_NEAR_MS &&
                last.target.near(target)
            ) {
                return null
            }
            // ③ 同一个通道：一律放行
            return Mark(source, target, now).also { claims.add(it) }
        }
    }

    /** 点击返回即释放：验证结果不影响任何人的下一次点击 */
    private fun release(claim: Mark, dispatched: Boolean) {
        synchronized(this) {
            claims.remove(claim)
            if (dispatched) {
                lastAction = Mark(claim.source, claim.target, SystemClock.elapsedRealtime())
            }
        }
    }

    private fun prune(now: Long) {
        claims.removeAll { now - it.at >= CLAIM_TIMEOUT_MS }
    }
}
