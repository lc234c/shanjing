/*
 * 闪净 —— 基于 gkd-kit/gkd 修改 (GPL-3.0-only)
 *
 * 本地规则总表。
 *
 * 一指采集的规则和手写的规则组都住在 GKD 的「本地订阅」（id = -2）里，
 * 之前分成「闪净一指」「本地规则」两页，同一个应用会出现在两个地方。
 * 现在合成一页：一行一个应用，副标题写清「一指 N 条 · 手写 N 组」，
 * 点进去才是规则本身。顶部三段（全部 / 一指 / 手写）只是同一份数据的三种切法。
 */
package li.gkd.app.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import li.gkd.app.app.AppInfoRepository
import li.gkd.app.network.LocalNetworkUrls
import li.gkd.app.sjrule.SjRuleStore
import li.gkd.app.sjrule.LocalRuleGroup
import li.gkd.app.sjrule.startFingerRulePicker
import li.gkd.app.model.AppInfo
import li.gkd.app.rule.RuleConfigIndex
import li.gkd.app.rule.RuleGroupConfigService
import li.gkd.app.rule.RuleSetting
import li.gkd.app.rule.RuleSwitchTarget
import li.gkd.app.state.Loadable
import li.gkd.app.subscription.SubscriptionRepository
import li.gkd.app.ui.MainViewModel
import li.gkd.app.ui.image.GkAppIcon
import li.gkd.app.ui.component.GkFilterIconButton
import li.gkd.app.ui.component.GkIcons
import li.gkd.app.ui.component.GkMenuGroupCard
import li.gkd.app.ui.component.GkMenuItemCheckbox
import li.gkd.app.ui.component.GkMenuItemRadioButton
import li.gkd.app.ui.component.GkSwitch
import li.gkd.app.ui.navigation.SjAppRulesRoute
import li.gkd.app.ui.navigation.SelectorToolboxRoute
import li.gkd.app.ui.navigation.SubsManageRoute
import li.gkd.app.ui.navigation.UpsertRuleGroupRoute
import li.gkd.app.util.ToastUtils
import li.gkd.db.Db
import li.gkd.db.SubscriptionConfigSnapshot
import li.gkd.db.SubscriptionConfigStore
import li.gkd.db.SubscriptionIds

/** 顶部三段：同一份数据的三种切法 */
private enum class SjTab(val label: String) {
    ALL("全部"),
    FINGER("一指"),
    HAND("手写"),
}

private enum class SjSort(val value: Int, val label: String) {
    HITS(0, "按跳过次数"),
    NAME(1, "按应用名"),
}

/** 一行应用：两条来源的条数都已经算好，行内不再查任何东西 */
private data class SjAppRow(
    val appId: String,
    val name: String,
    val fingerCount: Int,
    val groupCount: Int,
    val hits: Int,
)

