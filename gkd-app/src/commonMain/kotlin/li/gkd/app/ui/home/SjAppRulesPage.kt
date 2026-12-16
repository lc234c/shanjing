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
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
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
import li.gkd.app.sjrule.LocalRuleGroup
import li.gkd.app.sjrule.SjQuality
import li.gkd.app.sjrule.SjRuleCodec
import li.gkd.app.sjrule.SjRuleEntry
import li.gkd.app.sjrule.SjRuleStore
import li.gkd.app.sjrule.quality
import li.gkd.app.state.Loadable
import li.gkd.app.subscription.SubscriptionRepository
import li.gkd.app.subscription.SubscriptionSnapshot
import li.gkd.app.ui.MainViewModel
import li.gkd.app.ui.component.GkIcons
import li.gkd.app.ui.component.GkSwitch
import li.gkd.app.ui.navigation.SjAppRulesRoute
import li.gkd.app.ui.navigation.SjRuleEditorRoute
import li.gkd.app.ui.navigation.SubsAppGroupListRoute
import li.gkd.app.ui.navigation.SubsGlobalGroupListRoute
import li.gkd.app.ui.navigation.UpsertRuleGroupRoute
import li.gkd.db.Db
import li.gkd.db.SubscriptionConfigSnapshot
import li.gkd.db.SubscriptionConfigStore
import li.gkd.db.SubscriptionIds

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
    val entries =
        remember(snap, appId) {
            snap?.let(SjRuleStore::entriesOf).orEmpty().filter { it.appId == appId }
        }
    val groups =
        remember(snap, appId) {
            snap?.let(SjRuleStore::localGroupsOf).orEmpty().filter { it.appId == appId }
        }
    val name = catalog[appId]?.name?.takeIf { it.isNotBlank() }
        ?: entries.firstOrNull()?.appName
        ?: groups.firstOrNull()?.appName
        ?: appId
    val hitsCount = hits[appId] ?: 0

    val policy = AppPolicies.of(store, blockedApps, appId)
    val explicitPolicy = AppPolicies.isExplicit(store, blockedApps, appId)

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
    val handRuleCount = groups.sumOf { it.ruleCount }
    val ruleTotal = subRuleCount + entries.size + handRuleCount

    var modeSheet by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<SjRuleEntry?>(null) }
    var pendingDeleteAll by remember { mutableStateOf(false) }
    var pendingDeleteGroup by remember { mutableStateOf<LocalRuleGroup?>(null) }
    var message by remember { mutableStateOf<String?>(null) }

    fun applyPolicy(next: AppPolicy) {
        val (settings, nextBlocked) =
            AppPolicies.withPolicy(
                SettingsRepository.settings.value,
                SettingsRepository.blockMatchAppList.value,
                appId,
                next,
            )
        SettingsRepository.updateSettings { settings }
        scope.launch { SettingsRepository.saveBlockMatchAppList(nextBlocked) }
        modeSheet = false
    }

    fun resetPolicy() {
        val (settings, nextBlocked) =
            AppPolicies.withDefault(
                SettingsRepository.settings.value,
                SettingsRepository.blockMatchAppList.value,
                appId,
            )
        SettingsRepository.updateSettings { settings }
        scope.launch { SettingsRepository.saveBlockMatchAppList(nextBlocked) }
        modeSheet = false
    }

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
        title = "应用规则",
        onBack = mainVm.navigator::pop,
        subtitle =
            buildString {
                append(name)
                if (subRows.isNotEmpty()) append(" · 订阅 ${subRows.size} 组")
                if (entries.isNotEmpty()) append(" · 一指 ${entries.size} 条")
                if (groups.isNotEmpty()) append(" · 手写 ${groups.size} 组")
                if (hitsCount > 0) append(" · 已跳过 $hitsCount 次")
            },
        scrollable = false,
    ) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 40.dp),
        ) {
            item("mode") {
                ModeStrip(policy = policy, ruleTotal = ruleTotal) { modeSheet = true }
            }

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

            item("lx-title") { SjSectionTitle("一指规则 · ${entries.size}", top = 16) }
            item("lx-list") {
                SjGroup(null) {
                    if (entries.isEmpty()) {
                        SjNote("这个应用还没有一指规则。回首页点「指一下」就能补一条。")
                    } else {
                        entries.forEachIndexed { index, entry ->
                            if (index > 0) SjDivider(startIndent = 31)
                            DetailRuleRow(
                                entry = entry,
                                onEdit = {
                                    mainVm.navigator.navigate(
                                        SjRuleEditorRoute(SjRuleCodec.encode(entry.spec))
                                    )
                                },
                            ) { pendingDelete = entry }
                        }
                    }
                }
            }

            item("hand-title") { SjSectionTitle("手写规则组 · ${groups.size}", top = 16) }
            item("hand-list") {
                SjGroup(null) {
                    groups.forEachIndexed { index, group ->
                        if (index > 0) SjDivider()
                        val target =
                            RuleSwitchTarget.AppGroup(
                                SubscriptionIds.LOCAL,
                                appId,
                                group.groupKey,
                            )
                        val checked = configIndex?.setting(target) != RuleSetting.Disabled
                        HandGroupRow(
                            group = group,
                            checked = checked,
                            switchEnabled = configIndex != null,
                            onLongClick = { pendingDeleteGroup = group },
                            onToggle = { on ->
                                scope.launch {
                                    runCatching {
                                        RuleGroupConfigService.setSetting(
                                            target,
                                            if (on) RuleSetting.Enabled else RuleSetting.Disabled,
                                        )
                                    }
                                }
                            },
                            onClick = {
                                mainVm.navigator.navigate(
                                    UpsertRuleGroupRoute(
                                        subsId = SubscriptionIds.LOCAL,
                                        groupKey = group.groupKey,
                                        appId = appId,
                                    )
                                )
                            },
                        )
                    }
                    if (groups.isNotEmpty()) SjDivider()
                    SjRow(
                        title = "给这个应用加一个规则组",
                        icon = GkIcons.Add,
                        chevron = true,
                    ) {
                        mainVm.navigator.navigate(
                            UpsertRuleGroupRoute(
                                subsId = SubscriptionIds.LOCAL,
                                appId = appId,
                                forward = true,
                            )
                        )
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

            if (entries.isNotEmpty() || groups.isNotEmpty()) {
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
                                "删除这个应用的本地规则（一指 + 手写）",
                                fontSize = 14.sp,
                                color = SjColor.Warn,
                            )
                        }
                    }
                }
            }

            item("note") {
                SjNote(
                    message
                        ?: if (snapshot is Loadable.Loading && ruleTotal == 0) {
                            "正在读取…"
                        } else {
                            "订阅组只在这里做开关，规则内容回订阅里改；一指和手写点行就是编辑器。"
                        }
                )
            }
        }
    }

    if (modeSheet) {
        ModeSheet(
            appName = name,
            current = policy,
            allowReset = explicitPolicy,
            onDismiss = { modeSheet = false },
            onPick = ::applyPolicy,
            onReset = ::resetPolicy,
        )
    }

    val deleteTarget = pendingDelete
    if (deleteTarget != null) {
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("删除这一指？") },
            text = { Text("${deleteTarget.spec.summary()}\n\n删除后立即生效，无法撤销。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDelete = null
                        scope.launch {
                            val ok = SjRuleStore.remove(deleteTarget.spec)
                            message = if (ok) "已删除" else "删除失败，规则可能已不存在"
                        }
                    }
                ) { Text("删除", color = SjColor.Warn) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("取消") }
            },
        )
    }

    val deleteGroupTarget = pendingDeleteGroup
    if (deleteGroupTarget != null) {
        AlertDialog(
            onDismissRequest = { pendingDeleteGroup = null },
            title = { Text("删除这个规则组？") },
            text = {
                Text(
                    "${deleteGroupTarget.name}\n\n" +
                        "组里 ${deleteGroupTarget.ruleCount} 条规则会一起删除，无法撤销。"
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDeleteGroup = null
                        scope.launch {
                            val ok =
                                SjRuleStore.removeGroup(
                                    deleteGroupTarget.appId,
                                    deleteGroupTarget.groupKey,
                                )
                            message = if (ok) "已删除规则组" else "删除失败，规则组可能已不存在"
                        }
                    }
                ) { Text("删除", color = SjColor.Warn) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteGroup = null }) { Text("取消") }
            },
        )
    }

    if (pendingDeleteAll) {
        AlertDialog(
            onDismissRequest = { pendingDeleteAll = false },
            title = { Text("删除 $name 的全部本地规则？") },
            text = {
                Text(
                    "${entries.size} 条一指规则、${groups.size} 个手写规则组会一起删除，无法撤销。"
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDeleteAll = false
                        scope.launch {
                            val ok =
                                runCatching { SjRuleStore.removeApp(appId) }.getOrDefault(false)
                            if (ok) {
                                mainVm.navigator.pop()
                            } else {
                                message = "删除失败，这个应用可能已经没有本地规则"
                            }
                        }
                    }
                ) { Text("删除", color = SjColor.Warn) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteAll = false }) { Text("取消") }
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

/** 模式选择：和应用策略页的弹层同一套四选，选完就关，让顶部那条带立刻变色 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModeSheet(
    appName: String,
    current: AppPolicy,
    allowReset: Boolean,
    onDismiss: () -> Unit,
    onPick: (AppPolicy) -> Unit,
    onReset: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xFFFBFDFA),
        scrimColor = Color(0x570A1A12),
        dragHandle = {
            Box(
                Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .width(36.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(Color(0xFFD6E2D4)),
                )
            }
        },
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        appName,
                        fontSize = 17.sp,
                        color = SjColor.TextMain,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "这个应用走哪个引擎",
                        fontSize = 11.sp,
                        color = SjColor.Foot,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                if (allowReset) {
                    Text(
                        "恢复默认",
                        fontSize = 11.5.sp,
                        color = SjColor.Green,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.clickable(onClick = onReset),
                    )
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                AppPolicy.entries.forEach { option ->
                    SjModeChip(option.label, option == current) { onPick(option) }
                }
            }
            Text(
                "点一下立刻生效，规则本身的开关不受影响。",
                fontSize = 10.5.sp,
                color = Color(0xFFA3B2A7),
                modifier = Modifier.padding(start = 2.dp, top = 8.dp),
            )
        }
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
        GkSwitch(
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
        GkSwitch(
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

/** 一条一指规则：质量点 + 摘要 + 机制；整行进编辑器，右侧 ✕ 直接删 */
@Composable
private fun DetailRuleRow(
    entry: SjRuleEntry,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val spec = entry.spec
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
            Text(
                spec.summary(),
                fontSize = 13.5.sp,
                color = SjColor.TextMain,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                buildString {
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

@Composable
private fun HandGroupRow(
    group: LocalRuleGroup,
    checked: Boolean,
    switchEnabled: Boolean,
    onToggle: (Boolean) -> Unit,
    onLongClick: () -> Unit,
    onClick: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                .padding(start = 14.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                group.name,
                fontSize = 14.5.sp,
                color = SjColor.TextMain,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                buildString {
                    append("${group.ruleCount} 条规则")
                    group.desc?.takeIf { it.isNotBlank() }?.let {
                        append(" · ")
                        append(it)
                    }
                },
                fontSize = 11.5.sp,
                color = SjColor.Foot,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        GkSwitch(
            checked = checked,
            onCheckedChange = onToggle,
            enabled = switchEnabled,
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
