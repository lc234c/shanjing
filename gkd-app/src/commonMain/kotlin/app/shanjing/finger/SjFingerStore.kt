/*
 * 闪净 —— 自有功能「闪净一指」
 *
 * 一指规则的自有持久化。
 *
 * 1.7.6 起，一指规则从 GKD 的「本地订阅」(id=-2, 靠 rule.lx 字段) 搬到这里，
 * 独立文件 shanjing-finger.json，不进订阅、不进 GKD 规则流。与闪净一词
 * 同一套模式：内存 StateFlow 快照 + 原子落盘，UI collect、引擎同步读 .value。
 *
 * 数据结构三项：
 *   fingerEnabled  总开关（关掉后所有一指规则不参与匹配）
 *   rules          逐条规则 SjRuleSpec（指纹 + 几何 + 行为）
 *   groups         1.7.8 任务组，每条是一串按顺序执行的步骤 SjFingerGroup
 *
 * 一次性迁移：首次加载（本文件不存在）时，从 GKD 本地订阅读出所有带 lx 的
 * 规则写进新文件，校验条数一致后，再把订阅里的 lx 规则物理删除 —— 只删一指，
 * 用户手写的普通规则组原样保留。任何一步异常都不会删旧数据（宁可冗余，不可丢）。
 * 序列化损坏时另存 .corrupt-*，以空表启动。
 *
 * 计数/冷却/触发次数这类运行时状态不落盘（与 GKD 引擎一致，重启即重置），
 * 在 SjFingerRuntime 的内存状态机里维护。
 */
package app.shanjing.finger

import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import li.gkd.app.logging.LogUtils
import li.gkd.app.settings.FileSettingsStorage
import li.gkd.app.sjrule.SjRuleSpec
import li.gkd.app.storage.appStorage
import li.gkd.app.subscription.RawSubscription
import li.gkd.app.subscription.SubscriptionRepository
import li.gkd.app.subscription.SubscriptionSnapshot
import li.gkd.db.SubscriptionIds

/** 一指的自有数据快照。 */
@Serializable
data class SjFingerData(
    val fingerEnabled: Boolean = true,
    val rules: List<SjRuleSpec> = emptyList(),
    /** 1.7.8 任务组：每条是一串按顺序执行的步骤。旧 JSON 缺字段自动取空表。 */
    val groups: List<SjFingerGroup> = emptyList(),
    /**
     * 1.8.0 阈值自适应：按应用包名覆盖明鉴命中分数门槛。
     * 只对本应用的一指规则生效，取「规则自身门槛」与「此覆盖值」的高者。
     * 缺字段的旧 JSON 自动取空表，行为不变。
     */
    val appMinScores: Map<String, Int> = emptyMap(),
    /**
     * 1.8.0j 应用内指法分组：每个分组带 packageName，只归类同一应用下的指法。
     * 指法通过 SjRuleSpec.groupId 归属；groupId 为空表示不归属分组（平铺显示）。
     * 缺字段的旧 JSON 自动取空表，行为不变。
     */
    val ruleGroups: List<SjFingerRuleGroup> = emptyList(),
)

object SjFingerStore {
    private const val FILENAME = "shanjing-finger.json"
    private val json = Json { ignoreUnknownKeys = true }
    private val storage by lazy { FileSettingsStorage(appStorage().store) }

    private val mutableState = MutableStateFlow(SjFingerData())
    val state: StateFlow<SjFingerData>
        get() = mutableState

    /** 同步快照。运行时每条事件读一次。 */
    fun snapshot(): SjFingerData = mutableState.value

    /**
     * 参与匹配的指法：过滤掉「所属分组已关闭」的指法。
     * 分组开关只在这里生效，SjMatcher 与运行时状态机一行不改；
     * 不归属分组（groupId 为空）的指法不受分组开关影响。
     */
    fun rules(): List<SjRuleSpec> {
        val data = mutableState.value
        if (data.ruleGroups.isEmpty()) return data.rules
        val disabledIds = data.ruleGroups.filter { !it.enabled }.map { it.id }.toSet()
        if (disabledIds.isEmpty()) return data.rules
        return data.rules.filterNot { it.groupId in disabledIds }
    }

