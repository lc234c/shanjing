/*
 * 闪净 —— 基于 gkd-kit/gkd 修改 (GPL-3.0-only)
 *
 * 单个应用的全部规则，一页看完：订阅组、一指规则、手写规则组、作用于它的全局组。
 *
 * 上一版这页只有一指和手写，订阅规则要退回「订阅规则」总表里按应用找。三处各看一遍
 * 才拼得出一张账，所以这里把订阅也并进来：订阅组只做开关和跳转（内容仍回订阅里改），
 * 一指和手写点行就是编辑器。顶部一条模式带，说明这些规则现在到底跑不跑。
 */
package li.gkd.app.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import li.gkd.app.app.AppInfoRepository
import li.gkd.app.model.AppInfo
import li.gkd.app.rule.RuleConfigIndex
import li.gkd.app.rule.RuleGroupConfigService
import li.gkd.app.rule.RuleGroupPolicy
import li.gkd.app.rule.RuleGroupSummary
import li.gkd.app.rule.RuleSetting
import li.gkd.app.rule.RuleSwitchTarget
import li.gkd.app.rule.ruleGroupState
import li.gkd.app.settings.AppPolicies
import li.gkd.app.settings.AppPolicy
import li.gkd.app.settings.SettingsRepository
import li.gkd.app.sjrule.SjQuality
import li.gkd.app.sjrule.SjRuleCodec
import li.gkd.app.sjrule.SjRuleSpec
import app.shanjing.finger.SjFingerGroup
import app.shanjing.finger.SjFingerRuleGroup
import app.shanjing.finger.SjFingerStore
import li.gkd.app.sjrule.quality
import li.gkd.app.state.Loadable
import li.gkd.app.subscription.SubscriptionJson
import li.gkd.app.subscription.SubscriptionRepository
import li.gkd.app.subscription.SubscriptionSnapshot
import li.gkd.app.ui.MainViewModel
import app.shanjing.ui.SjSwitch
import app.shanjing.ui.SjIcons
import li.gkd.app.ui.navigation.SjAppRulesRoute
import li.gkd.app.ui.navigation.SjGroupEditorRoute
import li.gkd.app.ui.navigation.SjRuleEditorRoute
import li.gkd.app.ui.navigation.SjRuleGroupEditorRoute
import li.gkd.app.ui.navigation.SubsAppGroupListRoute
import li.gkd.app.ui.navigation.SubsGlobalGroupListRoute
import li.gkd.db.Db
import li.gkd.db.SubscriptionConfigSnapshot
import li.gkd.db.SubscriptionConfigStore

/**
 * 订阅里属于这个应用的一个规则组。
 *
 * [enabled] 用解析后的结果（订阅开关、应用排除、分类、组开关都算完），不是只看组自身；
 * [togglable] 单独标出来：订阅或应用被停用时，组开关是灰的 —— 这时候还能拨动，
 * 只会让用户以为「打开了」而实际没跑。
 */
private data class SubGroupRow(
    val subsId: Long,
    val subsName: String,
    val groupKey: Int,
    val groupName: String,
    val ruleCount: Int,
    val enabled: Boolean,
    val togglable: Boolean,
    val offReason: String?,
)

/** 作用于这个应用的全局组；开关是「本应用」的覆盖值 */
private data class GlobalGroupRow(
    val subsId: Long,
    val subsName: String,
    val groupKey: Int,
    val groupName: String,
    val ruleCount: Int,
    val enabled: Boolean,
)

