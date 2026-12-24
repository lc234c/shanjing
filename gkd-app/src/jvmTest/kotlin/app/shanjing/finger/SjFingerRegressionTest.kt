/*
 * 闪净 —— 自有功能「闪净一指」· 纯 JVM 回归测试（1.8.0o 起补齐）
 *
 * 覆盖明鉴匹配器的一次取树等价性、规则与任务组自检、匹配/任务组日志落盘往返，
 * 以及采集质量评级。不依赖 Android 框架与磁盘。
 */
package app.shanjing.finger

import app.shanjing.finger.SjFingerStore.SjFingerData
import app.shanjing.finger.SjFingerStore.SjFingerSnapshot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import li.gkd.app.sjrule.SjEvidenceLine
import li.gkd.app.sjrule.SjLogStore
import li.gkd.app.sjrule.SjMatcher
import li.gkd.app.sjrule.SjMatchDetail
import li.gkd.app.sjrule.SjMatchLog
import li.gkd.app.sjrule.SjNodeAdapter
import li.gkd.app.sjrule.SjRuleSpec
import li.gkd.app.sjrule.SjScreen
import li.gkd.app.sjrule.SjStrength
import li.gkd.app.sjrule.qualityOf

private class FakeNode(
    val name: String,
    val attrs: Map<String, Any?> = emptyMap(),
    val children: List<FakeNode> = emptyList(),
)

private class FakeAdapter : SjNodeAdapter<FakeNode> {
    override fun getAttr(target: Any, name: String): Any? = (target as FakeNode).attrs[name]
    override fun getName(node: FakeNode): String = node.name
    override fun getParent(node: FakeNode): FakeNode? = null
    override fun getDescendants(node: FakeNode): Sequence<FakeNode> =
        sequence {
            val stack = ArrayDeque(node.children)
            while (stack.isNotEmpty()) {
                val cur = stack.removeFirst()
                yield(cur)
                cur.children.forEach { stack.addLast(it) }
            }
        }
}

private class MemoryLogStore : SjLogStore {
    private var value: String? = null
    override fun load(): String? = value
    override fun save(text: String) { value = text }
}

private fun skipNode(name: String, id: String = "skip_btn"): FakeNode =
    FakeNode(
        name = name,
        attrs =
            mapOf(
                "id" to id,
                "text" to "跳过",
                "visibleToUser" to true,
                "clickable" to true,
                "left" to 800,
                "top" to 60,
                "right" to 960,
                "bottom" to 120,
            ),
    )

class SjFingerRegressionTest {
    private val screen = SjScreen(1080, 2400)
    private val adapter = FakeAdapter()

    @Test
    fun collectNodesFollowsDepthFirstOrderAndRespectsBudget() {
        val leaf = skipNode("leaf")
        val root = FakeNode("root", children = listOf(FakeNode("wrap", children = listOf(leaf))))
        val nodes = SjMatcher.collectNodes(root, adapter)
        assertEquals(listOf("root", "wrap", "leaf"), nodes.map { it.name })

        val wide = FakeNode("root", children = (0..700).map { FakeNode("n$it") })
        assertEquals(SjMatcher.NODE_BUDGET, SjMatcher.collectNodes(wide, adapter).size)
    }

    @Test
    fun findInProducesSameResultAsFind() {
        val target = skipNode("target")
        val root = FakeNode("root", children = listOf(FakeNode("wrap", children = listOf(target))))
        val spec = SjRuleSpec(packageName = "com.demo", resId = "skip_btn", text = "跳过")
        val fromFind = SjMatcher.find(spec, root, adapter, screen)
        val fromFindIn = SjMatcher.findIn(spec, SjMatcher.collectNodes(root, adapter), adapter, screen)
        assertNotNull(fromFind)
        assertNotNull(fromFindIn)
        assertEquals(fromFind.score, fromFindIn.score)
        assertEquals(fromFind.strength, fromFindIn.strength)
        assertEquals(fromFind.trace, fromFindIn.trace)
        assertEquals("target", fromFindIn.anchor.name)
    }

    @Test
    fun findInReportsDetailAndMissReason() {
        val root = FakeNode("root")
        val spec = SjRuleSpec(packageName = "com.demo", resId = "missing_id")
        var hitFlag: Boolean? = null
        var scanned = 0
        val result =
            SjMatcher.findIn(
                spec = spec,
                nodes = SjMatcher.collectNodes(root, adapter),
                adapter = adapter,
                screen = screen,
                onDetail = {
                    hitFlag = it.hit
                    scanned = it.scanned
                },
            )
        assertNull(result)
        assertEquals(false, hitFlag)
        assertEquals(1, scanned)
    }