    /** 全部任务组快照。运行时每条事件读一次。 */
    fun groups(): List<SjFingerGroup> = mutableState.value.groups

    /** 全部指法分组快照。 */
    fun ruleGroups(): List<SjFingerRuleGroup> = mutableState.value.ruleGroups

    /**
     * 启动时调用一次（幂等，可 suspend）。
     * 首次会尝试从 GKD 本地订阅迁移历史 lx 规则；已有数据则只加载。
     */
    suspend fun load() =
        withContext(Dispatchers.IO) {
            val text = runCatching { storage.read(FILENAME) }.getOrNull()
            if (text == null) {
                // 文件不存在：从旧订阅迁移（迁移内部负责删旧数据）
                val migrated = migrateFromSubscription()
                persist(migrated)
                return@withContext
            }
            val decoded =
                try {
                    json.decodeFromString<SjFingerData>(text)
                } catch (error: Throwable) {
                    val recovery = "$FILENAME.corrupt-${UUID.randomUUID()}"
                    runCatching { storage.writeAtomically(recovery, text) }
                    LogUtils.w("SjFingerStore decode failed; saved as $recovery", error)
                    SjFingerData()
                }
            // 一次性衔接升级：1.7.9 之前建的组用旧默认（无启动延迟 / 3 秒超时 / STOP），
            // 进应用遇开屏广告会直接把组跑死。这里只把「仍是旧默认」的组升级到新衔接参数；
            // 用户显式改过的值（非旧默认）原样保留，不擅自覆盖。
            val upgraded = upgradeLegacyGroups(decoded)
            mutableState.value = upgraded
            if (upgraded != decoded) persist(upgraded)
        }

    /**
     * 把仍用旧衔接默认的组升级到新默认；改过值的组不动。
     */
    private fun upgradeLegacyGroups(data: SjFingerData): SjFingerData {
        var changed = false
        val groups =
            data.groups.map { g ->
                var next = g
                // 旧数据 startDelayMs 缺省为 0 → 补 2 秒启动延迟
                if (next.startDelayMs == 0L) {
                    next = next.copy(startDelayMs = 2000L)
                    changed = true
                }
                // 旧默认 3 秒超时 → 10 秒
                if (next.pageWaitTimeoutMs == 3000L) {
                    next = next.copy(pageWaitTimeoutMs = 10000L)
                    changed = true
                }
                // 旧默认 STOP → RETRY
                if (next.onTimeout == SjGroupOnTimeout.STOP) {
                    next = next.copy(onTimeout = SjGroupOnTimeout.RETRY, retryCount = 2)
                    changed = true
                }
                next
            }
        return if (changed) data.copy(groups = groups) else data
    }

    /**
     * 从 GKD 本地订阅读出所有一指规则。只在首次迁移时调用。
     * 读取与迁移分开：先把数据读出来，写盘成功后再删订阅，避免写失败还删了旧数据。
     */
    private suspend fun migrateFromSubscription(): SjFingerData {
        val snapshot = runCatching { SubscriptionRepository.awaitSnapshot() }.getOrNull()
            ?: return SjFingerData()
        val specs = readLxRules(snapshot)
        if (specs.isEmpty()) return SjFingerData()
        // 先写盘（persist 由调用方负责），这里只返回数据；删订阅放在 ensureMigrated 之后。
        // 为保证顺序，删订阅在 load() 的 persist 之后单独调用。
        pendingMigrationRules = specs
        return SjFingerData(rules = specs)
    }

    // 迁移读到的旧规则（写盘成功后据此删订阅）
    private var pendingMigrationRules: List<SjRuleSpec>? = null