@Composable
fun SjAppRulesPage(route: SjAppRulesRoute) {
    val mainVm = MainViewModel.requireCurrent()
    val appId = route.appId
    val isSubs = route.focus == li.gkd.app.ui.navigation.SjRulesFocus.SUBS
    val scope = rememberCoroutineScope()

    val snapshot by SubscriptionRepository.snapshotFlow.collectAsStateWithLifecycle()
    val catalogState by AppInfoRepository.state.collectAsStateWithLifecycle()
    val catalogSnapshot = catalogState.snapshot
    val catalog = remember(catalogSnapshot) { catalogSnapshot?.apps.orEmpty() }
    val systemAppIds = remember(catalogSnapshot) { catalogSnapshot?.systemApps.orEmpty() }
    val launcherAppId = catalogSnapshot?.launcherAppId.orEmpty()
    val hitRows by Db.actionLogDao.queryCountByApp().collectAsStateWithLifecycle(emptyList())
    val hits = remember(hitRows) { hitRows.associate { it.appId to it.count } }

    // 订阅组开关、应用排除这些配置直接订阅流：在别处改完回来，开关状态是新的。
    val groupState by ruleGroupState.collectAsStateWithLifecycle()
    val summary = groupState.value?.groups
    val configs by SubscriptionConfigStore.observe().collectAsStateWithLifecycle(initialValue = null)
    val configIndex = remember(configs) { configs?.let(::RuleConfigIndex) }

    val store by SettingsRepository.settings.collectAsStateWithLifecycle()
    val blockedApps by SettingsRepository.blockMatchAppList.collectAsStateWithLifecycle()

    val snap = snapshot.value
    val fingerData by SjFingerStore.state.collectAsStateWithLifecycle()
    val entries =
        remember(fingerData.rules, appId) {
            fingerData.rules.filter { it.packageName == appId }
        }
    // 关联任务组：按 packageName 过滤出作用于本应用的任务组（与一指总表同一份数据）
    val appGroups =
        remember(fingerData.groups, appId) {
            fingerData.groups.filter { it.packageName == appId }
        }
    // 1.8.0j 应用内指法分组：本应用的分组 + 按分组归类的指法
    val appRuleGroups =
        remember(fingerData.ruleGroups, appId) {
            fingerData.ruleGroups.filter { it.packageName == appId }
        }
    val ungroupedEntries =
        remember(entries, appRuleGroups) {
            val ids = appRuleGroups.map { it.id }.toSet()
            entries.filter { it.groupId.isEmpty() || it.groupId !in ids }
        }
    // 折叠状态：groupId -> 是否展开；未分组用特殊 key
    var expandedGroups by remember { mutableStateOf<Set<String>>(emptySet()) }
    var pendingDeleteGroup by remember { mutableStateOf<SjFingerRuleGroup?>(null) }
    val name = catalog[appId]?.name?.takeIf { it.isNotBlank() }
        ?: appId
    val hitsCount = hits[appId] ?: 0

    val policy = AppPolicies.of(store, blockedApps, appId)

    val subRows =
        remember(snap, summary, configIndex, appId) {
            buildSubRows(snap, summary, configIndex, appId)
        }
    val globalRows =
        remember(summary, configs, appId, catalog, launcherAppId, systemAppIds, blockedApps) {
            buildGlobalRows(
                summary = summary,
                configs = configs,
                appId = appId,
                appInfo = catalog[appId],
                launcherAppId = launcherAppId,
                systemAppIds = systemAppIds,
                blockedApp = appId in blockedApps,
            )
        }

    val subRuleCount = subRows.sumOf { it.ruleCount }
    val ruleTotal = subRuleCount + entries.size

    var pendingDelete by remember { mutableStateOf<SjRuleSpec?>(null) }
    var pendingDeleteAll by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    fun toggleSub(row: SubGroupRow, on: Boolean) {
        scope.launch {
            val result =
                runCatching {
                    RuleGroupConfigService.setSetting(
                        RuleSwitchTarget.AppGroup(row.subsId, appId, row.groupKey),
                        if (on) RuleSetting.Enabled else RuleSetting.Disabled,
                    )
                }.getOrNull()
            result?.failureMessage()?.let { message = it }
        }
    }

    fun toggleGlobal(row: GlobalGroupRow, on: Boolean) {
        scope.launch {
            val result =
                runCatching {
                    RuleGroupConfigService.setSetting(
                        RuleSwitchTarget.GlobalApp(row.subsId, row.groupKey, appId),
                        if (on) RuleSetting.Enabled else RuleSetting.Disabled,
                    )
                }.getOrNull()
            result?.failureMessage()?.let { message = it }
        }
    }

    SjPage(
        title = if (isSubs) "订阅规则" else "本地规则",
        onBack = mainVm.navigator::pop,
        subtitle =
            buildString {
                append(name)
                if (isSubs) {
                    if (subRows.isNotEmpty()) append(" · 订阅 ${subRows.size} 组")
                } else {
                    if (entries.isNotEmpty()) append(" · 指法 ${entries.size} 条")
                    if (appRuleGroups.isNotEmpty()) append(" · 分组 ${appRuleGroups.size}")
                    if (appGroups.isNotEmpty()) append(" · 任务组 ${appGroups.size}")
                }
                if (hitsCount > 0) append(" · 已跳过 $hitsCount 次")
            },
        scrollable = false,
    ) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 40.dp),
        ) {
            item("mode") {
                // 只读状态 + 跳转：模式只在应用策略页编辑，这里不再弹第二套四选。
                // 订阅页只显示订阅组，规则数也只算订阅的，不把本地的一指/自定义混进来。
                ModeStrip(policy = policy, ruleTotal = if (isSubs) subRuleCount else ruleTotal) {
                    mainVm.navigator.navigate(li.gkd.app.ui.navigation.PolicyRoute)
                }
            }

            if (isSubs) {
                item("subs-title") { SjSectionTitle("订阅规则 · ${subRows.size}", top = 16) }
                item("subs") {
                    SjGroup(null) {
                        if (subRows.isEmpty()) {
                            SjNote("这个应用的订阅规则是空的。订阅里新增的组会自动出现在这里。")
                        } else {
                            subRows.forEachIndexed { index, row ->
                                if (index > 0) SjDivider()
                                SubGroupRowItem(
                                    row = row,
                                    onToggle = { toggleSub(row, it) },
                                    onClick = {
                                        mainVm.navigator.navigate(
                                            SubsAppGroupListRoute(
                                                subsItemId = row.subsId,
                                                appId = appId,
                                                focusGroupKey = row.groupKey,
                                            )
                                        )
                                    },
                                )
                            }
                        }
                    }
                }
            }

            if (!isSubs) {
            item("lx-title") { SjSectionTitle("指法 · ${entries.size}", top = 16) }
            item("lx-list") {
                SjGroup(null) {
                    if (entries.isEmpty() && appRuleGroups.isEmpty()) {
                        SjNote("这个应用还没有指法。回首页点「指一下」就能补一条，或用下方「＋ 新建分组」归类管理。")
                    } else {
                        // 1.8.0j 应用内分组：每个分组一个折叠块，展开后列组内指法
                        appRuleGroups.forEachIndexed { gi, g ->
                            if (gi > 0) SjDivider(startIndent = 12)
                            val groupEntries = entries.filter { it.groupId == g.id }
                            val expanded = g.id in expandedGroups
                            RuleGroupHeaderRow(
                                group = g,
                                count = groupEntries.size,
                                expanded = expanded,
                                onToggleExpand = {
                                    expandedGroups =
                                        if (expanded) expandedGroups - g.id else expandedGroups + g.id
                                },
                                onToggleEnabled = { SjFingerStore.setRuleGroupEnabled(g.id, it) },
                                onEdit = {
                                    mainVm.navigator.navigate(
                                        SjRuleGroupEditorRoute(AppRuleGroupCodec.encode(g), appId)
                                    )
                                },
                                onDelete = { pendingDeleteGroup = g },
                            )
                            if (expanded) {
                                if (groupEntries.isEmpty()) {
                                    SjNote("这个分组还没有指法。编辑指法时把「所属分组」选到它即可归入。", warn = false)
                                } else {
                                    groupEntries.forEach { entry ->
                                        DetailRuleRow(
                                            spec = entry,
                                            onEdit = {
                                                mainVm.navigator.navigate(
                                                    SjRuleEditorRoute(SjRuleCodec.encode(entry))
                                                )
                                            },
                                        ) { pendingDelete = entry }
                                    }
                                }
                            }
                        }
                        // 未分组指法：单独一个折叠块
                        if (ungroupedEntries.isNotEmpty()) {
                            if (appRuleGroups.isNotEmpty()) SjDivider(startIndent = 12)
                            val ungroupedExpanded = UNGROUPED_KEY in expandedGroups
                            UngroupedHeaderRow(
                                count = ungroupedEntries.size,
                                expanded = ungroupedExpanded,
                                onToggleExpand = {
                                    expandedGroups =
                                        if (ungroupedExpanded) expandedGroups - UNGROUPED_KEY
                                        else expandedGroups + UNGROUPED_KEY
                                },
                            )
                            if (ungroupedExpanded) {
                                ungroupedEntries.forEach { entry ->
                                    DetailRuleRow(
                                        spec = entry,
                                        onEdit = {
                                            mainVm.navigator.navigate(
                                                SjRuleEditorRoute(SjRuleCodec.encode(entry))
                                            )
                                        },
                                    ) { pendingDelete = entry }
                                }
                            }
                        }
                    }
                    // 新建分组入口：始终在指法区底部
                    SjDivider(startIndent = 50)
                    SjRow(
                        title = "＋ 新建指法分组",
                        icon = SjIcons.Add,
                        accent = true,
                        chevron = true,
                    ) {
                        mainVm.navigator.navigate(SjRuleGroupEditorRoute("", appId))
                    }
                }
            }

            // 关联任务组：同一应用的任务组在这里同屏可见，点行进原编辑器，开关走原 store。
            // 与一指总表的「任务组」区是同一份数据的两个视角：这里看单个应用，总表看全局。
            if (appGroups.isNotEmpty()) {
                item("finger-group-title") {
                    SjSectionTitle("关联任务组 · ${appGroups.size}", top = 16)
                }
                item("finger-group-list") {
                    SjGroup(null) {
                        appGroups.forEachIndexed { index, g ->
                            if (index > 0) SjDivider(startIndent = 31)
                            AppFingerGroupRow(
                                group = g,
                                onOpen = {
                                    mainVm.navigator.navigate(
                                        SjGroupEditorRoute(encodeAppGroup(g))
                                    )
                                },
                                onToggle = { SjFingerStore.setGroupEnabled(g.id, it) },
                            )
                        }
                    }
                }
            }

            if (globalRows.isNotEmpty()) {
                item("global-title") { SjSectionTitle("全局规则组 · ${globalRows.size}", top = 16) }
                item("global-list") {
                    SjGroup(null) {
                        globalRows.forEachIndexed { index, row ->
                            if (index > 0) SjDivider()
                            GlobalGroupRowItem(
                                row = row,
                                onToggle = { toggleGlobal(row, it) },
                                onClick = {
                                    mainVm.navigator.navigate(
                                        SubsGlobalGroupListRoute(
                                            subsItemId = row.subsId,
                                            focusGroupKey = row.groupKey,
                                        )
                                    )
                                },
                            )
                        }
                    }
                }
                item("global-note") {
                    SjNote("全局组不归属单个应用，这里的开关只作用于 $name；点进去改它在所有应用上的生效范围。")
                }
            }

            if (entries.isNotEmpty()) {
                item("danger-title") { SjSectionTitle("操作", top = 16) }
                item("danger") {
                    SjGroup(null) {
                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .clickable { pendingDeleteAll = true }
                                    .padding(horizontal = 14.dp, vertical = 13.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "删除这个应用的指法",
                                fontSize = 14.sp,
                                color = SjColor.Warn,
                            )
                        }
                    }
                }
            }
            } // end if (!isSubs) 本地规则区

            item("note") {
                SjNote(
                    message
                        ?: if (snapshot is Loadable.Loading && (if (isSubs) subRuleCount else ruleTotal) == 0) {
                            "正在读取…"
                        } else if (isSubs) {
                            "这里只列订阅里这个应用的规则组，改内容请回订阅页；" +
                                "要改指法，请到「闪净一指」。"
                        } else {
                            "指法点行就是编辑器。"
                        }
                )
            }
        }
    }

    val deleteTarget = pendingDelete
    if (deleteTarget != null) {
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("删除这一指？") },
            text = {
                Text(
                    "${deleteTarget.remark?.takeIf { it.isNotBlank() } ?: deleteTarget.summary()}\n\n删除后立即生效，无法撤销。"
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDelete = null
                        SjFingerStore.remove(deleteTarget)
                        message = "已删除"
                    }
                ) { Text("删除", color = SjColor.Warn) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("取消") }
            },
        )
    }

    if (pendingDeleteAll) {
        AlertDialog(
            onDismissRequest = { pendingDeleteAll = false },
            title = { Text("删除 $name 的指法？") },
            text = {
                Text(
                    "${entries.size} 条指法会一起删除；手写规则组不受影响，无法撤销。"
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDeleteAll = false
                        SjFingerStore.removeApp(appId)
                        mainVm.navigator.pop()
                    }
                ) { Text("删除", color = SjColor.Warn) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteAll = false }) { Text("取消") }
            },
        )
    }

    // 1.8.0j 删除指法分组：组内指法退回未分组，不删除指法本身
    val deleteGroup = pendingDeleteGroup
    if (deleteGroup != null) {
        AlertDialog(
            onDismissRequest = { pendingDeleteGroup = null },
            title = { Text("删除分组「${deleteGroup.name}」？") },
            text = { Text("分组会删除，组内指法退回「未分组」，指法本身不删除。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDeleteGroup = null
                        SjFingerStore.removeRuleGroup(deleteGroup.id)
                        message = "已删除分组，组内指法已退回未分组"
                    }
                ) { Text("删除", color = SjColor.Warn) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteGroup = null }) { Text("取消") }
            },
        )
    }
}