    @Test
    fun ruleSpecValidationCoversGeometryAndNegativeEvidence() {
        assertTrue(SjRuleSpec(packageName = "").validate().isNotEmpty())
        assertTrue(SjRuleSpec(packageName = "com.demo").validate().isNotEmpty())
        assertTrue(
            SjRuleSpec(packageName = "com.demo", centerX = 101).validate()
                .any { it.contains("中心X") },
        )
        assertTrue(
            SjRuleSpec(packageName = "com.demo", text = "[", textType = SjRuleSpec.TEXT_REGEX)
                .validate().any { it.contains("正则") },
        )
        assertTrue(
            SjRuleSpec(packageName = "com.demo", excludeText = "广告").validate()
                .any { it.contains("排除条件") },
        )
        assertTrue(SjRuleSpec(packageName = "com.demo", resId = "skip").validate().isEmpty())
    }

    @Test
    fun groupRequiresAtLeastTwoSteps() {
        val step = SjRuleSpec(packageName = "com.demo", resId = "skip")
        assertTrue(SjFingerGroup(name = "签到", packageName = "com.demo", steps = listOf(step)).validate().isNotEmpty())
        assertEquals(
            emptyList(),
            SjFingerGroup(name = "签到", packageName = "com.demo", steps = listOf(step, step)).validate(),
        )
    }

    @Test
    fun snapshotRoundTripKeepsGroupsAndThresholds() {
        val step = SjRuleSpec(packageName = "com.demo", resId = "skip")
        val snap =
            SjFingerSnapshot(
                rules = listOf(step),
                groups = listOf(SjFingerGroup(id = "g-1", name = "签到", packageName = "com.demo", steps = listOf(step, step))),
                appMinScores = mapOf("com.demo" to 7),
            )
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        val restored = json.decodeFromString<SjFingerSnapshot>(json.encodeToString(SjFingerSnapshot.serializer(), snap))
        assertEquals(1, restored.rules.size)
        assertEquals(1, restored.groups.size)
        assertEquals(7, restored.appMinScores["com.demo"])
        // 旧 JSON 缺新字段必须按默认值启动
        val legacy = json.decodeFromString<SjFingerSnapshot>("""{"rules":[]}""")
        assertEquals(emptyList(), legacy.groups)
        assertEquals(emptyMap(), legacy.appMinScores)
    }

    @Test
    fun matchLogPersistsAndRestoresEvidence() {
        val store = MemoryLogStore()
        SjMatchLog.attach(store)
        SjMatchLog.clear()
        val detail =
            SjMatchDetail(
                ruleSummary = "文字「跳过」 · id=skip_btn",
                packageName = "com.demo",
                activityName = "com.demo.MainActivity",
                hit = true,
                score = 9,
                threshold = 6,
                strength = SjStrength.STRONG,
                scanned = 12,
                evidence = listOf(SjEvidenceLine("id", 4, true), SjEvidenceLine("text", 4, true)),
                reason = "命中 score=9 strong",
            )
        SjMatchLog.record(detail)
        // 重新 attach 模拟重启恢复
        SjMatchLog.attach(store)
        val restored = SjMatchLog.recent()
        assertEquals(1, restored.size)
        assertEquals("com.demo", restored.first().detail.packageName)
        assertEquals(9, restored.first().detail.score)
        assertEquals(2, restored.first().detail.evidence.size)
        SjMatchLog.clear()
    }

    @Test
    fun groupRunLogPersistsAndRestoresStages() {
        val store = MemoryLogStore()
        SjGroupRunLog.attach(store)
        SjGroupRunLog.clear()
        SjGroupRunLog.record("com.demo", "签到", "start", stepCount = 3, detail = "起步延迟 300ms")
        SjGroupRunLog.record("com.demo", "签到", "fail", step = 2, stepCount = 3, detail = "等待目标页面超时")
        SjGroupRunLog.attach(store)
        val restored = SjGroupRunLog.recent()
        assertEquals(2, restored.size)
        assertEquals("fail", restored.first().stage)
        assertEquals(2, restored.first().step)
        assertFalse(restored.first().detail.isEmpty())
        SjGroupRunLog.clear()
    }

    @Test
    fun qualityReflectsIdentityStrength() {
        assertEquals("稳", qualityOf("跳过", null, null, null).shortTitle)
        assertEquals("一般", qualityOf(null, "关闭", null, true).shortTitle)
        assertEquals("弱", qualityOf(null, null, null, null).shortTitle)
    }

