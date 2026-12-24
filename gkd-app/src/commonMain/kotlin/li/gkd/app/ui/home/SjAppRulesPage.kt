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
import androidx.compose.material3.OutlinedTextField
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
import li.gkd.app.settings.SettingsRepository
import li.gkd.app.sjrule.SjQuality
import li.gkd.app.sjrule.SjRuleCodec
import li.gkd.app.sjrule.SjRuleSpec
import li.gkd.app.sjrule.startFingerRulePicker
import app.shanjing.finger.SjFingerGroup
import app.shanjing.finger.SjFingerRuleGroup
import app.shanjing.finger.SjFingerStore
import app.shanjing.runtime.ShanjingToast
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
    // 折叠状态：groupId -> 是否展开（不归属分组的指法直接平铺，不参与折叠）
    var expandedGroups by remember { mutableStateOf<Set<String>>(emptySet()) }
    var pendingDeleteGroup by remember { mutableStateOf<SjFingerRuleGroup?>(null) }
    val name = catalog[appId]?.name?.takeIf { it.isNotBlank() }
        ?: appId
    val hitsCount = hits[appId] ?: 0

    // 与「应用策略」弹层同一套三路口径：关掉哪一路，只影响那一路的规则
    val keywordAllowed = AppPolicies.keywordChannelOn(store, blockedApps, appId)
    val rulesAllowed = AppPolicies.rulesOn(store, blockedApps, appId)
    val fingerAllowed = AppPolicies.fingerOn(store, appId)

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

    // 1.8.0q 多选：按勾选先后记录顺序，用于编任务组或批量移入指法分组；仅内存态
    var selecting by remember { mutableStateOf(false) }
    var selectedOrder by remember { mutableStateOf<List<SjRuleSpec>>(emptyList()) }
    var pendingMoveGroupId by remember { mutableStateOf<String?>(null) }
    var showBuildGroup by remember { mutableStateOf(false) }
    var showMoveDialog by remember { mutableStateOf(false) }
    var groupNameInput by remember { mutableStateOf("") }
    var disableSource by remember { mutableStateOf(true) }
    var buildErrors by remember { mutableStateOf<List<String>>(emptyList()) }

    fun exitSelecting() {
        selecting = false
        selectedOrder = emptyList()
        pendingMoveGroupId = null
    }

    fun startSelecting(targetGroupId: String? = null) {
        selecting = true
        selectedOrder = emptyList()
        pendingMoveGroupId = targetGroupId
    }

    fun pickFingerRule() {
        val reason = startFingerRulePicker()
        if (reason != null) ShanjingToast.show(reason)
    }

    fun applyMove(groupId: String) {
        val chosen = selectedOrder
        if (chosen.isEmpty()) return
        SjFingerStore.moveRulesToGroup(chosen, groupId)
        showMoveDialog = false
        exitSelecting()
        val targetName = appRuleGroups.firstOrNull { it.id == groupId }?.name
        message =
            if (groupId.isEmpty()) {
                "已把 ${chosen.size} 条指法移出分组，平铺显示（匹配行为不变）"
            } else {
                "已把 ${chosen.size} 条指法移入「${targetName ?: "指法分组"}」（只是归类，匹配行为不变）"
            }
    }

    fun toggleSelected(entry: SjRuleSpec) {
        val exists = selectedOrder.any { sameFingerSpec(it, entry) }
        selectedOrder =
            if (exists) selectedOrder.filterNot { sameFingerSpec(it, entry) }
            else selectedOrder + entry
    }

    fun moveSelected(index: Int, delta: Int) {
        val target = index + delta
        if (target !in selectedOrder.indices) return
        val list = selectedOrder.toMutableList()
        val item = list.removeAt(index)
        list.add(target, item)
        selectedOrder = list
    }

    fun openBuildDialog() {
        buildErrors = emptyList()
        disableSource = true
        groupNameInput = "$name · 任务组 ${appGroups.size + 1}"
        showBuildGroup = true
    }

    fun buildGroup(goEdit: Boolean) {
        val ordered = selectedOrder
        if (ordered.size < 2) {
            buildErrors = listOf("至少勾选 2 条指法才能编成任务组")
            return
        }
        val group =
            SjFingerGroup(
                name = groupNameInput.trim().ifBlank { "$name · 任务组 ${appGroups.size + 1}" },
                packageName = appId,
                steps = ordered,
            )
        val errors = SjFingerStore.createGroupFromRules(group, disableSource, ordered)
        if (errors.isNotEmpty()) {
            buildErrors = errors
            return
        }
        showBuildGroup = false
        exitSelecting()
        message =
            "已编成任务组「${group.name}」（${ordered.size} 步）" +
                (if (disableSource) "，原指法已停用" else "") +
                "；可在下方「关联任务组」微调触发与延迟"
        if (goEdit) {
            val created = SjFingerStore.groups().firstOrNull { it.name == group.name && it.packageName == appId }
            if (created != null) {
                mainVm.navigator.navigate(SjGroupEditorRoute(encodeAppGroup(created)))
            }
        }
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
        title = name,
        onBack = mainVm.navigator::pop,
        subtitle =
            buildString {
                if (isSubs) {
                    if (subRows.isNotEmpty()) append("订阅 ${subRows.size} 组")
                } else {
                    if (entries.isNotEmpty()) append("指法 ${entries.size} 条")
                    if (appRuleGroups.isNotEmpty()) {
                        if (isNotEmpty()) append(" · ")
                        append("分组 ${appRuleGroups.size}")
                    }
                    if (appGroups.isNotEmpty()) {
                        if (isNotEmpty()) append(" · ")
                        append("任务组 ${appGroups.size}")
                    }
                }
                if (hitsCount > 0) {
                    if (isNotEmpty()) append(" · ")
                    append("已跳过 $hitsCount 次")
                }
            }.takeIf { it.isNotEmpty() },
        scrollable = false,
    ) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 40.dp),
        ) {
            item("mode") {
                // 只读状态 + 跳转：三路开关只在应用策略页编辑，这里不再弹第二套选择器。
                // 订阅页只看订阅组，本地页只看指法与任务组，提示语按各自对应的那一路写实。
                ModeStrip(
                    isSubs = isSubs,
                    subRuleCount = subRuleCount,
                    fingerCount = entries.size,
                    keywordAllowed = keywordAllowed,
                    rulesAllowed = rulesAllowed,
                    fingerAllowed = fingerAllowed,
                ) {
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
            item("lx-title") {
                SjSectionTitle(
                    if (selecting) "选择指法 · 已选 ${selectedOrder.size}" else "指法 · ${entries.size}",
                    top = 16,
                )
            }
            if (selecting) {
                item("lx-select-bar") {
                    SjGroup(null) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                if (pendingMoveGroupId != null) {
                                    "为分组「${appRuleGroups.firstOrNull { it.id == pendingMoveGroupId }?.name ?: "指法分组"}」勾选指法"
                                } else {
                                    "勾选后可编成任务组，或移入指法分组"
                                },
                                fontSize = 11.5.sp,
                                color = SjColor.Foot,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                "全选",
                                fontSize = 12.sp,
                                color = SjColor.Green,
                                modifier = Modifier.clickable { selectedOrder = entries.toList() }
                                    .padding(horizontal = 6.dp),
                            )
                            Text(
                                "取消",
                                fontSize = 12.sp,
                                color = SjColor.Foot,
                                modifier = Modifier.clickable { exitSelecting() }
                                    .padding(horizontal = 6.dp),
                            )
                        }
                    }
                }
            }
            item("lx-list") {
                SjGroup(null) {
                    if (entries.isEmpty() && appRuleGroups.isEmpty()) {
                        SjNote("这个应用还没有指法。点下方「＋ 新建指法」切到目标应用指一下屏幕就能补一条，也可用「＋ 新建指法分组」归类管理。")
                    } else {
                        // 1.8.0j 应用内分组：每个分组一个折叠块，展开后列组内指法
                        // 1.8.0q 多选态下强制展开，避免组内指法看不到
                        appRuleGroups.forEachIndexed { gi, g ->
                            if (gi > 0) SjDivider(startIndent = 12)
                            val groupEntries = entries.filter { it.groupId == g.id }
                            val expanded = selecting || g.id in expandedGroups
                            RuleGroupHeaderRow(
                                group = g,
                                count = groupEntries.size,
                                expanded = expanded,
                                selecting = selecting,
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
                                    SjRow(
                                        title = "＋ 勾选指法移入本组",
                                        subtitle = "从本应用的指法中勾选后一次移入",
                                        icon = SjIcons.Add,
                                        accent = true,
                                        chevron = true,
                                    ) { startSelecting(g.id) }
                                } else {
                                    groupEntries.forEach { entry ->
                                        DetailRuleRow(
                                            spec = entry,
                                            selecting = selecting,
                                            selectedIndex =
                                                selectedOrder.indexOfFirst { sameFingerSpec(it, entry) },
                                            onToggleSelect = { toggleSelected(entry) },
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
                        // 1.8.0q：不归属分组的指法直接平铺，不再多一层折叠头
                        if (ungroupedEntries.isNotEmpty()) {
                            if (appRuleGroups.isNotEmpty()) SjDivider(startIndent = 12)
                            ungroupedEntries.forEach { entry ->
                                DetailRuleRow(
                                    spec = entry,
                                    selecting = selecting,
                                    selectedIndex =
                                        selectedOrder.indexOfFirst { sameFingerSpec(it, entry) },
                                    onToggleSelect = { toggleSelected(entry) },
                                    onEdit = {
                                        mainVm.navigator.navigate(
                                            SjRuleEditorRoute(SjRuleCodec.encode(entry))
                                        )
                                    },
                                ) { pendingDelete = entry }
                            }
                        }
                    }
                    // 1.8.0q 多选入口 / 多选态确认条：编成任务组 或 移入指法分组
                    SjDivider(startIndent = 50)
                    if (selecting) {
                        val targetGroup = appRuleGroups.firstOrNull { it.id == pendingMoveGroupId }
                        val canMove =
                            selectedOrder.isNotEmpty() &&
                                (pendingMoveGroupId != null || appRuleGroups.isNotEmpty())
                        SjRow(
                            title =
                                if (targetGroup != null) "移入「${targetGroup.name}」（${selectedOrder.size}）"
                                else "移入指法分组（${selectedOrder.size}）",
                            subtitle =
                                when {
                                    selectedOrder.isEmpty() -> "至少勾选 1 条指法"
                                    pendingMoveGroupId == null && appRuleGroups.isEmpty() ->
                                        "还没有指法分组，取消多选后先点「＋ 新建指法分组」"
                                    else -> "只是归类，不改变指法的匹配行为"
                                },
                            icon = SjIcons.Add,
                            accent = canMove,
                            chevron = canMove,
                        ) {
                            if (canMove) {
                                val target = pendingMoveGroupId
                                if (target != null) applyMove(target) else showMoveDialog = true
                            }
                        }
                        SjDivider(startIndent = 50)
                        SjRow(
                            title = "编成任务组（${selectedOrder.size}）",
                            subtitle =
                                if (selectedOrder.size < 2) "至少勾选 2 条指法才能编成任务组"
                                else "按勾选顺序串成任务组，确认时可再调序",
                            icon = SjIcons.Add,
                            accent = selectedOrder.size >= 2,
                            chevron = selectedOrder.size >= 2,
                        ) {
                            if (selectedOrder.size >= 2) openBuildDialog()
                        }
                        SjDivider(startIndent = 50)
                        SjRow(
                            title = "取消多选",
                            subtitle = "退出多选，不改动任何指法",
                        ) { exitSelecting() }
                    } else {
                        SjRow(
                            title = "＋ 新建指法",
                            subtitle = "切到目标应用指一下屏幕自动采集",
                            icon = SjIcons.Add,
                            accent = true,
                            chevron = true,
                        ) { pickFingerRule() }
                        SjDivider(startIndent = 50)
                        SjRow(
                            title = "☑ 多选指法",
                            subtitle =
                                if (entries.isEmpty()) "还没有指法可选择"
                                else "勾选后可编成任务组，或移入指法分组",
                            icon = SjIcons.Add,
                            accent = entries.isNotEmpty(),
                            chevron = entries.isNotEmpty(),
                        ) {
                            if (entries.isNotEmpty()) startSelecting()
                        }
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
            title = { Text("删除这条指法？") },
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

    // 1.8.0j 删除指法分组：组内指法不再归属分组、直接平铺，不删除指法本身
    val deleteGroup = pendingDeleteGroup
    if (deleteGroup != null) {
        AlertDialog(
            onDismissRequest = { pendingDeleteGroup = null },
            title = { Text("删除分组「${deleteGroup.name}」？") },
            text = { Text("分组会删除，组内指法不再归属任何分组、直接平铺显示，指法本身不删除。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDeleteGroup = null
                        SjFingerStore.removeRuleGroup(deleteGroup.id)
                        message = "已删除分组，组内指法已平铺显示"
                    }
                ) { Text("删除", color = SjColor.Warn) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteGroup = null }) { Text("取消") }
            },
        )
    }

    // 1.8.0q 多选编成任务组：可改名、调序、决定是否同时停用原指法
    if (showBuildGroup) {
        AlertDialog(
            onDismissRequest = { showBuildGroup = false },
            title = { Text("编成任务组") },
            text = {
                Column {
                    Text("组名", fontSize = 12.sp, color = SjColor.TextSub)
                    OutlinedTextField(
                        value = groupNameInput,
                        onValueChange = { groupNameInput = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "步骤顺序（${selectedOrder.size} 步）",
                        fontSize = 12.sp,
                        color = SjColor.TextSub,
                    )
                    selectedOrder.forEachIndexed { index, step ->
                        Row(
                            Modifier.fillMaxWidth().padding(top = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "${index + 1}. ${step.remark?.takeIf { it.isNotBlank() } ?: step.summary()}",
                                fontSize = 12.sp,
                                color = SjColor.TextMain,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                "↑",
                                fontSize = 13.sp,
                                color = if (index > 0) SjColor.Green else SjColor.Foot,
                                modifier =
                                    Modifier
                                        .clickable { moveSelected(index, -1) }
                                        .padding(horizontal = 6.dp),
                            )
                            Text(
                                "↓",
                                fontSize = 13.sp,
                                color =
                                    if (index < selectedOrder.lastIndex) SjColor.Green
                                    else SjColor.Foot,
                                modifier =
                                    Modifier
                                        .clickable { moveSelected(index, 1) }
                                        .padding(horizontal = 6.dp),
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { disableSource = !disableSource },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            if (disableSource) "☑" else "☐",
                            fontSize = 14.sp,
                            color = SjColor.Green,
                            modifier = Modifier.padding(end = 6.dp),
                        )
                        Text(
                            "同时停用原指法（只是停用、不删除，可随时开回；避免同一个按钮被两路各点一次）",
                            fontSize = 11.5.sp,
                            color = SjColor.TextSub,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    SjNote(
                        "任务组的每一步是原指法的副本；原指法的生效机制、次数上限、动作间隔、命中延迟不会带入，" +
                            "步骤间隔与超时按任务组设置。",
                    )
                    if (buildErrors.isNotEmpty()) {
                        SjNote(buildErrors.joinToString("；"), warn = true)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { buildGroup(false) }) { Text("编成任务组") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { buildGroup(true) }) { Text("编成并微调") }
                    TextButton(onClick = { showBuildGroup = false }) { Text("取消") }
                }
            },
        )
    }

    // 1.8.0q 多选移入指法分组：选目标分组，或移出分组（平铺显示）
    if (showMoveDialog) {
        AlertDialog(
            onDismissRequest = { showMoveDialog = false },
            title = { Text("移入指法分组（${selectedOrder.size} 条）") },
            text = {
                Column {
                    SjNote("只改变归类，不改变指法的匹配行为；关闭某个分组会让组内指法暂时不参与匹配。")
                    LazyColumn(Modifier.height(260.dp)) {
                        items(appRuleGroups.size) { i ->
                            val g = appRuleGroups[i]
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable { applyMove(g.id) }
                                    .padding(vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    g.name + if (g.enabled) "" else "（已关闭）",
                                    fontSize = 14.sp,
                                    color = SjColor.TextMain,
                                    modifier = Modifier.weight(1f),
                                )
                                Text("›", fontSize = 14.sp, color = SjColor.Green)
                            }
                        }
                        item {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable { applyMove("") }
                                    .padding(vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "不归入分组（平铺显示）",
                                    fontSize = 14.sp,
                                    color = SjColor.TextMain,
                                    modifier = Modifier.weight(1f),
                                )
                                Text("›", fontSize = 14.sp, color = SjColor.Green)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showMoveDialog = false }) { Text("取消") }
            },
        )
    }
}

/**
 * 顶部三路状态带。
 *
 * 只做提示和入口，不在这一页重复拨开关——三路开关在应用策略页统一编辑。
 * 文案按当前 focus 对应的那一路写实：订阅页说订阅规则，本地页说指法与任务组，
 * 不把「下面 N 条规则」这种本页看不到的账算给用户，也不因关掉 GKD 路就误伤明鉴。
 */
@Composable
private fun ModeStrip(
    isSubs: Boolean,
    subRuleCount: Int,
    fingerCount: Int,
    keywordAllowed: Boolean,
    rulesAllowed: Boolean,
    fingerAllowed: Boolean,
    onEdit: () -> Unit,
) {
    val subOff = subRuleCount > 0 && !rulesAllowed
    val fingerOff = fingerCount > 0 && !fingerAllowed
    val blocked = if (isSubs) subOff else subOff || fingerOff
    val channelLine =
        "词捕${if (keywordAllowed) "开" else "关"} · 明鉴${if (fingerAllowed) "开" else "关"} · GKD${if (rulesAllowed) "开" else "关"}"
    val detailLine =
        if (isSubs) {
            when {
                subRuleCount == 0 -> "这个应用还没有订阅规则"
                !rulesAllowed -> "这 $subRuleCount 条订阅规则不会运行（GKD 路已关）"
                else -> "这 $subRuleCount 条订阅规则会照常运行"
            }
        } else {
            when {
                subOff && fingerOff ->
                    "$subRuleCount 条订阅规则不参与；$fingerCount 条指法未生效（明鉴路已关）"
                subOff -> "$subRuleCount 条订阅规则不会参与本应用；指法与任务组独立，不受影响"
                fingerOff -> "$fingerCount 条指法未生效（明鉴路已关）；订阅规则与任务组不受影响"
                subRuleCount > 0 -> "$subRuleCount 条订阅规则照常参与本应用；指法与任务组独立"
                fingerCount > 0 -> "$fingerCount 条指法由明鉴独立控制"
                else -> "这个应用还没有规则"
            }
        }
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
                channelLine,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (blocked) Color(0xFF8A5F22) else SjColor.TextMain,
                maxLines = 1,
            )
            Text(
                detailLine,
                fontSize = 11.sp,
                color = if (blocked) Color(0xFFA8762F) else SjColor.Foot,
                maxLines = 2,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        Text(
            "去应用策略 ›",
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
    selecting: Boolean = false,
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
        // 展开/收起（多选态始终展开，避免组内指法看不到）
        Text(
            if (expanded) "▾" else "▸",
            fontSize = 14.sp,
            color = SjColor.Green,
            modifier =
                Modifier
                    .then(if (selecting) Modifier else Modifier.clickable { onToggleExpand() })
                    .padding(end = 6.dp),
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
                .then(if (selecting) Modifier else Modifier.clickable { onEdit() }),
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
        if (!selecting) {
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

/** 一条指法：质量点 + 摘要 + 机制；整行进编辑器，右侧 ✕ 直接删；多选态改勾选并显示步骤序号 */
@Composable
private fun DetailRuleRow(
    spec: SjRuleSpec,
    selecting: Boolean = false,
    selectedIndex: Int = -1,
    onToggleSelect: () -> Unit = {},
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val quality = spec.quality
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable { if (selecting) onToggleSelect() else onEdit() }
                .padding(start = 14.dp, end = 6.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selecting) {
            Box(
                Modifier
                    .size(22.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(
                        if (selectedIndex >= 0) SjColor.Green.copy(alpha = 0.14f) else SjColor.IconBg
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (selectedIndex >= 0) "${selectedIndex + 1}" else "☐",
                    fontSize = 11.sp,
                    color = if (selectedIndex >= 0) SjColor.Green else SjColor.Foot,
                    fontWeight = FontWeight.Bold,
                )
            }
        } else {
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
        }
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
        if (!selecting) {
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
}

/** 与 SjFingerStore.sameRule 同一判据：六项身份字段全等视为同一条指法。 */
private fun sameFingerSpec(a: SjRuleSpec, b: SjRuleSpec): Boolean =
    a.packageName == b.packageName &&
        a.activityName == b.activityName &&
        a.className == b.className &&
        a.text == b.text &&
        a.resId == b.resId &&
        a.contentDescription == b.contentDescription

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