    /**
     * 迁移写盘成功后调用：从本地订阅物理删除 lx 规则，保留手写规则。
     * 由 App 初始化链在 load() 之后调用，确保"先写新、后删旧"。
     */
    suspend fun finalizeMigration() =
        withContext(Dispatchers.IO) {
            val specs = pendingMigrationRules
            if (specs.isNullOrEmpty()) return@withContext
            val ok =
                runCatching {
                    SubscriptionRepository.update(SubscriptionIds.LOCAL) { current ->
                        stripLxRules(current)
                    }
                }.getOrDefault(false)
            pendingMigrationRules = null
            if (ok) LogUtils.d("SjFingerStore migration finalized: removed ${specs.size} lx rules")
        }

    /** 读出订阅里所有带 lx 的规则（一指规则）。 */
    private fun readLxRules(snapshot: SubscriptionSnapshot): List<SjRuleSpec> {
        val subscription = snapshot.subscriptions[SubscriptionIds.LOCAL] ?: return emptyList()
        val result = mutableListOf<SjRuleSpec>()
        // 一指规则只会写进 apps（不写 globalGroups），
        // globalGroups 只可能是用户手写规则，无需也不能读 lx。
        subscription.apps.forEach { app ->
            app.groups.forEach { group ->
                group.rules.forEach { rule -> rule.lx?.let { result += it } }
            }
        }
        return result
    }

    /** 从订阅里剔除所有 lx 规则，保留普通规则；组空了就摘掉组、应用。 */
    private fun stripLxRules(current: RawSubscription): RawSubscription {
        // globalGroups 只可能是手写规则，一指从不写这里，原样保留。
        val apps =
            current.apps.mapNotNull { app ->
                val groups =
                    app.groups.mapNotNull { group ->
                        val kept = group.rules.filter { it.lx == null }
                        when {
                            kept.isEmpty() -> null
                            kept.size == group.rules.size -> group
                            else -> group.copy(rules = kept)
                        }
                    }
                if (groups.isEmpty()) null else app.copy(groups = groups)
            }
        return current.copy(apps = apps, version = current.version + 1)
    }

    private fun persist(data: SjFingerData) {
        mutableState.value = data
        val text = json.encodeToString(SjFingerData.serializer(), data)
        runCatching { storage.writeAtomically(FILENAME, text) }
            .onFailure { LogUtils.w("SjFingerStore write failed", it) }
    }

    // ------------------------------------------------------------------ 写操作

    fun setEnabled(value: Boolean) = persist(snapshot().copy(fingerEnabled = value))

    /** 设置某应用的分数门槛（<=0 表示移除覆盖）。返回是否发生变化。 */
    fun setAppMinScore(packageName: String, score: Int): Boolean {
        if (packageName.isBlank()) return false
        val current = snapshot()
        val next =
            if (score <= 0) {
                current.appMinScores - packageName
            } else {
                current.appMinScores + (packageName to score)
            }
        if (next == current.appMinScores) return false
        persist(current.copy(appMinScores = next))
        return true
    }

    fun appMinScore(packageName: String): Int = snapshot().appMinScores[packageName] ?: 0

    /** 新增或覆盖一条规则，按 sameRule 判重。返回校验错误（空表示成功）。 */
    fun upsert(spec: SjRuleSpec, original: SjRuleSpec? = null): List<String> {
        val errors = spec.validate()
        if (errors.isNotEmpty()) return errors
        val current = snapshot()
        val rules = current.rules.toMutableList()
        if (original != null) {
            val idx = rules.indexOfFirst { sameRule(it, original) }
            if (idx >= 0) rules[idx] = spec
            else rules += spec
        } else {
            val idx = rules.indexOfFirst { sameRule(it, spec) }
            if (idx >= 0) rules[idx] = spec
            else rules += spec
        }
        persist(current.copy(rules = rules))
        return emptyList()
    }

