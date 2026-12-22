/*
 * 闪净 —— 基于 gkd-kit/gkd 修改 (GPL-3.0-only)
 *
 * 认词的触发记录。
 *
 * 直接复用订阅的记录管线（RuntimeRecordRepository），subsId 用内置订阅的负数，
 * 于是「触发记录」里会以「认词」的名义出现，和订阅规则在同一条时间线上。
 */
package li.gkd.app.record

import app.shanjing.runtime.appScope
import app.shanjing.runtime.launchLogged
import li.gkd.app.keyword.KeywordSubscription

object KeywordRecord {
    fun write(appId: String, activityId: String?) {
        if (appId.isEmpty()) return
        val input =
            ActionRecordInput(
                appId = appId,
                activityId = activityId,
                subsId = KeywordSubscription.ID,
                subsVersion = 1,
                groupKey = 0,
                groupType = 0, // 全局组
                ruleIndex = 0,
                ruleKey = 0,
                time = System.currentTimeMillis(),
            )
        // 和订阅记录走同一个 scope：写库失败只会记日志，不会因为协程异常把 App 带崩
        appScope.launchLogged { RuntimeRecordRepository.recordAction(input) }
    }
}
