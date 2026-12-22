/*
 * 闪净 —— 基于 gkd-kit/gkd 修改 (GPL-3.0-only)
 *
 * 自定义规则的存放位置。
 *
 * 不另起一套数据库：规则直接写进 GKD 的「本地订阅」（id = -2），
 * 一个应用一个分组，分组下每条规则都带 [SjRuleSpec]。
 * 这样做的直接好处：
 *   · 订阅页、按应用配置、规则开关、触发记录、导出备份 —— 全都是现成的；
 *   · 规则一旦保存，下一次匹配就会自动生效，不需要额外的"应用"动作；
 *   · 用户想手改 JSON 也行，改完还是同一份数据。
 *
 * 写入走 SubscriptionRepository.update()，它内部持锁并落盘，
 * 不会和订阅刷新互相覆盖。
 */
package li.gkd.app.sjrule

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import li.gkd.app.subscription.RawSubscription
import li.gkd.app.subscription.SubscriptionRepository
import li.gkd.app.subscription.SubscriptionSnapshot
import li.gkd.db.SubscriptionIds

/** 一条自定义规则在订阅里的位置，编辑/删除时靠它定位 */
data class SjRuleEntry(
    val appId: String,
    val appName: String?,
    val groupKey: Int,
    val index: Int,
    val spec: SjRuleSpec,
)

/**
 * 本地订阅里「手写的普通规则组」。
 *
 * 和一指规则同住在 LOCAL 里，区别只在 rule.lx：有 lx 是一指采集的，
 * 没有就是用户自己写的 GKD 规则。一指页把两者放在一起展示，
 * 但编辑方式不同 —— 一指回一指编辑器，本地组回 GKD 的规则组编辑器。
 */
data class LocalRuleGroup(
    val appId: String?,
    val appName: String?,
    val groupKey: Int,
    val name: String,
    val ruleCount: Int,
    val desc: String?,
)

object SjRuleStore {
    /** 本地订阅里所有自定义规则，按应用聚合 */
    suspend fun entries(): List<SjRuleEntry> = entriesOf(SubscriptionRepository.awaitSnapshot())

    fun entriesOf(snapshot: SubscriptionSnapshot): List<SjRuleEntry> {
        val subscription = snapshot.subscriptions[SubscriptionIds.LOCAL] ?: return emptyList()
        val result = mutableListOf<SjRuleEntry>()
        for (app in subscription.apps) {
            for (group in app.groups) {
                group.rules.forEachIndexed { index, rule ->
                    val spec = rule.lx ?: return@forEachIndexed
                    result +=
                        SjRuleEntry(
                            appId = app.id,
                            appName = app.name,
                            groupKey = group.key,
                            index = index,
                            spec = spec,
                        )
                }
            }
        }
        return result
    }

    /** 只取某个应用的规则，匹配时用不到，主要是给页面分组 */
    fun entriesByApp(snapshot: SubscriptionSnapshot): Map<String, List<SjRuleEntry>> =
        entriesOf(snapshot).groupBy { it.appId }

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

    /**
     * 新增或覆盖一条规则。
     *
     * [original] 非空表示这是"编辑"：先把旧的那条按 packageName + 指纹 找出来删掉，
     * 再按新的包名插进去。包名被改了也能正确搬运。
     */
    suspend fun upsert(spec: SjRuleSpec, original: SjRuleSpec? = null): List<String> {
        val errors = spec.validate()
        if (errors.isNotEmpty()) return errors
        val failure =
            runCatching {
                    withContext(Dispatchers.IO) {
                        SubscriptionRepository.update(SubscriptionIds.LOCAL) { current ->
                            val apps = current.apps.toMutableList()
                            // 1) 从旧位置移除
                            if (original != null) {
                                removeSpec(apps, original)
                            }
                            // 2) 找到目标应用，插入
                            val appIndex = apps.indexOfFirst { it.id == spec.packageName }
                            if (appIndex >= 0) {
                                val app = apps[appIndex]
                                val specs = collectSpecs(app) + spec
                                // 用户可能在本地订阅里手写过普通规则组，那些必须原样保留
                                val others = groupsWithoutLx(app)
                                apps[appIndex] =
                                    app.copy(
                                        groups =
                                            others +
                                                SjRuleCompiler.toRawGroup(
                                                    app.id,
                                                    app.name,
                                                    specs,
                                                ),
                                    )
                            } else {
                                apps +=
                                    RawSubscription.RawApp(
                                        id = spec.packageName,
                                        name = null,
                                        groups =
                                            listOf(
                                                SjRuleCompiler.toRawGroup(
                                                    spec.packageName,
                                                    null,
                                                    listOf(spec),
                                                ),
                                            ),
                                    )
                            }
                            current.copy(
                                // 包名被改过时，旧应用可能一条规则都不剩，顺手清掉
                                apps = apps.filter { it.groups.isNotEmpty() },
                                version = current.version + 1,
                            )
                        }
                    }
                }
                .exceptionOrNull()
        if (failure != null) return listOf(describe(failure))
        ensureLocalEnabled()
        return emptyList()
    }