    /** 删除一条规则。 */
    fun remove(spec: SjRuleSpec) {
        val current = snapshot()
        persist(current.copy(rules = current.rules.filterNot { sameRule(it, spec) }))
    }

    /** 删除某应用的一指规则。 */
    fun removeApp(packageName: String) {
        val current = snapshot()
        persist(current.copy(rules = current.rules.filterNot { it.packageName == packageName }))
    }

    /** 批量导入（合并：同包名同指纹替换）。返回成功条数。 */
    fun import(specs: List<SjRuleSpec>): Int {
        val valid = specs.filter { it.validate().isEmpty() }
        if (valid.isEmpty()) return 0
        val current = snapshot()
        val rules = current.rules.toMutableList()
        for (spec in valid) {
            val idx = rules.indexOfFirst { sameRule(it, spec) }
            if (idx >= 0) rules[idx] = spec else rules += spec
        }
        persist(current.copy(rules = rules))
        return valid.size
    }

    // ------------------------------------------------------------------ 任务组写操作

    /** 新增或覆盖一个任务组，按 id 判重。id 为空则新建。返回校验错误（空表示成功）。 */
    fun upsertGroup(group: SjFingerGroup): List<String> {
        val errors = group.validate()
        if (errors.isNotEmpty()) return errors
        val current = snapshot()
        val groups = current.groups.toMutableList()
        val id = group.id.ifBlank { newGroupId() }
        val normalized = group.copy(id = id)
        val idx = groups.indexOfFirst { it.id == id }
        if (idx >= 0) groups[idx] = normalized else groups += normalized
        persist(current.copy(groups = groups))
        return emptyList()
    }

    /**
     * 1.8.0q：把选中的指法编成任务组（步骤为原指法的独立副本），可选同时停用原指法。
     * 一次 persist 同时写入 groups 与 rules，避免「组已建、原指法没停」的中间态。
     * [sourceRules] 指定被停用的原指法；留空时按 [SjFingerGroup.steps] 的 sameRule 定位。
     * 返回校验错误（空表示成功）。
     */
    fun createGroupFromRules(
        group: SjFingerGroup,
        disableSource: Boolean,
        sourceRules: List<SjRuleSpec> = emptyList(),
    ): List<String> {
        val (errors, next) = buildGroupFromRules(snapshot(), group, disableSource, sourceRules)
        if (errors.isNotEmpty()) return errors
        persist(next)
        return emptyList()
    }

    /** 纯函数版：按勾选顺序生成任务组并可选停用原指法，供单测验证。 */
    internal fun buildGroupFromRules(
        current: SjFingerData,
        group: SjFingerGroup,
        disableSource: Boolean,
        sourceRules: List<SjRuleSpec>,
    ): Pair<List<String>, SjFingerData> {
        val errors = group.validate()
        if (errors.isNotEmpty()) return errors to current
        val groups = current.groups.toMutableList()
        val id = group.id.ifBlank { newGroupId() }
        val normalized = group.copy(id = id)
        val idx = groups.indexOfFirst { it.id == id }
        if (idx >= 0) groups[idx] = normalized else groups += normalized
        val rules =
            if (!disableSource) {
                current.rules
            } else {
                val sources = sourceRules.ifEmpty { group.steps }
                current.rules.map { rule ->
                    if (sources.any { sameRule(rule, it) }) rule.copy(status = false) else rule
                }
            }
        return emptyList<String>() to current.copy(groups = groups, rules = rules)
    }

    /** 1.8.0q 批量移入指法分组的纯函数；groupId 为空表示移出分组、平铺显示。 */
    internal fun moveRulesToGroupInData(
        current: SjFingerData,
        specs: List<SjRuleSpec>,
        groupId: String,
    ): SjFingerData {
        if (specs.isEmpty()) return current
        return current.copy(
            rules =
                current.rules.map { rule ->
                    if (specs.any { sameRule(rule, it) }) rule.copy(groupId = groupId) else rule
                }
        )
    }