@Composable
fun SjRuleListPage() {
    val mainVm = MainViewModel.requireCurrent()
    val snapshot by SubscriptionRepository.snapshotFlow.collectAsStateWithLifecycle()
    val catalogState by AppInfoRepository.state.collectAsStateWithLifecycle()
    val catalog = remember(catalogState) { catalogState.snapshot?.apps.orEmpty() }
    val hitRows by Db.actionLogDao.queryCountByApp().collectAsStateWithLifecycle(emptyList())
    val hits = remember(hitRows) { hitRows.associate { it.appId to it.count } }
    val subItems by Db.subsItemDao.query().collectAsStateWithLifecycle(emptyList())
    val remoteSubs = remember(subItems) { subItems.filterNot { SubscriptionIds.isLocal(it.id) } }
    val enabledSubs = remember(remoteSubs) { remoteSubs.count { it.enable } }

    val snap = snapshot.value
    val entries = remember(snap) { snap?.let(SjRuleStore::entriesOf).orEmpty() }
    val localGroups = remember(snap) { snap?.let(SjRuleStore::localGroupsOf).orEmpty() }
    val appGroups = remember(localGroups) { localGroups.filter { it.appId != null } }
    val globalGroups = remember(localGroups) { localGroups.filter { it.appId == null } }

    val fingerByApp = remember(entries) { entries.groupingBy { it.appId }.eachCount() }
    val grpByApp = remember(appGroups) { appGroups.groupingBy { it.appId!! }.eachCount() }
    val allAppIds = remember(fingerByApp, grpByApp) { (fingerByApp.keys + grpByApp.keys).distinct() }

    var tab by remember { mutableStateOf(SjTab.ALL) }
    var input by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var sort by remember { mutableIntStateOf(SjSort.HITS.value) }
    var onlyHand by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    LaunchedEffect(input) {
        delay(180)
        query = input
    }

    val appRows =
        remember(allAppIds, fingerByApp, grpByApp, catalog, hits, query, sort, onlyHand, entries, appGroups) {
            val q = query.trim()
            allAppIds
                .map { id ->
                    val name =
                        catalog[id]?.name?.takeIf { it.isNotBlank() }
                            ?: entries.firstOrNull { it.appId == id }?.appName
                            ?: appGroups.firstOrNull { it.appId == id }?.appName
                            ?: id
                    SjAppRow(
                        appId = id,
                        name = name,
                        fingerCount = fingerByApp[id] ?: 0,
                        groupCount = grpByApp[id] ?: 0,
                        hits = hits[id] ?: 0,
                    )
                }
                .filter { !onlyHand || it.groupCount > 0 }
                .filter {
                    q.isEmpty() || it.name.contains(q, true) || it.appId.contains(q, true)
                }
                .sortedWith(
                    if (sort == SjSort.HITS.value) {
                        compareByDescending<SjAppRow> { it.hits }.thenBy { it.name }
                    } else {
                        compareBy { it.name }
                    }
                )
        }

    // 「一指」tab 只留下真的有一指规则的应用；「全部」才把只有手写组的也列出来。
    val visibleApps =
        remember(appRows, tab) {
            if (tab == SjTab.FINGER) appRows.filter { it.fingerCount > 0 } else appRows
        }

    val handRows =
        remember(localGroups, catalog, hits, query, sort) {
            val q = query.trim()
            localGroups
                .filter { group ->
                    q.isEmpty() ||
                        group.name.contains(q, true) ||
                        group.appId.orEmpty().contains(q, true) ||
                        group.appName.orEmpty().contains(q, true) ||
                        (group.appId?.let { catalog[it]?.name }.orEmpty().contains(q, true))
                }
                .sortedWith(
                    if (sort == SjSort.HITS.value) {
                        compareByDescending<LocalRuleGroup> { g ->
                            hits[g.appId.orEmpty()] ?: 0
                        }.thenBy { it.appName.orEmpty() }.thenBy { it.name }
                    } else {
                        compareBy<LocalRuleGroup> { it.appName.orEmpty() }.thenBy { it.name }
                    }
                )
        }

    // 手写组的开关状态。这里只读一次配置快照，自己在页内改完再重读，
    // 不需要像订阅页那样订阅一整条配置流。
    var configs by remember { mutableStateOf<SubscriptionConfigSnapshot?>(null) }
    LaunchedEffect(snap) {
        configs = runCatching { SubscriptionConfigStore.capture() }.getOrNull()
    }
    val configIndex = remember(configs) { configs?.let(::RuleConfigIndex) }
    val scope = rememberCoroutineScope()
    val toggle: (RuleSwitchTarget, Boolean) -> Unit = { target, on ->
        scope.launch {
            runCatching {
                RuleGroupConfigService.setSetting(
                    target,
                    if (on) RuleSetting.Enabled else RuleSetting.Disabled,
                )
            }
            configs = runCatching { SubscriptionConfigStore.capture() }.getOrNull()
        }
    }

    val clipboard = LocalClipboardManager.current
    var message by remember { mutableStateOf<String?>(null) }
    var pendingDeleteGroup by remember { mutableStateOf<LocalRuleGroup?>(null) }
    var showImport by remember { mutableStateOf(false) }
    var importText by remember { mutableStateOf("") }

    Box(Modifier.fillMaxSize()) {
        SjPage(
            title = "闪净一指",
            onBack = mainVm.navigator::pop,
            subtitle = "订阅 + 本地规则 · 只在这台手机生效",
            scrollable = false,
        ) {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 96.dp),
            ) {
                item("source") {
                    SjGroup("订阅") {
                        SjRow(
                            title = "订阅规则",
                            value = when {
                                remoteSubs.isEmpty() -> "未添加"
                                enabledSubs < remoteSubs.size ->
                                    "${remoteSubs.size} 个 · 仅 $enabledSubs 启用"
                                else -> "${remoteSubs.size} 个"
                            },
                            icon = GkIcons.StackedDocuments,
                            accent = enabledSubs > 0,
                            chevron = true,
                            subtitle = "GKD 订阅 · 导入链接后自动更新",
                            subtitleAccent = "GKD 订阅",
                        ) { mainVm.navigator.navigate(SubsManageRoute) }
                    }
                }

                // 规则编写助手：给自定义规则减负的四件工具，产物可粘到自定义规则里。
                item("selector-toolbox") {
                    SjGroup("写规则更省事") {
                        SjRow(
                            title = "规则编写助手",
                            icon = GkIcons.Rule,
                            chevron = true,
                            subtitle = "节点树复制 · 拼装 · 试运行 · 模板",
                            subtitleAccent = "节点树复制",
                        ) { mainVm.navigator.navigate(SelectorToolboxRoute) }
                    }
                }

                // 订阅是独立入口，本地规则才是这一页的主体：
                // 一条淡线把两段切开，再用 14.5sp 的分区标题带住下面的分段、搜索和列表。
                item("local-head") {
                    Column(Modifier.fillMaxWidth()) {
                        Box(
                            Modifier
                                .padding(start = 6.dp, end = 6.dp, top = 18.dp)
                                .fillMaxWidth()
                                .height(1.5.dp)
                                .background(Color(0xFFD3DFCF)),
                        )
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(start = 6.dp, end = 6.dp, top = 17.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.Bottom,
                        ) {
                            Text(
                                "本地规则",
                                fontSize = 14.5.sp,
                                color = SjColor.TextMain,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 0.2.sp,
                            )
                            Spacer(Modifier.weight(1f))
                            Text(
                                "一指 ${entries.size} · 手写 ${localGroups.size}",
                                fontSize = 11.sp,
                                color = SjColor.Foot,
                                modifier = Modifier.padding(bottom = 1.dp),
                            )
                        }
                    }
                }

                item("tabs") {
                    SjSegmented(
                        current = tab,
                        counts =
                            mapOf(
                                SjTab.ALL to allAppIds.size,
                                SjTab.FINGER to entries.size,
                                SjTab.HAND to localGroups.size,
                            ),
                        modifier = Modifier.padding(top = 2.dp),
                    ) { tab = it }
                }

                item("search") {
                    Row(
                        Modifier.padding(top = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = input,
                            onValueChange = { input = it },
                            singleLine = true,
                            placeholder = {
                                Text(
                                    if (tab == SjTab.HAND) "搜索规则组" else "搜索应用",
                                    fontSize = 13.sp,
                                    color = SjColor.Foot,
                                )
                            },
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(4.dp))
                        Box {
                            GkFilterIconButton(
                                filtered = sort != SjSort.HITS.value || onlyHand,
                                onClick = { menuOpen = true },
                            )
                            DropdownMenu(
                                expanded = menuOpen,
                                onDismissRequest = { menuOpen = false },
                            ) {
                                GkMenuGroupCard(inTop = true, title = "排序") {
                                    SjSort.entries.forEach { option ->
                                        GkMenuItemRadioButton(
                                            text = option.label,
                                            selected = sort == option.value,
                                            onClick = {
                                                sort = option.value
                                                menuOpen = false
                                            },
                                        )
                                    }
                                }
                                GkMenuGroupCard(title = "筛选") {
                                    GkMenuItemCheckbox(
                                        text = "只看有手写组的应用",
                                        checked = onlyHand,
                                        onClick = { onlyHand = !onlyHand },
                                    )
                                }
                            }
                        }
                    }
                }

                if (tab == SjTab.HAND) {
                    item("hand-title") {
                        SjSectionTitle("规则组 · ${handRows.size}", top = 16)
                    }
                    item("hand-list") {
                        SjGroup(null) {
                            if (handRows.isEmpty()) {
                                SjNote("没有匹配的规则组。")
                            } else {
                                handRows.forEachIndexed { index, group ->
                                    if (index > 0) SjDivider()
                                    val target =
                                        if (group.appId == null) {
                                            RuleSwitchTarget.GlobalGroup(
                                                SubscriptionIds.LOCAL,
                                                group.groupKey,
                                            )
                                        } else {
                                            RuleSwitchTarget.AppGroup(
                                                SubscriptionIds.LOCAL,
                                                group.appId,
                                                group.groupKey,
                                            )
                                        }
                                    val checked =
                                        configIndex?.setting(target) != RuleSetting.Disabled
                                    SjGroupRow(
                                        group = group,
                                        checked = checked,
                                        switchEnabled = configIndex != null,
                                        onToggle = { toggle(target, it) },
                                        onLongClick = { pendingDeleteGroup = group },
                                        onClick = {
                                            mainVm.navigator.navigate(
                                                UpsertRuleGroupRoute(
                                                    subsId = SubscriptionIds.LOCAL,
                                                    groupKey = group.groupKey,
                                                    appId = group.appId,
                                                )
                                            )
                                        },
                                    )
                                }
                            }
                        }
                    }
                    item("hand-add") {
                        SjGroup("新建") {
                            SjRow(
                                title = "新建应用规则",
                                value = "先选应用",
                                icon = GkIcons.Add,
                                chevron = true,
                            ) {
                                mainVm.navigator.navigate(
                                    UpsertRuleGroupRoute(
                                        subsId = SubscriptionIds.LOCAL,
                                        appId = "",
                                        forward = true,
                                    )
                                )
                            }
                            SjDivider(startIndent = 50)
                            SjRow(
                                title = "新建全局规则",
                                value = "所有应用",
                                icon = GkIcons.Add,
                                chevron = true,
                            ) {
                                mainVm.navigator.navigate(
                                    UpsertRuleGroupRoute(
                                        subsId = SubscriptionIds.LOCAL,
                                        appId = null,
                                        forward = true,
                                    )
                                )
                            }
                        }
                    }
                } else {
                    item("apps-title") {
                        SjSectionTitle("应用 · ${visibleApps.size}", top = 16)
                    }
                    item("apps") {
                        SjGroup(null) {
                            when {
                                snapshot is Loadable.Loading && visibleApps.isEmpty() ->
                                    SjNote("正在读取本地规则…")
                                visibleApps.isEmpty() ->
                                    SjNote(
                                        if (onlyHand) "还没有应用带手写规则组。"
                                        else "还没有本地规则。点右下角 ＋ 指一下按钮，或从「手写」里新建规则组。"
                                    )
                                else ->
                                    visibleApps.forEachIndexed { index, row ->
                                        if (index > 0) SjDivider(startIndent = 52)
                                        SjAppRowView(
                                            row = row,
                                            catalog = catalog,
                                            onClick = {
                                                mainVm.navigator.navigate(
                                                    SjAppRulesRoute(row.appId)
                                                )
                                            },
                                        )
                                    }
                            }
                        }
                    }

                    if (tab == SjTab.ALL && globalGroups.isNotEmpty()) {
                        item("global-title") {
                            SjSectionTitle("全局手写组 · ${globalGroups.size}", top = 16)
                        }
                        item("global-list") {
                            SjGroup(null) {
                                globalGroups.forEachIndexed { index, group ->
                                    if (index > 0) SjDivider()
                                    val target =
                                        RuleSwitchTarget.GlobalGroup(
                                            SubscriptionIds.LOCAL,
                                            group.groupKey,
                                        )
                                    val checked =
                                        configIndex?.setting(target) != RuleSetting.Disabled
                                    SjGroupRow(
                                        group = group,
                                        checked = checked,
                                        switchEnabled = configIndex != null,
                                        onToggle = { toggle(target, it) },
                                        onLongClick = { pendingDeleteGroup = group },
                                        onClick = {
                                            mainVm.navigator.navigate(
                                                UpsertRuleGroupRoute(
                                                    subsId = SubscriptionIds.LOCAL,
                                                    groupKey = group.groupKey,
                                                    appId = null,
                                                )
                                            )
                                        },
                                    )
                                }
                            }
                        }
                    }

                    item("io") {
                        SjGroup("导入导出") {
                            SjRow(
                                title = "导入规则",
                                value = "粘贴 JSON 或订阅链接",
                                icon = GkIcons.ContentCopy,
                                chevron = true,
                                subtitle = "规则 JSON 存到本地；http 链接按 GKD 订阅导入",
                            ) { showImport = true }
                            SjDivider(startIndent = 50)
                            SjRow(
                                title = "导出全部",
                                value = if (entries.isEmpty()) "暂无可导出" else "${entries.size} 条",
                                icon = GkIcons.Share,
                                chevron = entries.isNotEmpty(),
                            ) {
                                if (entries.isNotEmpty()) {
                                    clipboard.setText(
                                        AnnotatedString(SjRuleStore.exportJson(entries))
                                    )
                                    message = "已复制 ${entries.size} 条规则到剪贴板"
                                }
                            }
                        }
                    }
                }

                item("note") {
                    Column(Modifier.padding(top = 12.dp)) {
                        SjNote(
                            if (message != null) {
                                message.orEmpty()
                            } else {
                                "一指、手写、订阅走同一套引擎；长按手写规则组可以删除。"
                            }
                        )
                    }
                }
            }
        }

        androidx.compose.material3.FloatingActionButton(
            onClick = {
                val reason = startFingerRulePicker()
                if (reason != null) ToastUtils.show(reason)
            },
            modifier =
                Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .padding(end = 20.dp, bottom = 24.dp),
            containerColor = SjColor.Lime,
            contentColor = SjColor.Deep,
            shape = CircleShape,
        ) {
            Text("＋", fontSize = 28.sp, color = Color.White)
        }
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

    if (showImport) {
        AlertDialog(
            onDismissRequest = { showImport = false },
            title = { Text("导入规则") },
            text = {
                Column {
                    Text(
                        "粘贴规则 JSON（数组或单条），或 GKD 订阅链接（http/https）。链接会交给订阅页导入。",
                        fontSize = 12.sp,
                        color = SjColor.TextSub,
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = importText,
                        onValueChange = { importText = it },
                        modifier = Modifier.fillMaxWidth().height(180.dp),
                        textStyle =
                            androidx.compose.material3.LocalTextStyle.current.copy(fontSize = 13.sp),
                        placeholder = { Text("[{\"packageName\":\"...\"}] 或 https://...", fontSize = 12.sp) },
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val text = importText.trim()
                        when {
                            text.isEmpty() -> message = "内容是空的"
                            // 一键导入分享链接：交给订阅页现成的导入流程（带预填链接）。
                            LocalNetworkUrls.isNetworkUrl(text) -> {
                                showImport = false
                                importText = ""
                                scope.launch { mainVm.subsLinkDialog.request(text) }
                            }
                            else -> {
                                val parse = SjRuleStore.parseJson(text)
                                val specs = parse.getOrNull()
                                if (specs == null) {
                                    message = "解析失败：${parse.exceptionOrNull()?.message ?: "格式不对"}"
                                } else {
                                    showImport = false
                                    importText = ""
                                    scope.launch {
                                        val count = SjRuleStore.import(specs)
                                        message = if (count > 0) "已导入 $count 条" else "没有可导入的有效规则"
                                    }
                                }
                            }
                        }
                    }
                ) { Text("导入") }
            },
            dismissButton = {
                TextButton(onClick = { showImport = false }) { Text("取消") }
            },
        )
    }
}