    suspend fun remove(spec: SjRuleSpec): Boolean =
        runCatching {
                withContext(Dispatchers.IO) {
                    SubscriptionRepository.update(SubscriptionIds.LOCAL) { current ->
                        val apps = current.apps.toMutableList()
                        val removed = removeSpec(apps, spec)
                        if (!removed) return@update current
                        current.copy(
                            apps = apps.filter { it.groups.isNotEmpty() },
                            version = current.version + 1,
                        )
                    }
                }
            }
            .getOrDefault(false)

    /**
     * 只删除某个应用的一指规则（lx 规则），保留同应用下的手写规则组。
     * 一指与手写分属不同功能入口，删一指不应连带删掉 GKD 手写规则。
     */
    suspend fun removeAppFingerOnly(packageName: String): Boolean =
        withContext(Dispatchers.IO) {
            SubscriptionRepository.update(SubscriptionIds.LOCAL) { current ->
                val apps = current.apps.toMutableList()
                var changed = false
                val iterator = apps.listIterator()
                while (iterator.hasNext()) {
                    val app = iterator.next()
                    if (app.id != packageName) continue
                    val groups = app.groups.toMutableList()
                    val gIter = groups.listIterator()
                    while (gIter.hasNext()) {
                        val group = gIter.next()
                        val kept = group.rules.filter { it.lx == null }
                        if (kept.size != group.rules.size) {
                            changed = true
                            if (kept.isEmpty()) gIter.remove()
                            else gIter.set(group.copy(rules = kept))
                        }
                    }
                    if (groups.isEmpty()) iterator.remove()
                    else iterator.set(app.copy(groups = groups))
                }
                if (!changed) current
                else current.copy(apps = apps, version = current.version + 1)
            }
        }

    /** 整包清空（"删除该应用的全部自定义规则"） */
    suspend fun removeApp(packageName: String): Boolean =
        withContext(Dispatchers.IO) {
            SubscriptionRepository.update(SubscriptionIds.LOCAL) { current ->
                if (current.apps.none { it.id == packageName }) return@update current
                current.copy(
                    apps = current.apps.filter { it.id != packageName },
                    version = current.version + 1,
                )
            }
        }

    /**
     * 批量导入（JSON 数组）。返回成功写入的条数。
     *
     * 导入是**合并**而不是覆盖：同包名同指纹的规则会被替换，其余保留。
     * 这样用户反复导入同一份文件不会产生重复规则。
     */
    suspend fun import(specs: List<SjRuleSpec>): Int {
        if (specs.isEmpty()) return 0
        val valid = specs.filter { it.validate().isEmpty() }
        if (valid.isEmpty()) return 0
        val failure =
            runCatching {
                    withContext(Dispatchers.IO) {
                        SubscriptionRepository.update(SubscriptionIds.LOCAL) { current ->
                            val apps = current.apps.associateBy { it.id }.toMutableMap()
                            for (spec in valid) {
                                val existing = apps[spec.packageName]
                                val kept =
                                    (existing?.let { collectSpecs(it) } ?: emptyList())
                                        .filterNot { sameRule(it, spec) }
                                val merged = kept + spec
                                val base =
                                    existing ?: RawSubscription.RawApp(spec.packageName, null)
                                val others = groupsWithoutLx(base)
                                apps[spec.packageName] =
                                    base.copy(
                                        groups =
                                            others +
                                                SjRuleCompiler.toRawGroup(
                                                    spec.packageName,
                                                    existing?.name,
                                                    merged,
                                                ),
                                    )
                            }
                            current.copy(apps = apps.values.toList(), version = current.version + 1)
                        }
                    }
                }
                .exceptionOrNull()
        if (failure != null) return 0
        ensureLocalEnabled()
        return valid.size
    }

