/*
 * 闪净 —— 基于 gkd-kit/gkd 修改 (GPL-3.0-only)
 *
 * 规则在路由参数里的编解码。
 *
 * 页面之间传 SjRuleSpec 用的是 JSON 字符串而不是 Parcelable：
 * 路由 key 本身就是 @Serializable 的 data class，字符串字段最稳，
 * 不会因为字段增减导致旧页面崩溃。
 */
package li.gkd.app.sjrule

import li.gkd.app.subscription.SubscriptionJson

object SjRuleCodec {
    fun encode(spec: SjRuleSpec): String =
        runCatching { SubscriptionJson.json.encodeToString(SjRuleSpec.serializer(), spec) }
            .getOrDefault("")

    fun decode(text: String?): SjRuleSpec? {
        if (text.isNullOrBlank()) return null
        return runCatching {
                SubscriptionJson.json.decodeFromString(SjRuleSpec.serializer(), text)
            }
            .getOrNull()
    }
}