/** 三段控件：浅绿槽 + 白色滑块，选中项带条数 */
@Composable
private fun SjSegmented(
    current: SjTab,
    counts: Map<SjTab, Int>,
    modifier: Modifier = Modifier,
    onPick: (SjTab) -> Unit,
) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFFE7EEE5))
            .padding(3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SjTab.entries.forEach { item ->
            val selected = item == current
            Row(
                modifier =
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(9.dp))
                        .background(if (selected) SjColor.Card else Color.Transparent)
                        .clickable { onPick(item) }
                        .padding(vertical = 7.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    item.label,
                    fontSize = 12.5.sp,
                    color = if (selected) SjColor.TextMain else SjColor.TextSub,
                    fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                )
                Text(
                    " ${counts[item] ?: 0}",
                    fontSize = 11.sp,
                    color = if (selected) SjColor.LimeInk else SjColor.Foot,
                )
            }
        }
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

/** 应用行：图标 + 名称 + 两类规则的条数 + 右上角跳过次数 */
@Composable
private fun SjAppRowView(
    row: SjAppRow,
    catalog: Map<String, AppInfo>,
    onClick: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable { onClick() }
                .padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GkAppIcon(appId = row.appId, size = 30.dp, catalog = catalog)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                row.name,
                fontSize = 15.5.sp,
                color = SjColor.TextMain,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                buildString {
                    if (row.fingerCount > 0) append("一指 ${row.fingerCount} 条")
                    if (row.groupCount > 0) {
                        if (row.fingerCount > 0) append(" · ")
                        append("手写 ${row.groupCount} 组")
                    }
                    if (row.fingerCount == 0 && row.groupCount == 0) append("暂无规则")
                },
                fontSize = 12.sp,
                color = SjColor.Foot,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (row.hits > 0) {
            Text(
                row.hits.toString(),
                fontSize = 11.sp,
                color = SjColor.LimeInk,
                modifier =
                    Modifier
                        .padding(start = 6.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .background(Color(0xFFEDF7DC))
                        .padding(horizontal = 7.dp, vertical = 2.dp),
            )
        }
        Text(
            "›",
            fontSize = 18.sp,
            color = SjColor.Foot,
            modifier = Modifier.padding(start = 6.dp),
        )
    }
}

/** 手写组行：组名 + 所属应用 + 开关 + 箭头（点行进 GKD 规则编辑器） */
@Composable
private fun SjGroupRow(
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
                    append(group.appName?.takeIf { it.isNotBlank() } ?: "所有应用")
                    append(" · ${group.ruleCount} 条规则")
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
        )
        Text(
            "›",
            fontSize = 18.sp,
            color = SjColor.Foot,
            modifier = Modifier.padding(start = 4.dp),
        )
    }
}