/**
 * 顶部模式带。
 *
 * 只做提示和入口，不在这一页重复四选——模式在应用策略页已经有一套完整语义
 * （含跟随默认），这里点开的是同一套选择器，选完立刻回来。
 */
@Composable
private fun ModeStrip(policy: AppPolicy, ruleTotal: Int, onEdit: () -> Unit) {
    val blocked = ruleTotal > 0 && !policy.rulesOn
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 10.dp)
            .clip(shape)
            .background(if (blocked) Color(0xFFFDF4E6) else SjColor.Card)
            .border(1.dp, if (blocked) Color(0xFFF3E4CB) else SjColor.Line, shape)
            .clickable(onClick = onEdit)
            .padding(horizontal = 13.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                "当前模式：${policy.label}",
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (blocked) Color(0xFF8A5F22) else SjColor.TextMain,
                maxLines = 1,
            )
            Text(
                when {
                    ruleTotal == 0 -> "这个应用还没有规则"
                    blocked -> "下面 $ruleTotal 条规则不会运行"
                    else -> "下面 $ruleTotal 条规则会照常运行"
                },
                fontSize = 11.sp,
                color = if (blocked) Color(0xFFA8762F) else SjColor.Foot,
                maxLines = 1,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        Text(
            "改模式 ›",
            fontSize = 12.sp,
            color = SjColor.Green,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}

@Composable
private fun SubGroupRowItem(row: SubGroupRow, onToggle: (Boolean) -> Unit, onClick: () -> Unit) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(start = 14.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                row.groupName,
                fontSize = 14.5.sp,
                color = SjColor.TextMain,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                buildString {
                    append(row.subsName)
                    append(" · ")
                    append(row.ruleCount)
                    append(" 条")
                    row.offReason?.let {
                        append(" · ")
                        append(it)
                    }
                },
                fontSize = 11.sp,
                color = if (row.offReason != null) SjColor.Amber else SjColor.Foot,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 1.dp),
            )
        }
        SjSwitch(
            checked = row.enabled,
            onCheckedChange = onToggle,
            enabled = row.togglable,
            modifier = Modifier.padding(start = 8.dp),
            colors = sjSwitchColors(),
        )
        Text(
            "›",
            fontSize = 18.sp,
            color = SjColor.Foot,
            modifier = Modifier.padding(start = 4.dp),
        )
    }
}

