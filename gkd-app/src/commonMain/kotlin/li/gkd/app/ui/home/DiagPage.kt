/*
 * 闪净 —— 基于 gkd-kit/gkd 修改 (GPL-3.0-only)
 *
 * 诊断页：三路最近做了什么决策（1.8.0o 起统一时间线）。
 *
 * 回答一个问题就够了：「刚才那个应用为什么没跳过 / 没跑指法」。
 * 数据来自词捕 SkipDiag、明鉴 SjMatchLog、任务组 SjGroupRunLog（均内存 + 磁盘各一份）。
 * 上面按应用聚合出「漏跳最多」的五个，下面是按时间合并的三路明细与反馈操作。
 */
package li.gkd.app.ui.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.shanjing.finger.SjGroupRunLog
import app.shanjing.keyword.SjKeywordStore
import app.shanjing.runtime.ShanjingToast
import kotlinx.coroutines.delay
import li.gkd.app.app.AppInfoRepository
import li.gkd.app.keyword.SkipDiag
import li.gkd.app.sjrule.SjMatchLog
import li.gkd.app.ui.MainViewModel

private data class TimelineItem(
    val time: String,
    val appId: String,
    val source: String,
    val stage: String,
    val word: String? = null,
    val detail: String? = null,
    val x: Int = -1,
    val y: Int = -1,
)

private val FILTERS = listOf("全部", "词捕", "明鉴", "任务组")