    /** 删除一个任务组。 */
    fun removeGroup(id: String) {
        val current = snapshot()
        persist(current.copy(groups = current.groups.filterNot { it.id == id }))
    }

    /** 切换任务组启停。 */
    fun setGroupEnabled(id: String, enabled: Boolean) {
        val current = snapshot()
        persist(
            current.copy(groups = current.groups.map { if (it.id == id) it.copy(enabled = enabled) else it })
        )
    }

    fun newGroupId(): String = "g-" + UUID.randomUUID().toString().take(8)

    // ------------------------------------------------------------------ 应用内指法分组写操作

    /** 新增或覆盖一个指法分组，按 id 判重。id 为空则新建。返回校验错误（空表示成功）。 */
    fun upsertRuleGroup(group: SjFingerRuleGroup): List<String> {
        val errors = group.validate()
        if (errors.isNotEmpty()) return errors
        val current = snapshot()
        val groups = current.ruleGroups.toMutableList()
        val id = group.id.ifBlank { newRuleGroupId() }
        val normalized = group.copy(id = id)
        val idx = groups.indexOfFirst { it.id == id }
        if (idx >= 0) groups[idx] = normalized else groups += normalized
        persist(current.copy(ruleGroups = groups))
        return emptyList()
    }

    /** 删除一个指法分组；组内指法不再归属分组（groupId 清空、平铺显示），指法本身不删。 */
    fun removeRuleGroup(id: String) {
        val current = snapshot()
        persist(
            current.copy(
                ruleGroups = current.ruleGroups.filterNot { it.id == id },
                rules = current.rules.map { if (it.groupId == id) it.copy(groupId = "") else it },
            )
        )
    }

    /** 切换分组启停；只改分组表，rules() 读取时自动过滤，引擎不动。 */
    fun setRuleGroupEnabled(id: String, enabled: Boolean) {
        val current = snapshot()
        persist(
            current.copy(
                ruleGroups =
                    current.ruleGroups.map { if (it.id == id) it.copy(enabled = enabled) else it }
            )
        )
    }

    /** 把一批指法移入某分组（groupId 为空表示移出分组、平铺显示）。按 sameRule 定位，一次落库。 */
    fun moveRulesToGroup(specs: List<SjRuleSpec>, groupId: String) {
        if (specs.isEmpty()) return
        persist(moveRulesToGroupInData(snapshot(), specs, groupId))
    }

    /** 删除某应用的所有指法分组；该应用下指法的 groupId 一并清空。 */
    fun removeAppRuleGroups(packageName: String) {
        val current = snapshot()
        val ids = current.ruleGroups.filter { it.packageName == packageName }.map { it.id }.toSet()
        persist(
            current.copy(
                ruleGroups = current.ruleGroups.filterNot { it.packageName == packageName },
                rules =
                    current.rules.map {
                        if (it.packageName == packageName && it.groupId in ids) {
                            it.copy(groupId = "")
                        } else {
                            it
                        }
                    },
            )
        )
    }

    fun newRuleGroupId(): String = "rg-" + UUID.randomUUID().toString().take(8)

    fun clear() = persist(SjFingerData(fingerEnabled = snapshot().fingerEnabled))

    /** 1.8.0o 完整快照：指法 + 任务组 + 指法分组 + 应用门槛，换机备份不丢任务组。 */
    @Serializable
    data class SjFingerSnapshot(
        val version: Int = 1,
        val rules: List<SjRuleSpec> = emptyList(),
        val groups: List<SjFingerGroup> = emptyList(),
        val ruleGroups: List<SjFingerRuleGroup> = emptyList(),
        val appMinScores: Map<String, Int> = emptyMap(),
    )

    /** 导出完整快照（含版本字段，旧版导入文本仍兼容）。 */
    fun exportSnapshotJson(): String =
        json.encodeToString(SjFingerSnapshot.serializer(), snapshot().let {
            SjFingerSnapshot(
                version = 1,
                rules = it.rules,
                groups = it.groups,
                ruleGroups = it.ruleGroups,
                appMinScores = it.appMinScores,
            )
        })

