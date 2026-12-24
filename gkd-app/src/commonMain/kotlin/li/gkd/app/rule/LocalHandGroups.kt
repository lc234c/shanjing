/*
 * 闪净 —— 基于 gkd-kit/gkd 修改 (GPL-3.0-only)
 *
 * 本地订阅（id = -2）里「手写的普通规则组」的读取与删除。
 *
 * 1.7.6 起一指规则已迁到自有存储 SjFingerStore；本地订阅里只剩用户手写的
 * GKD 规则组，这里只保留页面实际用到的分组读取与删除两件事。
 */
package li.gkd.app.rule

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import li.gkd.app.subscription.SubscriptionRepository
import li.gkd.app.subscription.SubscriptionSnapshot
import li.gkd.db.SubscriptionIds

/** 本地订阅里「手写的普通规则组」。 */
data class LocalRuleGroup(
    val appId: String?,
    val appName: String?,
    val groupKey: Int,
    val name: String,
    val ruleCount: Int,
    val desc: String?,
)

object LocalHandGroups {
    /**
     * 本地订阅里的手写规则组（不含纯一指组）。
     *
     * 一指生成的组里每条规则都带 lx；用户手写的组一条都没有。
     * 混在一起的组（手改 JSON 塞进去的）按普通规则条数单独计数，
     * 这样两边都不会漏掉对方的规则。
     */
    fun localGroupsOf(snapshot: SubscriptionSnapshot): List<LocalRuleGroup> {
        val subscription = snapshot.subscriptions[SubscriptionIds.LOCAL] ?: return emptyList()
        val result = mutableListOf<LocalRuleGroup>()
        subscription.globalGroups.forEach { group ->
            // 全局组只可能是手写规则：一指只会写进 apps
            val normal = group.rules.size
            if (normal > 0) {
                result +=
                    LocalRuleGroup(
                        appId = null,
                        appName = null,
                        groupKey = group.key,
                        name = group.name,
                        ruleCount = normal,
                        desc = group.desc,
                    )
            }
        }
        subscription.apps.forEach { app ->
            app.groups.forEach { group ->
                val normal = group.rules.count { it.lx == null }
                if (normal > 0) {
                    result +=
                        LocalRuleGroup(
                            appId = app.id,
                            appName = app.name,
                            groupKey = group.key,
                            name = group.name,
                            ruleCount = normal,
                            desc = group.desc,
                        )
                }
            }
        }
        return result
    }

    /** 删除一个手写规则组（组清空后应用也一并摘掉） */
    suspend fun removeGroup(appId: String?, groupKey: Int): Boolean =
        runCatching {
                withContext(Dispatchers.IO) {
                    SubscriptionRepository.update(SubscriptionIds.LOCAL) { current ->
                        val exists =
                            if (appId == null) {
                                current.globalGroups.any { it.key == groupKey }
                            } else {
                                current.apps
                                    .firstOrNull { it.id == appId }
                                    ?.groups
                                    ?.any { it.key == groupKey } == true
                            }
                        // RawSubscription 的 equals 是引用相等，不能用 == 判断有没有改动
                        if (!exists) return@update current
                        if (appId == null) {
                            current.copy(
                                globalGroups =
                                    current.globalGroups.filterNot { it.key == groupKey },
                                version = current.version + 1,
                            )
                        } else {
                            current.copy(
                                apps =
                                    current.apps.mapNotNull { app ->
                                        if (app.id != appId) return@mapNotNull app
                                        val groups = app.groups.filterNot { it.key == groupKey }
                                        if (groups.isEmpty()) null else app.copy(groups = groups)
                                    },
                                version = current.version + 1,
                            )
                        }
                    }
                }
            }
            .getOrDefault(false)
}