@Composable
fun DiagPage() {
    val mainVm = MainViewModel.requireCurrent()

    val catalog by AppInfoRepository.state.collectAsStateWithLifecycle()
    fun appNameOf(appId: String): String =
        catalog.snapshot?.apps?.get(appId)?.name?.takeIf { it.isNotBlank() }
            ?: appId.substringAfterLast('.')

    val habits by SjKeywordStore.state.collectAsStateWithLifecycle()

    var entries by remember { mutableStateOf(SkipDiag.snapshot()) }
    var summary by remember { mutableStateOf(SkipDiag.summary()) }
    var matchEntries by remember { mutableStateOf(SjMatchLog.recent()) }
    var groupHistory by remember { mutableStateOf(SjGroupRunLog.recent()) }
    var filter by remember { mutableStateOf(0) }
    var addWordApp by remember { mutableStateOf<String?>(null) }
    var addWordDraft by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        while (true) {
            entries = SkipDiag.snapshot()
            summary = SkipDiag.summary()
            matchEntries = SjMatchLog.recent()
            groupHistory = SjGroupRunLog.recent()
            delay(800)
        }
    }

    val timeline =
        remember(entries, matchEntries, groupHistory, filter) {
            buildList {
                if (filter in listOf(0, 1)) {
                    entries.forEach {
                        add(TimelineItem(it.time, it.appId, "词捕", it.stage, it.word, it.detail, it.x, it.y))
                    }
                }
                if (filter in listOf(0, 2)) {
                    matchEntries.forEach {
                        add(
                            TimelineItem(
                                time = it.time,
                                appId = it.detail.packageName,
                                source = "明鉴",
                                stage = if (it.detail.hit) "命中" else "未中",
                                word = buildString {
                                    if (it.detail.stepNo > 0) append("第 ${it.detail.stepNo} 步 · ")
                                    append(it.detail.ruleSummary)
                                },
                                detail = buildString {
                                    append(it.detail.reason)
                                    if (it.repeat > 1) append(" · ×${it.repeat}")
                                },
                            ),
                        )
                    }
                }
                if (filter in listOf(0, 3)) {
                    groupHistory.forEach {
                        add(
                            TimelineItem(
                                time = it.time,
                                appId = it.appId,
                                source = "任务组",
                                stage = it.stage,
                                word = if (it.step > 0) "${it.groupName} · 第 ${it.step}/${it.stepCount} 步" else it.groupName,
                                detail = it.detail,
                            ),
                        )
                    }
                }
            }.sortedByDescending { it.time }.take(200)
        }

    SjPage(title = "诊断日志 · 三路", onBack = mainVm.navigator::pop, subtitle = "看它最近为什么没点") {
        SjGroup("记录管理") {
            SjRow("记录", "词捕 ${entries.size} · 明鉴 ${matchEntries.size} · 组 ${groupHistory.size}")
            SjDivider()
            SjRow("清空词捕", "只清词捕诊断", accent = true, chevron = true) {
                SkipDiag.clear()
                entries = SkipDiag.snapshot()
                summary = SkipDiag.summary()
            }
            Spacer(Modifier.height(4.dp))
            FilterBar(selected = filter) { filter = it }
        }

        Spacer(Modifier.height(6.dp))
        SjNote(
            "三路日志均保留最近 200 条，重复未中自动合并，重启闪净后仍在。明鉴与任务组的明细也可在「明鉴引擎 · 调试」里看。",
        )

        if (summary.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            SjGroup("词捕 · 按应用") {
                summary.take(5).forEachIndexed { index, item ->
                    if (index > 0) SjDivider()
                    val name = appNameOf(item.appId)
                    val habit = habits.splashHabits[item.appId]
                    SjRow(
                        title = name,
                        subtitle = if (name != item.appId.substringAfterLast('.')) item.appId else "",
                        value =
                            when {
                                (habit?.falseHits ?: 0) > 0 -> "误点 ${habit?.falseHits ?: 0} 次 · 重新观察中"
                                habit?.noAd == true -> "学会：没有开屏广告 · 已降频"
                                habit?.isLate == true ->
                                    "学会：广告来得晚 · 扫描 ${item.attempts} · 跳成 ${item.clicked}"
                                item.clicked > 0 ->
                                    "扫描 ${item.attempts} · 漏跳 ${item.missed} · 跳成 ${item.clicked}"
                                item.vetoed >= 15 && item.vetoed >= item.notCovered ->
                                    "扫了 ${item.attempts} 次 · 多为内容页 · 可关掉"
                                item.notCovered >= 15 ->
                                    "扫了 ${item.attempts} 次 · 没认出 · 可能形态没覆盖"
                                else -> "扫描 ${item.attempts} · 漏跳 ${item.missed}"
                            },
                    )
                    Row(Modifier.fillMaxWidth().padding(start = 14.dp, bottom = 6.dp)) {
                        Text(
                            "补词",
                            fontSize = 11.sp,
                            color = SjColor.Green,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.clickable {
                                addWordApp = item.appId
                                addWordDraft = ""
                            }.padding(vertical = 4.dp, horizontal = 6.dp),
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            "重置习惯",
                            fontSize = 11.sp,
                            color = SjColor.Foot,
                            modifier = Modifier.clickable {
                                SjKeywordStore.resetHabit(item.appId)
                                ShanjingToast.show("已重置 ${name} 的开屏习惯")
                            }.padding(vertical = 4.dp, horizontal = 6.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            SjNote(
                "漏跳 = 判为内容页 + 没候选 + 位置不对。「补词」把按钮上的字加进自定义词；" +
                    "「重置习惯」让误判为无广告或误点的应用重新学习。" +
                    "「倒计时确认」是认出按钮上的秒数在跳（如 5→4），这是真广告的铁证。",
            )
        }

        Spacer(Modifier.height(8.dp))
        if (timeline.isEmpty()) {
            SjNote("还没有记录。去一个有开屏广告或指法的应用里试一下，再回来这里看。")
        } else {
            SjGroup(null) {
                timeline.forEachIndexed { index, item ->
                    TimelineRow(
                        item = item,
                        nameOf = { appNameOf(it) },
                        onWrongClick =
                            if (item.source == "词捕" && item.stage == "clicked" && item.x >= 0 && item.y >= 0) {
                                {
                                    SjKeywordStore.noteWrongClick(item.appId, item.x, item.y)
                                    ShanjingToast.show("已拉黑这个落点，并让该应用重新学习")
                                }
                            } else null,
                        onAddWord =
                            if (item.source == "词捕" && !item.word.isNullOrBlank()) {
                                { ShanjingToast.show(SjKeywordStore.addCustomWord(item.word) ?: "已补词「${item.word}」") }
                            } else null,
                    )
                    if (index != timeline.lastIndex) SjDivider()
                }
            }
        }
    }

    val target = addWordApp
    if (target != null) {
        AlertDialog(
            onDismissRequest = { addWordApp = null },
            title = { Text("补一个自定义词 · ${appNameOf(target)}", fontSize = 16.sp) },
            text = {
                Column {
                    OutlinedTextField(
                        value = addWordDraft,
                        onValueChange = { addWordDraft = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("按钮上写的字，如：跳过广告", fontSize = 13.sp, color = SjColor.Foot) },
                    )
                    Text(
                        "2~10 个字，最多 6 个。越短越容易误点，别加「关闭」这种通用词。",
                        fontSize = 11.sp,
                        color = SjColor.Foot,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val error = SjKeywordStore.addCustomWord(addWordDraft)
                        ShanjingToast.show(error ?: "已补词「${addWordDraft.trim()}」")
                        if (error == null) addWordApp = null
                    },
                ) { Text("添加") }
            },
            dismissButton = { TextButton(onClick = { addWordApp = null }) { Text("取消") } },
        )
    }
}

@Composable
private fun FilterBar(selected: Int, onSelect: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
        FILTERS.forEachIndexed { index, label ->
            if (index > 0) Spacer(Modifier.width(10.dp))
            val active = index == selected
            Text(
                label,
                fontSize = 12.sp,
                color = if (active) SjColor.Green else SjColor.Foot,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                modifier = Modifier.clickable { onSelect(index) }.padding(vertical = 4.dp, horizontal = 6.dp),
            )
        }
    }
}

@Composable
private fun TimelineRow(
    item: TimelineItem,
    nameOf: (String) -> String,
    onWrongClick: (() -> Unit)?,
    onAddWord: (() -> Unit)?,
) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(item.time, fontSize = 11.sp, color = SjColor.Foot)
            Spacer(Modifier.width(6.dp))
            Text(
                item.source,
                fontSize = 10.5.sp,
                color = SjColor.TextSub,
                fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.width(6.dp))
            Text(
                stageText(item.stage),
                fontSize = 13.sp,
                color = stageColor(item.stage),
                fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.weight(1f))
            Text(
                nameOf(item.appId),
                fontSize = 11.sp,
                color = SjColor.TextSub,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 118.dp),
            )
        }
        val sub =
            listOfNotNull(
                    item.word?.takeIf { it.isNotBlank() }?.let { "「$it」" },
                    item.detail,
                )
                .joinToString(" · ")
        if (sub.isNotEmpty()) {
            Text(
                sub,
                fontSize = 11.sp,
                color = SjColor.TextSub,
                modifier = Modifier.padding(top = 3.dp),
            )
        }
        if (onWrongClick != null || onAddWord != null) {
            Row(Modifier.padding(top = 4.dp)) {
                if (onWrongClick != null) {
                    Text(
                        "点错了",
                        fontSize = 11.sp,
                        color = SjColor.Warn,
                        modifier = Modifier.clickable(onClick = onWrongClick).padding(vertical = 2.dp, horizontal = 6.dp),
                    )
                }
                if (onAddWord != null) {
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "补这个词",
                        fontSize = 11.sp,
                        color = SjColor.Green,
                        modifier = Modifier.clickable(onClick = onAddWord).padding(vertical = 2.dp, horizontal = 6.dp),
                    )
                }
            }
        }
    }
}

private fun stageText(stage: String): String =
    when (stage) {
        "clicked" -> "已点击"
        "verify" -> "复查：已消失"
        "retry" -> "换通道重试"
        "vetoed" -> "判为内容页"
        "no-candidate" -> "没有候选"
        "out-of-region" -> "位置不在顶部"
        "blocked" -> "被去重拦下"
        "countdown" -> "倒计时确认"
        "wrong-spot" -> "落点已拉黑"
        "命中" -> "命中"
        "未中" -> "未中"
        "start" -> "起步"
        "step" -> "完成步骤"
        "skip" -> "跳过步骤"
        "fail" -> "失败"
        "done" -> "完成"
        else -> stage
    }

private fun stageColor(stage: String) =
    when (stage) {
        "clicked", "verify", "retry", "countdown", "命中", "done", "step" -> SjColor.Green
        "vetoed", "out-of-region", "blocked", "wrong-spot", "未中", "fail" -> SjColor.Warn
        else -> SjColor.Foot
    }