@Composable
private fun GlobalGroupRowItem(row: GlobalGroupRow, onToggle: (Boolean) -> Unit, onClick: () -> Unit) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(start = 14.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                row.groupName,
                fontSize = 14.5.sp,
                color = SjColor.TextMain,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "${row.subsName} · ${row.ruleCount} 条 · 所有应用",
                fontSize = 11.sp,
                color = SjColor.Foot,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 1.dp),
            )
        }
        SjSwitch(
            checked = row.enabled,
            onCheckedChange = onToggle,
            modifier = Modifier.padding(start = 8.dp),
            colors = sjSwitchColors(),
        )
        Text(
            "›",
            fontSize = 18.sp,
            color = SjColor.Foot,
            modifier = Modifier.padding(start = 4.dp),
        )
    }
}

@Composable
private fun SjSectionTitle(text: String, top: Int = 16) {
    Text(
        text,
        fontSize = 12.sp,
        color = SjColor.TextSub,
        letterSpacing = 0.6.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier.padding(start = 6.dp, top = top.dp, bottom = 6.dp),
    )
}

/** 1.8.0j 未分组指法折叠块的稳定 key。 */
private const val UNGROUPED_KEY = "__ungrouped__"

/** 指法分组 → 编辑器路由的 JSON 编码（本文件独立命名，避免与分组编辑器同名冲突）。 */
private object AppRuleGroupCodec {
    fun encode(group: SjFingerRuleGroup): String =
        runCatching { SubscriptionJson.json.encodeToString(SjFingerRuleGroup.serializer(), group) }
            .getOrDefault("")
}

