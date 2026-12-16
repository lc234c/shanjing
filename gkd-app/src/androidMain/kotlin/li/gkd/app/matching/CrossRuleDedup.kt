/*
 * 闪净 —— 基于 gkd-kit/gkd 修改 (GPL-3.0-only)
 *
 * 跨规则去重：同一个应用里，一条规则点成功之后的短时间内，别的规则不要再动手。
 *
 * 为什么需要：SkipDispatcher 只挡"别的通道"（认词 / 订阅规则 / 手动测试），
 * 同一个通道内部是完全放行的 —— 一轮查询里 A 规则点完跳过，循环不会停，
 * B 规则还会拿着同一棵树再点一次，于是"关一次、又点一次"。
 *
 * 为什么按 group 而不是按 ruleId：GKD 里的"多步动作"（豆瓣开屏：点坐标① →
 * 123ms 后点坐标②）就是同一个 group 里的多条规则。按 ruleId 分等于把多步拆开，
 * 第二枪会被自己挡掉 —— 那是 3.9.2 的真实回归。所以同组一律放行。
 */
package li.gkd.app.matching

import android.os.SystemClock

object CrossRuleDedup {
    /** 一次点击之后，别的规则在这段时间内不要动手 */
    private const val HOLD_MS = 700L

    @Volatile private var lastAppId: String = ""
    @Volatile private var lastGroupScope: String = ""
    @Volatile private var lastAt: Long = 0L

    /**
     * @param groupScope 规则所属的组，形如 "订阅id:组key"。同一个组内的规则互不阻挡。
     */
    fun blocked(appId: String, groupScope: String): Boolean {
        if (appId.isEmpty() || groupScope.isEmpty()) return false
        val now = SystemClock.elapsedRealtime()
        return lastAppId == appId && lastGroupScope != groupScope && now - lastAt < HOLD_MS
    }

    fun note(appId: String, groupScope: String) {
        if (appId.isEmpty() || groupScope.isEmpty()) return
        lastAppId = appId
        lastGroupScope = groupScope
        lastAt = SystemClock.elapsedRealtime()
    }
}
