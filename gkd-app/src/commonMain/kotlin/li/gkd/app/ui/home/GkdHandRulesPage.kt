/*
 * 闪净 —— GKD 继承功能：手写规则管理页
 *
 * 手写规则组住在 GKD 本地订阅（id = -2）里，编辑走 GKD 规则组编辑器，
 * 匹配走 GKD selector 引擎 —— 全是上游 GKD 的东西。本页把这些入口集中到
 * 「GKD」聚合入口下，与闪净自有的「一词 / 一指」明确分开。
 *
 * 本页只做入口聚合与开关/删除，不改动 GKD 的订阅结构、编辑器与匹配实现。
 */
package li.gkd.app.ui.home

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.shanjing.ui.SjIcons
import app.shanjing.ui.SjSwitch
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import li.gkd.app.rule.RuleConfigIndex
import li.gkd.app.rule.RuleGroupConfigService
import li.gkd.app.rule.RuleSetting
import li.gkd.app.rule.RuleSwitchTarget
import li.gkd.app.rule.LocalHandGroups
import li.gkd.app.rule.LocalRuleGroup
import li.gkd.app.subscription.SubscriptionRepository
import li.gkd.app.ui.MainViewModel
import li.gkd.app.ui.navigation.UpsertRuleGroupRoute
import li.gkd.db.SubscriptionConfigSnapshot
import li.gkd.db.SubscriptionConfigStore
import li.gkd.db.SubscriptionIds

@Composable
fun GkdHandRulesPage() {
    val mainVm = MainViewModel.requireCurrent()
    val snapshot by SubscriptionRepository.snapshotFlow.collectAsStateWithLifecycle()
    val snap = snapshot.value
    val localGroups = remember(snap) { snap?.let(LocalHandGroups::localGroupsOf).orEmpty() }

    var input by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var sort by remember { mutableIntStateOf(0) }
    LaunchedEffect(input) {
        delay(180)
        query = input
    }

    val filtered =
        remember(localGroups, query, sort) {
            val q = query.trim()
            localGroups
                .filter { g ->
                    q.isEmpty() ||
                        g.name.contains(q, true) ||
                        g.appId.orEmpty().contains(q, true) ||
                        g.appName.orEmpty().contains(q, true)
                }
                .sortedWith(
                    if (sort == 0) {
                        compareBy<LocalRuleGroup> { it.appName.orEmpty() }.thenBy { it.name }
                    } else {
                        compareBy<LocalRuleGroup> { it.name }
                    }
                )
        }
    val appGroups = remember(filtered) { filtered.filter { it.appId != null } }
    val globalGroups = remember(filtered) { filtered.filter { it.appId == null } }

    // 手写组的开关状态：读一次配置快照，页内改完再重读。
    var configs by remember { mutableStateOf<SubscriptionConfigSnapshot?>(null) }
    LaunchedEffect(snap) {
        configs = runCatching { SubscriptionConfigStore.capture() }.getOrNull()
    }
    val configIndex = remember(configs) { configs?.let(::RuleConfigIndex) }
    val scope = rememberCoroutineScope()
    fun targetOf(g: LocalRuleGroup) =
        if (g.appId == null) {
            RuleSwitchTarget.GlobalGroup(SubscriptionIds.LOCAL, g.groupKey)
        } else {
            RuleSwitchTarget.AppGroup(SubscriptionIds.LOCAL, g.appId, g.groupKey)
        }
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

    var message by remember { mutableStateOf<String?>(null) }
    var pendingDelete by remember { mutableStateOf<LocalRuleGroup?>(null) }

    Box(Modifier.fillMaxSize()) {
        SjPage(
            title = "手写规则",
            onBack = mainVm.navigator::pop,
            subtitle = "GKD 本地规则组 · 走 GKD 引擎",
            // 内部用 LazyColumn 自己滚动；若沿用 SjPage 默认的 verticalScroll，
            // verticalScroll 会给出无限高约束，和 fillMaxSize 的 LazyColumn 冲突，
            // 一进页面就抛 "infinite height constraints" 直接闪退。
            scrollable = false,
        ) {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 48.dp),
            ) {
                item("head") {
                    SjNote(
                        "这里是从上游 GKD 继承的手写规则（本地订阅），编辑与匹配都走 GKD。" +
                            "闪净自有的「一词 / 一指」在首页「识别方式」里，与这里互不干扰。"
                    )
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
                                Text("搜索规则组 / 应用", fontSize = 13.sp, color = SjColor.Foot)
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                item("app-title") {
                    GkdSectionTitle("应用规则组 · ${appGroups.size}", top = 16)
                }
                item("app-list") {
                    SjGroup(null) {
                        when {
                            appGroups.isEmpty() -> SjNote("还没有手写的应用规则组。")
                            else ->
                                appGroups.forEachIndexed { index, group ->
                                    if (index > 0) SjDivider()
                                    HandGroupRow(
                                        group = group,
                                        checked = configIndex?.setting(targetOf(group)) != RuleSetting.Disabled,
                                        switchEnabled = configIndex != null,
                                        onToggle = { toggle(targetOf(group), it) },
                                        onLongClick = { pendingDelete = group },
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

                item("global-title") {
                    GkdSectionTitle("全局规则组 · ${globalGroups.size}", top = 16)
                }
                item("global-list") {
                    SjGroup(null) {
                        if (globalGroups.isEmpty()) {
                            SjNote("还没有手写的全局规则组。")
                        } else {
                            globalGroups.forEachIndexed { index, group ->
                                if (index > 0) SjDivider()
                                HandGroupRow(
                                    group = group,
                                    checked = configIndex?.setting(targetOf(group)) != RuleSetting.Disabled,
                                    switchEnabled = configIndex != null,
                                    onToggle = { toggle(targetOf(group), it) },
                                    onLongClick = { pendingDelete = group },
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

                item("add") {
                    SjGroup("新建") {
                        SjRow(
                            title = "新建应用规则",
                            value = "先选应用",
                            icon = SjIcons.Add,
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
                            icon = SjIcons.Add,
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

                item("note") {
                    SjNote(message ?: "长按规则组可删除；点进去用 GKD 编辑器修改。")
                }
            }
        }
    }

    val deleteTarget = pendingDelete
    if (deleteTarget != null) {
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("删除这个规则组？") },
            text = {
                Text(
                    "${deleteTarget.name}\n\n" +
                        "组里 ${deleteTarget.ruleCount} 条规则会一起删除，无法撤销。"
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDelete = null
                        scope.launch {
                            val ok =
                                LocalHandGroups.removeGroup(
                                    deleteTarget.appId,
                                    deleteTarget.groupKey,
                                )
                            message = if (ok) "已删除规则组" else "删除失败，规则组可能已不存在"
                        }
                    }
                ) { Text("删除", color = SjColor.Warn) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("取消") }
            },
        )
    }
}

/** 分区标题 */
@Composable
private fun GkdSectionTitle(text: String, top: Int = 16) {
    Text(
        text,
        fontSize = 12.sp,
        color = SjColor.TextSub,
        letterSpacing = 0.6.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier.padding(start = 6.dp, top = top.dp, bottom = 6.dp),
    )
}

/** 手写组行：组名 + 所属应用 + 开关 + 箭头（点行进 GKD 规则编辑器） */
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
                    append(group.appName?.takeIf { it.isNotBlank() } ?: "所有应用")
                    append(" · ${group.ruleCount} 条规则")
                },
                fontSize = 11.5.sp,
                color = SjColor.Foot,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        SjSwitch(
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
