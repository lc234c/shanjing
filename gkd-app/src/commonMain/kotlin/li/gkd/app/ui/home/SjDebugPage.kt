/*
 * 闪净 —— 自有功能「闪净一指」· 明鉴引擎调试面板（1.8.0）
 *
 * 回答一个问题：「刚才那一指为什么没命中 / 命中了哪条」。
 * 数据来自 SjFingerRuntime 的匹配明细环形缓冲（内存态，重启清零），
 * 以及按应用分数门槛（落盘）。页面开着时每秒刷新，切出去试完再回来即可看到。
 */
package li.gkd.app.ui.home

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.shanjing.finger.SjFingerStore
import kotlinx.coroutines.delay
import li.gkd.app.app.AppInfoRepository
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import li.gkd.app.sjrule.SjMatchDetail
import li.gkd.app.sjrule.SjMatchLog
import li.gkd.app.ui.MainViewModel
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.ui.text.input.KeyboardType

@Composable
fun SjDebugPage() {
    val mainVm = MainViewModel.requireCurrent()
    val catalog by AppInfoRepository.state.collectAsStateWithLifecycle()
    fun appNameOf(appId: String): String =
        catalog.snapshot?.apps?.get(appId)?.name?.takeIf { it.isNotBlank() }
            ?: appId.substringAfterLast('.')

    var details by remember { mutableStateOf(SjMatchLog.recent()) }
    val state by SjFingerStore.state.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        while (true) {
            details = SjMatchLog.recent()
            delay(800)
        }
    }

    SjPage(
        title = "明鉴引擎 · 调试",
        onBack = mainVm.navigator::pop,
        subtitle = "看一指最近为什么没命中",
    ) {
        SjGroup("匹配记录") {
            SjRow("记录", "${details.size} 条 · 上限 120")
            SjDivider()
            SjRow("清空", "只清明鉴匹配日志", accent = true, chevron = true) {
                SjMatchLog.clear()
                details = SjMatchLog.recent()
            }
        }

        Spacer(Modifier.height(6.dp))
        SjNote(
            "每次明鉴匹配都会记一条：命中/未命中、得分、门槛、各维度证据、扫了多少节点。" +
                "留空日志说明还没有指法在跑。",
        )

        Spacer(Modifier.height(8.dp))
        SjGroup("按应用分数门槛（可选）") {
            SjNote(
                "给某个应用单独设一个命中门槛，高于指法自身门槛时生效。留空/0=不覆盖。" +
                    "误点太多就调高，漏点太多就调低或留空。",
            )
            val pkgs = (state.rules.map { it.packageName } + state.groups.map { it.packageName })
                .filter { it.isNotBlank() }
                .distinct()
            if (pkgs.isEmpty()) {
                SjNote("还没有指法，先去建一条再回来设门槛。")
            } else {
                pkgs.forEachIndexed { index, pkg ->
                    if (index > 0) SjDivider()
                    ThresholdRow(pkg, appNameOf(pkg))
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        if (details.isEmpty()) {
            SjNote("还没有匹配记录。去一个有一指法的应用里试一下，再回来这里看。")
        } else {
            SjGroup(null) {
                details.forEachIndexed { index, d ->
                    DetailRow(d) { appNameOf(it) }
                    if (index != details.lastIndex) SjDivider()
                }
            }
        }
    }
}

@Composable
private fun ThresholdRow(pkg: String, name: String) {
    var text by remember(pkg) {
        mutableStateOf(SjFingerStore.appMinScore(pkg).takeIf { it > 0 }?.toString().orEmpty())
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(name, fontSize = 14.sp, color = SjColor.TextMain, fontWeight = FontWeight.Medium)
            Text(pkg, fontSize = 10.sp, color = SjColor.Foot)
        }
        Spacer(Modifier.width(8.dp))
        OutlinedTextField(
            value = text,
            onValueChange = { raw ->
                val digits = raw.filter { it.isDigit() }
                text = digits
                SjFingerStore.setAppMinScore(pkg, digits.toIntOrNull() ?: 0)
            },
            singleLine = true,
            placeholder = { Text("默认", fontSize = 12.sp, color = SjColor.Foot) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.width(90.dp),
        )
    }
}

@Composable
private fun DetailRow(detail: SjMatchDetail, nameOf: (String) -> String) {
    val hitColor = if (detail.hit) SjColor.Green else SjColor.Warn
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (detail.hit) "命中" else "未中",
                fontSize = 13.sp,
                color = hitColor,
                fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                nameOf(detail.packageName),
                fontSize = 12.sp,
                color = SjColor.TextSub,
                maxLines = 1,
            )
            Spacer(Modifier.weight(1f))
            Text(
                "分 ${detail.score} / 门槛 ${detail.threshold}",
                fontSize = 11.sp,
                color = SjColor.Foot,
            )
        }
        Text(detail.ruleSummary, fontSize = 11.5.sp, color = SjColor.TextMain, modifier = Modifier.padding(top = 3.dp))
        if (!detail.activityName.isNullOrBlank()) {
            Text(
                detail.activityName.substringAfterLast('.'),
                fontSize = 10.sp,
                color = SjColor.Foot,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        val ev = detail.evidence.filter { it.hit && it.score != 0 }.joinToString(" ") { "${it.label}+${it.score}" }
        val sub = buildString {
            append("扫 ${detail.scanned} 节点 · ${detail.strength.name.lowercase()}")
            if (ev.isNotBlank()) append(" · 证据 $ev")
        }
        Text(sub, fontSize = 10.5.sp, color = SjColor.TextSub, modifier = Modifier.padding(top = 3.dp))
        Text(detail.reason, fontSize = 10.5.sp, color = SjColor.Foot, modifier = Modifier.padding(top = 2.dp))
    }
}
