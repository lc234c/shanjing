package li.gkd.app.subscription

import li.gkd.app.sjrule.SjRuleSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 回归：本地订阅写入后重新读取，一指规则的 lx 指纹必须保留。
 *
 * 背景：RawSubscriptionParser.jsonToRuleRaw 手工逐字段构造 RawAppRule，
 * 曾漏掉 lx，导致每次落盘重载都把一指规则误判成手写规则。
 * 这里用真实序列化往返锁住这个行为。
 */
class LxRoundTripTest {

    @Test
    fun lxSurvivesSubscriptionWriteThenRead() {
        val spec =
            SjRuleSpec(
                packageName = "com.example.ad",
                text = "跳过",
                resId = "com.example.ad:id/skip",
                centerX = 88,
                centerY = 12,
            )
        // 写入侧：kotlinx 序列化（与 FileSubscriptionFiles.write 一致）
        val lxJson = SubscriptionJson.json.encodeToString(SjRuleSpec.serializer(), spec)
        val source =
            """
            {
              id: -2,
              name: "本地规则",
              version: 1,
              apps: [
                {
                  id: "com.example.ad",
                  groups: [
                    {
                      key: 1234567,
                      name: "com.example.ad",
                      rules: [ { key: 111, matches: "*", lx: $lxJson } ]
                    }
                  ]
                }
              ]
            }
            """.trimIndent()

        val parsed = RawSubscriptionParser.parse(source, json5 = false)
        val rules = parsed.apps.single().groups.single().rules
        assertEquals(1, rules.size)
        val lx = rules.single().lx
        assertNotNull("lx 必须在读取后保留，否则一指规则会被误判为手写", lx)
        assertEquals(spec.packageName, lx!!.packageName)
        assertEquals(spec.text, lx.text)
        assertEquals(spec.resId, lx.resId)
        assertEquals(spec.centerX, lx.centerX)
        assertEquals(spec.centerY, lx.centerY)
    }

    @Test
    fun plainRuleStillHasNoLx() {
        // 手写规则没有 lx，解析后仍应为 null（兼容旧订阅）
        val source =
            """
            {
              id: -2, name: "本地规则", version: 1,
              apps: [ { id: "app.x", groups: [ { key: 1, name: "app.x", rules: [ { key: 2, matches: "*" } ] } ] } ]
            }
            """.trimIndent()
        val parsed = RawSubscriptionParser.parse(source, json5 = false)
        assertNull(parsed.apps.single().groups.single().rules.single().lx)
    }
}
