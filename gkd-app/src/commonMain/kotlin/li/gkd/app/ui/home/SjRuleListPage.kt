/*
 * 闪净 —— 基于 gkd-kit/gkd 修改 (GPL-3.0-only)
 *
 * 闪净一指：一指采集的规则总表（按应用合并）。
 *
 * 1.7.6 起一指规则住在自有文件 shanjing-finger.json（SjFingerStore），
 * 匹配走自有 SjMatcher + 自有运行时，编辑走自有编辑器，完全独立。
 * 本页只展示指法与任务组，不含其他引擎的内容。
 *
 * 1.8.0d 起本页外壳与「闪净一词」同构：SjPage 默认滚动 + SjGroup 分段 +
 * SjRow/SjSwitchRow，去掉悬浮 FAB，改为列表内「＋ 新建指法」入口。
 * 副标题统一为「明鉴引擎 · 指法与任务组」。引擎 / 数据 / 触发逻辑一律不动。
 * 1.8.0e 起导入仅接受指法 JSON（去掉订阅链接分支），排查组移到页面最下。
 * 1.8.0i 起一指侧「规则」全套改称「指法」，「规则」二字只留给 GKD。
 * 1.8.0k 起隐藏顶部「任务组」总览区块，任务组的查看/启停/编辑统一收进应用详情页；
 * 两个新建入口（新建指法 / 新建任务组）在指法区块底部紧挨排列。
 */