/**
 * 1.8.0j 应用内指法分组头行：展开箭头 + 组名角标 + 条数摘要 + 开关 + 编辑/删除。
 * 展开/收起点箭头区；开关只切分组启停（rules() 读取时过滤，引擎不动）；
 * 点名称进编辑器改组名；删除单独一个入口。
 */
@Composable
private fun RuleGroupHeaderRow(
    group: SjFingerRuleGroup,
    count: Int,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 10.dp, end = 10.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 展开/收起
        Text(
            if (expanded) "▾" else "▸",
            fontSize = 14.sp,
            color = SjColor.Green,
            modifier = Modifier.clickable { onToggleExpand() }.padding(end = 6.dp),
        )
        Box(
            Modifier
                .size(28.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(SjColor.IconBg),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                group.name.take(1).ifBlank { "组" },
                fontSize = 13.sp,
                color = SjColor.Green,
                fontWeight = FontWeight.Bold,
            )
        }
        Spacer(Modifier.width(9.dp))
        Column(
            Modifier
                .weight(1f)
                .clickable { onEdit() },
        ) {
            Text(
                group.name.ifBlank { "未命名分组" },
                fontSize = 14.sp,
                color = SjColor.TextMain,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                buildString {
                    append("$count 条")
                    if (!group.enabled) append(" · 已停用")
                },
                fontSize = 10.5.sp,
                color = if (group.enabled) SjColor.Foot else SjColor.Warn,
            )
        }
        SjSwitch(
            checked = group.enabled,
            onCheckedChange = onToggleEnabled,
            colors = sjSwitchColors(),
        )
        Text(
            "✕",
            fontSize = 13.sp,
            color = SjColor.Foot,
            modifier = Modifier.clickable { onDelete() }.padding(start = 8.dp),
        )
    }
}