    /** 导出成 JSON 数组，交给用户保存或分享 */
    fun exportJson(entries: List<SjRuleEntry>): String =
        li.gkd.app.subscription.SubscriptionJson.toJson5String(entries.map { it.spec })

    /**
     * 解析导入文本。
     *
     * 接受三种写法，用户不用关心是哪种：
     *   · `[{...},{...}]`  数组（导出的原生格式）
     *   · `{...}`          单条
     *   · 外面包一层 `{"rules":[...]}` 的对象
     */
    fun parseJson(text: String): Result<List<SjRuleSpec>> =
        runCatching {
            val json = li.gkd.app.subscription.SubscriptionJson.json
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

    // ------------------------------------------------------------------ 内部

    /** 把异常翻译成一句人话，页面直接显示 */
    private fun describe(failure: Throwable): String {
        val message = failure.message?.takeIf { it.isNotBlank() }
        return "保存失败：${message ?: failure::class.simpleName ?: "未知错误"}"
    }

    /**
     * 确保「本地订阅」处于启用状态。
     *
     * SubsItem.enable 默认是 false：用户在 GKD 里手写规则时，必须自己去订阅页
     * 打开那个开关。但自定义规则是"保存即生效"的心智模型，让用户再去开一次
     * 订阅会显得规则坏了。这里替用户打开，且 confirmed=true 跳过"多订阅冲突"弹窗
     * —— 本地规则和线上订阅本来就不冲突。
     */
    private suspend fun ensureLocalEnabled() {
        runCatching {
            SubscriptionRepository.requestEnabled(SubscriptionIds.LOCAL, true, confirmed = true)
        }
    }

    private fun sameRule(a: SjRuleSpec, b: SjRuleSpec): Boolean =
        a.packageName == b.packageName &&
            a.activityName == b.activityName &&
            a.className == b.className &&
            a.text == b.text &&
            a.resId == b.resId &&
            a.contentDescription == b.contentDescription

    private fun collectSpecs(app: RawSubscription.RawApp): List<SjRuleSpec> =
        app.groups.flatMap { group -> group.rules.mapNotNull { it.lx } }

    /**
     * 摘掉组里的自定义规则，但**保留同组剩下的普通规则**。
     *
     * 原来是"整组丢弃"，只保住完全不含自定义规则的组。这意味着一件事：
     * 用户手改 JSON、把一条普通规则塞进「闪净一指」那个组，下次在闪净一指里
     * 编辑任意一条，那条普通规则就跟着组一起消失了，没有任何提示。
     *
     * 现在只剔除 lx 规则，其余原样留着 —— 规则 key 不变，preKeys /
     * actionMaximumKey 这类按 key 引用的字段也不受影响。
     *
     * 组描述是「闪净一指 · N 条 · 编辑请回闪净一指」，剔掉之后这个数字就不对了，
     * 一并清掉，让 UI 回退到只显示组名。
     */
    private fun groupsWithoutLx(app: RawSubscription.RawApp): List<RawSubscription.RawAppGroup> =
        app.groups.mapNotNull { group ->
            val kept = group.rules.filter { it.lx == null }
            when {
                kept.isEmpty() -> null
                kept.size == group.rules.size -> group
                else ->
                    group.copy(
                        rules = kept,
                        desc =
                            group.desc?.takeUnless {
                                it.startsWith(SjRuleCompiler.GROUP_DESC_PREFIX)
                            },
                    )
            }
        }

    /**
     * 从 apps 里摘掉一条规则，并重建它所在的组。
     *
     * 重建而不是原地删：组的 key 由包名决定，规则列表必须整体重排，
     * 否则 actionMaximumKey / preKeys 这类按 index 引用的字段会对不上。
     */
    private fun removeSpec(apps: MutableList<RawSubscription.RawApp>, spec: SjRuleSpec): Boolean {
        val appIndex = apps.indexOfFirst { it.id == spec.packageName }
        if (appIndex < 0) return false
        val app = apps[appIndex]
        val remaining =
            collectSpecs(app).toMutableList().also { list ->
                val hit = list.indexOfFirst { sameRule(it, spec) }
                if (hit >= 0) list.removeAt(hit)
            }
        if (remaining.size == collectSpecs(app).size) return false
        val others = groupsWithoutLx(app)
        apps[appIndex] =
            app.copy(
                groups =
                    if (remaining.isEmpty()) others
                    else others + SjRuleCompiler.toRawGroup(app.id, app.name, remaining),
            )
        return true
    }
}
