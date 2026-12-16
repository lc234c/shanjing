/*
 * 闪净 —— 基于 gkd-kit/gkd 修改 (GPL-3.0-only)
 *
 * 诊断页：词捕最近做了什么决策。
 *
 * 回答一个问题就够了：「刚才那个应用为什么没跳过」。
 * 数据来自 SkipDiag 的环形缓冲（内存 + 磁盘各一份），重启后仍可查。
 * 上面按应用聚合出「漏跳最多」的五个，下面才是逐条明细。
 */
package li.gkd.app.ui.home

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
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
import kotlinx.coroutines.delay
import li.gkd.app.app.AppInfoRepository
import li.gkd.app.keyword.DiagEntry
import li.gkd.app.keyword.SkipDiag
import li.gkd.app.settings.SettingsRepository
import li.gkd.app.ui.MainViewModel

@Composable
fun DiagPage() {
    val mainVm = MainViewModel.requireCurrent()

    // 记录里只有包名，名字现查应用目录 —— 查不到（已卸载等）才退回包名最后一段
    val catalog by AppInfoRepository.state.collectAsStateWithLifecycle()
    fun appNameOf(appId: String): String =
        catalog.snapshot?.apps?.get(appId)?.name?.takeIf { it.isNotBlank() }
            ?: appId.substringAfterLast('.')

    // 开屏习惯：诊断里顺带显示这个应用被词捕学成了什么样
    val habits by SettingsRepository.settings.collectAsStateWithLifecycle()

    var entries by remember { mutableStateOf(SkipDiag.snapshot()) }
    var summary by remember { mutableStateOf(SkipDiag.summary()) }

    // 页面开着的时候每秒刷新一次，用户切出去试、再切回来就能看到新记录
    LaunchedEffect(Unit) {
        while (true) {
            entries = SkipDiag.snapshot()
            summary = SkipDiag.summary()
            delay(800)
        }
    }

    SjPage(title = "诊断日志 · 词捕", onBack = mainVm.navigator::pop, subtitle = "看它最近为什么没点") {
        SjGroup("词捕记录") {
            SjRow("记录", "${entries.size} 条 · 上限 200")
            SjDivider()
            SjRow("清空", "只清空词捕", accent = true, chevron = true) {
                SkipDiag.clear()
                entries = SkipDiag.snapshot()
                summary = SkipDiag.summary()
            }
        }

        Spacer(Modifier.height(10.dp))
        SjNote("保留最近 200 条，重启闪净后仍在。用来回答「刚才那个应用为什么没跳」。")

        if (summary.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            SjGroup("词捕 · 按应用") {
                summary.take(5).forEachIndexed { index, item ->
                    if (index > 0) SjDivider()
                    val name = appNameOf(item.appId)
                    val habit = habits.splashHabits[item.appId]
                    SjRow(
                        title = name,
                        // 查到名字就把完整包名放进副标题，重名应用也能对上号
                        subtitle = if (name != item.appId.substringAfterLast('.')) item.appId else "",
                        value =
                            when {
                                habit?.noAd == true -> "学会：没有开屏广告 · 已降频"
                                habit?.isLate == true ->
                                    "学会：广告来得晚 · 扫描 ${item.attempts} · 跳成 ${item.clicked}"
                                item.clicked > 0 ->
                                    "扫描 ${item.attempts} · 漏跳 ${item.missed} · 跳成 ${item.clicked}"
                                // 多数判为内容页：大概率真没开屏广告，关掉省电
                                item.vetoed >= 15 && item.vetoed >= item.notCovered ->
                                    "扫了 ${item.attempts} 次 · 多为内容页 · 可关掉"
                                // 有页面却没认出：更像开屏形态没覆盖，别急着关
                                item.notCovered >= 15 ->
                                    "扫了 ${item.attempts} 次 · 没认出 · 可能形态没覆盖"
                                else -> "扫描 ${item.attempts} · 漏跳 ${item.missed}"
                            },
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            SjNote(
                "漏跳 = 判为内容页 + 没候选 + 位置不对。「多为内容页」说明它大概率没有开屏广告，" +
                    "关掉词捕最省电；「没认出」多半是开屏形态没覆盖，可以先留着等新版。" +
                    "「学会」是词捕用得越久越准的开屏习惯：没广告的自动降频，广告来得晚的自动延长等待。" +
                    "「倒计时确认」是认出按钮上的秒数在跳（如 5→4），这是真广告的铁证。",
            )
        }

        Spacer(Modifier.height(12.dp))
        if (entries.isEmpty()) {
            SjNote("还没有记录。去一个有开屏广告的应用里试一下，再回来这里看。")
        } else {
            SjGroup(null) {
                entries.forEachIndexed { index, entry ->
                    DiagRow(entry) { appNameOf(it) }
                    if (index != entries.lastIndex) SjDivider()
                }
            }
        }
    }
}

@Composable
private fun DiagRow(entry: DiagEntry, nameOf: (String) -> String) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(entry.time, fontSize = 11.sp, color = SjColor.Foot)
            Spacer(Modifier.width(8.dp))
            Text(
                stageText(entry.stage),
                fontSize = 13.sp,
                color = stageColor(entry.stage),
                fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.weight(1f))
            Text(
                nameOf(entry.appId),
                fontSize = 11.sp,
                color = SjColor.TextSub,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 118.dp),
            )
        }
        val sub =
            listOfNotNull(
                    entry.word?.takeIf { it.isNotBlank() }?.let { "「$it」" },
                    entry.mode?.let { "通道 $it" },
                    entry.detail,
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
        else -> stage
    }

private fun stageColor(stage: String) =
    when (stage) {
        "clicked", "verify", "retry", "countdown" -> SjColor.Green
        "vetoed", "out-of-region", "blocked" -> SjColor.Warn
        else -> SjColor.Foot
    }