package li.gkd.app.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import app.shanjing.runtime.ShanjingToast
import app.shanjing.ui.SjAppIcon
import app.shanjing.ui.SjIcons
import kotlinx.coroutines.delay
import app.shanjing.finger.SjFingerStore
import li.gkd.app.app.AppInfoRepository
import li.gkd.app.model.AppInfo
import li.gkd.app.sjrule.startFingerRulePicker
import li.gkd.app.ui.MainViewModel
import li.gkd.app.ui.navigation.SjAppRulesRoute
import li.gkd.app.ui.navigation.SjGroupEditorRoute
import li.gkd.db.Db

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
    val fingerData by SjFingerStore.state.collectAsStateWithLifecycle()
    val catalogState by AppInfoRepository.state.collectAsStateWithLifecycle()
    val catalog = remember(catalogState) { catalogState.snapshot?.apps.orEmpty() }
    val hitRows by Db.actionLogDao.queryCountByApp().collectAsStateWithLifecycle(emptyList())
    val hits = remember(hitRows) { hitRows.associate { it.appId to it.count } }

    val entries = fingerData.rules
    val groups = fingerData.groups
    // 生效中 = 开启的单条规则 + 开启且有步骤的任务组（两者都算，避免「组开着却显示 0」的矛盾）
    // 与运行时同一口径：SjFingerStore.rules() 已剔除关闭分组里的指法
    val activeRuleCount = SjFingerStore.rules().count { it.status }
    val activeGroupCount = groups.count { it.enabled && it.steps.isNotEmpty() }
    val fingerByApp = remember(entries) { entries.groupingBy { it.packageName }.eachCount() }
    // 任务组按关联应用聚合：只有任务组、没有单条规则的应用（如小米商城）也要进应用列表，
    // 否则点不进应用详情页，1.8.0f 加的「关联任务组」区块就永远看不到。
    val groupByApp = remember(groups) { groups.groupingBy { it.packageName }.eachCount() }
    val allAppIds =
        remember(fingerByApp, groupByApp) { (fingerByApp.keys + groupByApp.keys).distinct() }

    var input by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    LaunchedEffect(input) {
        delay(180)
        query = input
    }

    val appRows =
        remember(allAppIds, catalog, hits, query, fingerByApp, groupByApp) {
            val q = query.trim()
            allAppIds
                .map { id ->
                    val name =
                        catalog[id]?.name?.takeIf { it.isNotBlank() }
                            ?: id
                    SjAppRow(
                        appId = id,
                        name = name,
                        fingerCount = fingerByApp[id] ?: 0,
                        groupCount = groupByApp[id] ?: 0,
                        hits = hits[id] ?: 0,
                    )
                }
                .filter {
                    q.isEmpty() || it.name.contains(q, true) || it.appId.contains(q, true)
                }
                .sortedWith(compareByDescending<SjAppRow> { it.hits }.thenBy { it.name })
        }

    val clipboard = LocalClipboardManager.current
    var message by remember { mutableStateOf<String?>(null) }
    var showImport by remember { mutableStateOf(false) }
    var importText by remember { mutableStateOf("") }

    fun pickFingerRule() {
        val reason = startFingerRulePicker()
        if (reason != null) ShanjingToast.show(reason)
    }

    SjPage(
        title = "闪净一指",
        onBack = mainVm.navigator::pop,
        subtitle = "明鉴引擎 · 指法与任务组",
    ) {
        SjGroup(null) {
            SjSwitchRow(
                title = "闪净一指",
                checked = fingerData.fingerEnabled,
                icon = SjIcons.Rule,
                subtitle =
                    if (fingerData.fingerEnabled) {
                        val parts = mutableListOf<String>()
                        if (activeRuleCount > 0) parts += "$activeRuleCount 条指法"
                        if (activeGroupCount > 0) parts += "$activeGroupCount 个任务组"
                        if (parts.isEmpty()) "明鉴引擎已开启 · 还没有启用的指法或任务组"
                        else "明鉴引擎已开启 · ${parts.joinToString(" + ")} 生效中"
                    } else "明鉴引擎已关闭 · 不会自动点任何东西",
            ) { on -> SjFingerStore.setEnabled(on) }
        }

        Spacer(Modifier.height(6.dp))
        SjGroup(
            title = "指法",
            subtitle = buildString {
                append("${entries.size} 条")
                if (fingerData.ruleGroups.isNotEmpty()) append(" · 分组 ${fingerData.ruleGroups.size}")
                if (groups.isNotEmpty()) append(" · 任务组 ${groups.size}")
                append(" · ${allAppIds.size} 个应用")
            },
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                singleLine = true,
                placeholder = {
                    Text("搜索应用", fontSize = 13.sp, color = SjColor.Foot)
                },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            )
            if (appRows.isEmpty()) {
                SjNote("还没有指法。用下方「＋ 新建指法」指一下屏幕就能补一条。")
            } else {
                appRows.forEachIndexed { index, row ->
                    if (index > 0) SjDivider(startIndent = 52)
                    SjAppRowView(
                        row = row,
                        catalog = catalog,
                        onClick = {
                            mainVm.navigator.navigate(SjAppRulesRoute(row.appId))
                        },
                    )
                }
            }
            SjDivider(startIndent = 50)
            SjRow(
                title = "＋ 新建指法",
                subtitle = "指一下屏幕自动采集",
                icon = SjIcons.Add,
                accent = true,
                chevron = true,
            ) { pickFingerRule() }
            SjDivider(startIndent = 50)
            SjRow(
                title = "＋ 新建任务组",
                subtitle = "按顺序自动执行多个步骤",
                icon = SjIcons.Add,
                accent = true,
                chevron = true,
            ) { mainVm.navigator.navigate(SjGroupEditorRoute("")) }
        }

        Spacer(Modifier.height(6.dp))
        SjGroup("导入导出") {
            SjRow(
                title = "导入指法 / 快照",
                value = "粘贴 JSON 导入",
                icon = SjIcons.ContentCopy,
                chevron = true,
                subtitle = "兼容指法数组与完整快照（含任务组、分组、应用门槛）",
            ) { showImport = true }
            SjDivider(startIndent = 50)
            SjRow(
                title = "导出全部",
                value = if (entries.isEmpty() && fingerData.groups.isEmpty()) "暂无可导出"
                    else "指法 ${entries.size} · 组 ${fingerData.groups.size}",
                icon = SjIcons.Share,
                chevron = entries.isNotEmpty() || fingerData.groups.isNotEmpty(),
            ) {
                if (entries.isNotEmpty() || fingerData.groups.isNotEmpty()) {
                    clipboard.setText(
                        AnnotatedString(SjFingerStore.exportSnapshotJson())
                    )
                    message = "已复制完整快照（指法 ${entries.size} · 任务组 ${fingerData.groups.size}）到剪贴板"
                }
            }
        }

        Spacer(Modifier.height(6.dp))
        SjGroup("排查") {
            SjRow(
                title = "明鉴引擎 · 匹配调试",
                subtitle = "看最近为什么没命中、各维度得分、设置应用门槛",
                icon = SjIcons.History,
                chevron = true,
                onClick = { mainVm.navigator.navigate(li.gkd.app.ui.navigation.SjDebugRoute) },
            )
        }

        val currentMessage = message
        if (currentMessage != null) {
            Spacer(Modifier.height(6.dp))
            SjNote(currentMessage)
        }
    }

    if (showImport) {
        AlertDialog(
            onDismissRequest = { showImport = false },
            title = { Text("导入指法") },
            text = {
                Column {
                    Text(
                        "粘贴明鉴指法 JSON 或完整快照（含任务组、分组、应用门槛），导入后合并到本地。",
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
                        placeholder = { Text("[{\"packageName\":\"...\"}]", fontSize = 12.sp) },
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val text = importText.trim()
                        if (text.isEmpty()) {
                            message = "内容是空的"
                        } else {
                            val result = SjFingerStore.importSnapshot(text)
                            val count = result.getOrNull()
                            if (count == null) {
                                message = "解析失败：${result.exceptionOrNull()?.message ?: "格式不对"}"
                            } else {
                                showImport = false
                                importText = ""
                                message = if (count > 0) "已导入 $count 条（指法 + 任务组）" else "没有可导入的有效内容"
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

/** 应用行：图标 + 名称 + 一指条数 + 右上角跳过次数 */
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
        SjAppIcon(appId = row.appId, size = 30.dp, catalog = catalog)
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
                    if (row.fingerCount > 0) append("指法 ${row.fingerCount} 条")
                    if (row.groupCount > 0) {
                        if (isNotEmpty()) append(" · ")
                        append("任务组 ${row.groupCount}")
                    }
                    if (isEmpty()) append("—")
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