    @Test
    fun fingerprintStrengthMatchesRuleFields() {
        assertEquals(
            SjStrength.STRONG,
            SjRuleSpec(packageName = "com.demo", resId = "skip_btn").fingerprintStrength,
        )
        assertEquals(
            SjStrength.STRONG,
            SjRuleSpec(packageName = "com.demo", text = "立即签到").fingerprintStrength,
        )
        assertEquals(
            SjStrength.WEAK,
            SjRuleSpec(packageName = "com.demo", text = "签到", textType = SjRuleSpec.TEXT_CONTAINS)
                .fingerprintStrength,
        )
        assertEquals(
            SjStrength.NONE,
            SjRuleSpec(packageName = "com.demo", centerX = 90, centerY = 5).fingerprintStrength,
        )
    }

    @Test
    fun matchLogAggregatesRepeatedMissesAndKeepsHits() {
        val store = MemoryLogStore()
        SjMatchLog.attach(store)
        SjMatchLog.clear()
        val miss =
            SjMatchDetail(
                ruleSummary = "文字「立即签到」",
                packageName = "com.demo",
                activityName = null,
                hit = false,
                score = 3,
                threshold = 6,
                strength = SjStrength.WEAK,
                scanned = 80,
                evidence = emptyList(),
                reason = "扫描 80 个节点，无合格目标",
                channel = "group",
                stepNo = 2,
            )
        repeat(4) { SjMatchLog.record(miss) }
        val hit = miss.copy(hit = true, score = 9, reason = "命中 score=9 weak")
        SjMatchLog.record(hit)
        SjMatchLog.record(hit)
        val rows = SjMatchLog.recent()
        // 最新在前：两次命中各自保留，4 次连续未中合并为 1 条
        assertEquals(3, rows.size)
        assertEquals(1, rows[0].repeat)
        assertEquals(1, rows[1].repeat)
        assertEquals(4, rows[2].repeat)
        assertEquals("group", rows[2].detail.channel)
        assertEquals(2, rows[2].detail.stepNo)
        SjMatchLog.attach(store)
        val restored = SjMatchLog.recent()
        assertEquals(3, restored.size)
        assertEquals(4, restored.last().repeat)
        assertEquals(2, restored.last().detail.stepNo)
        SjMatchLog.clear()
    }

    @Test
    fun legacyMatchLogLinesRemainReadable() {
        val store =
            object : SjLogStore {
                override fun load(): String =
                    "08:18:55.123\t文字「跳过」\tcom.demo\t\t0\t3\t6\tweak\t80\t\t扫描 80 个节点，无合格目标"

                override fun save(text: String) = Unit
            }
        SjMatchLog.attach(store)
        val rows = SjMatchLog.recent()
        assertEquals(1, rows.size)
        assertEquals("rule", rows.first().detail.channel)
        assertEquals(0, rows.first().detail.stepNo)
        assertEquals(1, rows.first().repeat)
        SjMatchLog.clear()
    }

    @Test
    fun buildGroupFromRulesPreservesSelectionOrder() {
        val a = SjRuleSpec(packageName = "com.demo", resId = "step_a")
        val b = SjRuleSpec(packageName = "com.demo", resId = "step_b")
        val c = SjRuleSpec(packageName = "com.demo", resId = "step_c")
        val current = SjFingerData(rules = listOf(a, b, c))
        val ordered = listOf(c, a, b)
        val group = SjFingerGroup(name = "签到", packageName = "com.demo", steps = ordered)
        val (errors, next) =
            SjFingerStore.buildGroupFromRules(current, group, disableSource = false, sourceRules = ordered)
        assertEquals(emptyList(), errors)
        assertEquals(1, next.groups.size)
        assertEquals(listOf("step_c", "step_a", "step_b"), next.groups.first().steps.map { it.resId })
        assertEquals(listOf(a, b, c), next.rules)
    }

    @Test
    fun buildGroupFromRulesDisablesSourceWithoutDeleting() {
        val a = SjRuleSpec(packageName = "com.demo", resId = "step_a")
        val b = SjRuleSpec(packageName = "com.demo", resId = "step_b")
        val keep = SjRuleSpec(packageName = "com.demo", resId = "other")
        val current = SjFingerData(rules = listOf(a, b, keep))
        val ordered = listOf(b, a)
        val group = SjFingerGroup(name = "签到", packageName = "com.demo", steps = ordered)
        val (errors, next) =
            SjFingerStore.buildGroupFromRules(current, group, disableSource = true, sourceRules = ordered)
        assertEquals(emptyList(), errors)
        assertEquals(3, next.rules.size)
        assertFalse(next.rules.first { it.resId == "step_a" }.status)
        assertFalse(next.rules.first { it.resId == "step_b" }.status)
        assertTrue(next.rules.first { it.resId == "other" }.status)
    }