/** 未分组指法折叠头行。 */
@Composable
private fun UngroupedHeaderRow(
    count: Int,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onToggleExpand() }
            .padding(start = 10.dp, end = 12.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(if (expanded) "▾" else "▸", fontSize = 14.sp, color = SjColor.Green, modifier = Modifier.padding(end = 6.dp))
        Box(
            Modifier
                .size(28.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(SjColor.IconBg),
            contentAlignment = Alignment.Center,
        ) {
            Text("未", fontSize = 13.sp, color = SjColor.Green, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.width(9.dp))
        Text("未分组", fontSize = 14.sp, color = SjColor.TextMain, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
        Text("$count 条", fontSize = 11.sp, color = SjColor.Foot)
    }
}

/** 任务组 → 编辑器路由的 JSON 编码（本文件独立命名，避免与一指总表的私有函数同名冲突）。 */
private fun encodeAppGroup(group: SjFingerGroup): String =
    runCatching { SubscriptionJson.json.encodeToString(SjFingerGroup.serializer(), group) }
        .getOrDefault("")

/**
 * 关联任务组一行：角标 + 名称 + 步骤/触发摘要 + 开关，整行进编辑器。
 * 与一指总表 GroupRowView 同款视觉；这里本就是单应用视角，副标题不再重复应用名。
 */
@Composable
private fun AppFingerGroupRow(
    group: SjFingerGroup,
    onOpen: () -> Unit,
    onToggle: (Boolean) -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable { onOpen() }
                .padding(start = 14.dp, end = 10.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(30.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(SjColor.Deep),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                group.name.take(1).ifBlank { "任" },
                fontSize = 14.sp,
                color = SjColor.Lime,
                fontWeight = FontWeight.Bold,
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                group.name.ifBlank { "未命名任务组" },
                fontSize = 14.sp,
                color = SjColor.TextMain,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val parts = mutableListOf<String>()
            parts += "${group.steps.size} 步"
            parts += group.triggerText
            if (!group.enabled) parts += "已停用"
            Text(
                parts.joinToString(" · "),
                fontSize = 10.5.sp,
                color = if (group.enabled) SjColor.Foot else SjColor.Warn,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        SjSwitch(
            checked = group.enabled,
            onCheckedChange = onToggle,
            modifier = Modifier.padding(start = 6.dp),
            colors = sjSwitchColors(),
        )
        Text("›", fontSize = 18.sp, color = SjColor.Foot, modifier = Modifier.padding(start = 2.dp))
    }
}

/** 一条指法：质量点 + 摘要 + 机制；整行进编辑器，右侧 ✕ 直接删 */
@Composable
private fun DetailRuleRow(
    spec: SjRuleSpec,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val quality = spec.quality
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable { onEdit() }
                .padding(start = 14.dp, end = 6.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(
                    when (quality) {
                        SjQuality.Strong -> SjColor.Green
                        SjQuality.Medium -> SjColor.Amber
                        SjQuality.Weak -> SjColor.Warn
                    }
                )
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            // 备注优先显示：备注是用户填给自己看的，没有备注才退回指纹摘要。
            Text(
                spec.remark?.takeIf { it.isNotBlank() } ?: spec.summary(),
                fontSize = 13.5.sp,
                color = SjColor.TextMain,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                buildString {
                    // 有备注时副标题补上指纹摘要，避免只剩备注看不到匹配了什么。
                    if (!spec.remark.isNullOrBlank()) {
                        append(spec.summary())
                        append(" · ")
                    }
                    append(spec.doTypeText)
                    append(" · ")
                    append(spec.mechanismText)
                    if (!spec.activityName.isNullOrBlank()) {
                        append(" · ")
                        append(spec.activityName.substringAfterLast('.'))
                    }
                    if (!spec.status) append(" · 已停用")
                    else if (quality == SjQuality.Weak) append(" · 只靠位置，改版会失效")
                },
                fontSize = 11.sp,
                color =
                    when {
                        !spec.status -> SjColor.Warn
                        quality == SjQuality.Weak -> SjColor.Warn
                        else -> SjColor.Foot
                    },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            "✎ 编辑",
            fontSize = 11.5.sp,
            color = SjColor.Green,
            modifier =
                Modifier
                    .padding(start = 6.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(SjColor.Green.copy(alpha = 0.10f))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
        )
        Text(
            "✕",
            fontSize = 13.sp,
            color = SjColor.Foot,
            modifier =
                Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onDelete() }
                    .padding(horizontal = 9.dp, vertical = 6.dp),
        )
    }
}

/**
 * 订阅里这个应用的组。
 *
 * 不按订阅过滤：停用的订阅也照样列出来，只是开关变灰并注明原因 —— 直接隐藏会让人
 * 以为规则丢了。数量口径和应用策略页的条数一致（包含停用订阅里的组）。
 */
private fun buildSubRows(
    snapshot: SubscriptionSnapshot?,
    summary: RuleGroupSummary?,
    configIndex: RuleConfigIndex?,
    appId: String,
): List<SubGroupRow> {
    val snap = snapshot ?: return emptyList()
    val resolved =
        summary?.appIdToAllGroups?.get(appId).orEmpty().associateBy {
            it.subsItem.id to it.group.key
        }
    return buildList {
        snap.subscriptions.values
            .asSequence()
            .filter { !it.isLocal }
            .sortedBy { it.id }
            .forEach { sub ->
                val app = sub.apps.firstOrNull { it.id == appId } ?: return@forEach
                val subsEnabled = configIndex?.subscriptionEnabled(sub.id) != false
                val appEnabled = configIndex?.appEnabled(sub.id, appId) != false
                app.groups.forEach { group ->
                    val hit = resolved[sub.id to group.key]
                    add(
                        SubGroupRow(
                            subsId = sub.id,
                            subsName = sub.name,
                            groupKey = group.key,
                            groupName = group.name,
                            ruleCount = group.rules.size,
                            enabled =
                                hit?.enable
                                    ?: ((group.enable ?: true) && subsEnabled && appEnabled),
                            togglable = subsEnabled && appEnabled,
                            offReason =
                                when {
                                    !subsEnabled -> "订阅已停用"
                                    !appEnabled -> "这个订阅里停用了此应用"
                                    else -> null
                                },
                        )
                    )
                }
            }
    }
}

/**
 * 作用于这个应用的全局组。
 *
 * 用 [RuleGroupPolicy.controlState] 判断，而不是自己拼 exclusion：它和引擎、和
 * 应用策略页的全局组计数走的是同一套规则（桌面 / 系统应用 / matchAnyApp 的默认关闭
 * 都在里面）。默认关闭且用户没单独开过的组不列出，否则每个应用都会拖出十几行
 * 本来就不适用的全局组。
 */
private fun buildGlobalRows(
    summary: RuleGroupSummary?,
    configs: SubscriptionConfigSnapshot?,
    appId: String,
    appInfo: AppInfo?,
    launcherAppId: String,
    systemAppIds: Set<String>,
    blockedApp: Boolean,
): List<GlobalGroupRow> {
    if (summary == null || configs == null) return emptyList()
    val index = RuleConfigIndex(configs)
    return summary.globalGroups.mapNotNull { resolved ->
        val state =
            RuleGroupPolicy.controlState(
                subscription = resolved.subscription,
                group = resolved.group,
                appId = appId,
                configs = configs,
                appInfo = appInfo,
                launcherAppId = launcherAppId,
                systemAppIds = systemAppIds,
                blockedApp = blockedApp,
                configIndex = index,
            )
        if (!state.configuredEnabled && state.setting == RuleSetting.FollowDefault) {
            return@mapNotNull null
        }
        GlobalGroupRow(
            subsId = resolved.subsItem.id,
            subsName = resolved.subscription.name,
            groupKey = resolved.group.key,
            groupName = resolved.group.name,
            ruleCount = resolved.group.rules.size,
            enabled = state.configuredEnabled,
        )
    }
}