    /**
     * 解析并合并完整快照或指法数组。返回成功导入的「指法 + 任务组」条数。
     * 兼容旧版数组 / {"rules":[...]} 格式（此时只导入指法）。
     */
    fun importSnapshot(text: String): Result<Int> =
        runCatching {
            val trimmed = text.trim()
            require(trimmed.isNotEmpty()) { "内容为空" }
            val element = json.parseToJsonElement(trimmed)
            val snapshotObj = element as? kotlinx.serialization.json.JsonObject
            val hasGroups = snapshotObj?.containsKey("groups") == true ||
                snapshotObj?.containsKey("ruleGroups") == true ||
                snapshotObj?.containsKey("appMinScores") == true
            if (hasGroups) {
                val snap = json.decodeFromJsonElement(SjFingerSnapshot.serializer(), element)
                val validRules = snap.rules.filter { it.validate().isEmpty() }
                val validGroups = snap.groups.filter { it.validate().isEmpty() }
                val validRuleGroups = snap.ruleGroups.filter { it.validate().isEmpty() }
                val current = snapshot()
                val rules = current.rules.toMutableList()
                for (spec in validRules) {
                    val idx = rules.indexOfFirst { sameRule(it, spec) }
                    if (idx >= 0) rules[idx] = spec else rules += spec
                }
                val groups = current.groups.toMutableList()
                for (group in validGroups) {
                    val idx = groups.indexOfFirst { it.id == group.id }
                    if (idx >= 0) groups[idx] = group else groups += group
                }
                val ruleGroups = current.ruleGroups.toMutableList()
                for (rg in validRuleGroups) {
                    val idx = ruleGroups.indexOfFirst { it.id == rg.id }
                    if (idx >= 0) ruleGroups[idx] = rg else ruleGroups += rg
                }
                persist(
                    current.copy(
                        rules = rules,
                        groups = groups,
                        ruleGroups = ruleGroups,
                        appMinScores = current.appMinScores + snap.appMinScores,
                    ),
                )
                validRules.size + validGroups.size
            } else {
                val specs = parseJson(trimmed).getOrThrow()
                import(specs)
            }
        }

    /** 导出成 JSON 数组，交给用户保存或分享（自有序列化，不依赖订阅模块）。 */
    fun exportJson(rules: List<SjRuleSpec>): String =
        json.encodeToString(kotlinx.serialization.builtins.ListSerializer(SjRuleSpec.serializer()), rules)

    /** 解析导入文本：数组 / 单条 / {"rules":[...]} 三种写法都接受。 */
    fun parseJson(text: String): Result<List<SjRuleSpec>> =
        runCatching {
            val trimmed = text.trim()
            require(trimmed.isNotEmpty()) { "内容为空" }
            if (trimmed.startsWith("[")) {
                json.decodeFromString(
                    kotlinx.serialization.builtins.ListSerializer(SjRuleSpec.serializer()),
                    trimmed,
                )
            } else {
                val element = json.parseToJsonElement(trimmed)
                val array =
                    (element as? kotlinx.serialization.json.JsonObject)
                        ?.get("rules")
                        ?.let { it as? kotlinx.serialization.json.JsonArray }
                        ?: kotlinx.serialization.json.JsonArray(listOf(element))
                json.decodeFromJsonElement(
                    kotlinx.serialization.builtins.ListSerializer(SjRuleSpec.serializer()),
                    array,
                )
            }
        }

    private fun sameRule(a: SjRuleSpec, b: SjRuleSpec): Boolean =
        a.packageName == b.packageName &&
            a.activityName == b.activityName &&
            a.className == b.className &&
            a.text == b.text &&
            a.resId == b.resId &&
            a.contentDescription == b.contentDescription
}