    @Test
    fun buildGroupFromRulesRejectsLessThanTwoSteps() {
        val a = SjRuleSpec(packageName = "com.demo", resId = "step_a")
        val current = SjFingerData(rules = listOf(a))
        val group = SjFingerGroup(name = "签到", packageName = "com.demo", steps = listOf(a))
        val (errors, next) =
            SjFingerStore.buildGroupFromRules(current, group, disableSource = true, sourceRules = listOf(a))
        assertTrue(errors.isNotEmpty())
        assertEquals(0, next.groups.size)
        assertEquals(listOf(a), next.rules)
    }

    @Test
    fun moveRulesToGroupInDataUpdatesOnlySelected() {
        val a = SjRuleSpec(packageName = "com.demo", resId = "a")
        val b = SjRuleSpec(packageName = "com.demo", resId = "b")
        val c = SjRuleSpec(packageName = "com.demo", resId = "c")
        val current = SjFingerData(rules = listOf(a, b, c))
        val moved =
            SjFingerStore.moveRulesToGroupInData(current, listOf(b, a), "g-1")
        assertEquals("g-1", moved.rules.first { it.resId == "a" }.groupId)
        assertEquals("g-1", moved.rules.first { it.resId == "b" }.groupId)
        assertEquals("", moved.rules.first { it.resId == "c" }.groupId)
        val back = SjFingerStore.moveRulesToGroupInData(moved, listOf(a), "")
        assertEquals("", back.rules.first { it.resId == "a" }.groupId)
        assertEquals("g-1", back.rules.first { it.resId == "b" }.groupId)
        assertEquals(listOf(a, b, c), current.rules)
    }

    // ---------------------------------------------------------------- 1.8.0s 手势连点纯函数

    @Test
    fun gesturePointScalesAndNormalizesAcrossResolutions() {
        val p = app.shanjing.gesture.SjGesturePoint(0.5f, 0.25f)
        assertEquals(540 to 270, app.shanjing.gesture.sjScalePoint(p, 1080, 1080))
        assertEquals(720 to 360, app.shanjing.gesture.sjScalePoint(p, 1440, 1440))
        assertEquals(1079 to 0, app.shanjing.gesture.sjScalePoint(app.shanjing.gesture.SjGesturePoint(2f, -1f), 1080, 1080))
        val back = app.shanjing.gesture.sjNormalizePoint(720, 360, 1440, 1440)
        assertEquals(0.5f, back.x)
        assertEquals(0.25f, back.y)
    }

    @Test
    fun gestureTraceBecomesTapSwipeOrPathAndClampsDuration() {
        val tap =
            app.shanjing.gesture.sjActionFromTrace(
                listOf(app.shanjing.gesture.SjGesturePoint(0.2f, 0.3f)),
                durationMs = 5000L,
                holdMs = 40L,
            )
        assertEquals("TAP", tap?.type)
        assertEquals(40L, tap?.durationMs)

        val swipe =
            app.shanjing.gesture.sjActionFromTrace(
                listOf(
                    app.shanjing.gesture.SjGesturePoint(0.2f, 0.5f),
                    app.shanjing.gesture.SjGesturePoint(0.8f, 0.5f),
                ),
                durationMs = 300L,
                holdMs = 40L,
            )
        assertEquals("SWIPE", swipe?.type)
        assertEquals(300L, swipe?.durationMs)
        assertEquals(10L, app.shanjing.gesture.sjClampDuration(0L))
        assertEquals(60_000L, app.shanjing.gesture.sjClampDuration(120_000L))
    }

    @Test
    fun gesturePlanValidationRequiresSteps() {
        val empty = app.shanjing.gesture.SjGesturePlan(name = "空计划", mode = app.shanjing.gesture.SJ_GESTURE_MODE_POINTS)
        assertTrue(app.shanjing.gesture.sjValidatePlan(empty).isNotEmpty())
        val filled =
            empty.copy(tapPoints = listOf(app.shanjing.gesture.SjGesturePoint(0.5f, 0.5f)))
        assertTrue(app.shanjing.gesture.sjValidatePlan(filled).isEmpty())
        assertEquals(1, filled.stepCount)
    }
}
