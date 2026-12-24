/*
 * 闪净 —— 自有功能「闪净一指」· 明鉴引擎调试面板（1.8.0）
 *
 * 回答一个问题：「刚才那一指为什么没命中 / 命中了哪条」。
 * 数据来自 SjFingerRuntime 的匹配明细（1.8.0o 起内存 + 磁盘各一份）、
 * 按应用分数门槛（落盘）与任务组执行历史（落盘）。页面开着时每秒刷新。
 */
package li.gkd.app.ui.home

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.shanjing.finger.SjFingerStore
import app.shanjing.finger.SjGroupRunEntry
import app.shanjing.finger.SjGroupRunLog
import app.shanjing.runtime.ShanjingToast
import kotlinx.coroutines.delay
import li.gkd.app.app.AppInfoRepository
import li.gkd.app.sjrule.SjMatchEntry
import li.gkd.app.sjrule.SjMatchLog
import li.gkd.app.sjrule.SjStrength
import li.gkd.app.sjrule.startFingerRuleReplace
import li.gkd.app.ui.MainViewModel

@Composable
fun SjDebugPage() {
    val mainVm = MainViewModel.requireCurrent()
    val catalog by AppInfoRepository.state.collectAsStateWithLifecycle()
    fun appNameOf(appId: String): String =
        catalog.snapshot?.apps?.get(appId)?.name?.takeIf { it.isNotBlank() }
            ?: appId.substringAfterLast('.')

    var details by remember { mutableStateOf(SjMatchLog.recent()) }
    var groupHistory by remember { mutableStateOf(SjGroupRunLog.recent()) }
    val state by SjFingerStore.state.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        while (true) {
            details = SjMatchLog.recent()
            groupHistory = SjGroupRunLog.recent()
            delay(800)
        }
    }

    SjPage(
        title = "明鉴引擎 · 调试",
        onBack = mainVm.navigator::pop,
        subtitle = "看指法最近为什么没命中",
    ) {
        SjGroup("匹配记录") {
            SjRow("记录", "${details.size} 条 · 上限 200（重复未中已合并）")
            SjDivider()
            SjRow("清空", "只清明鉴匹配日志", accent = true, chevron = true) {
                SjMatchLog.clear()
                details = SjMatchLog.recent()
            }
        }

        Spacer(Modifier.height(6.dp))
        SjNote(
            "每次真实扫描都会记一条：命中/未命中、得分、门槛、各维度证据、扫了多少节点。" +
                "节流与未命中缓存命中时不刷记录，连续相同未中 1 秒内自动合并。重启闪净后仍可查。",
        )

        // ---- 规则健康度：长期未命中或指纹偏弱给出重采入口（1.8.0o / 1.8.0p）----
        val health =
            remember(details) {
                details.groupBy { it.detail.ruleSummary }.mapValues { (_, list) ->
                    list.count { it.detail.hit } to list.count { !it.detail.hit }
                }
            }
        val staleRules =
            remember(health, state.rules) {
                val stale = health.filter { (_, pair) -> pair.first == 0 && pair.second >= 5 }
                    .keys.mapNotNull { key -> state.rules.firstOrNull { it.summary() == key } }
                val weak = state.rules.filter { it.fingerprintStrength != SjStrength.STRONG }
                (stale + weak).distinctBy { it.summary() }.take(5)
            }
        if (staleRules.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            SjGroup("规则健康度") {
                SjNote("以下指法连续未命中或指纹偏弱，容易误匹配/失配。可重新采集补强。")
                staleRules.forEachIndexed { index, spec ->
                    if (index > 0) SjDivider()
                    SjRow(
                        title = spec.summary(),
                        subtitle = buildString {
                            append(appNameOf(spec.packageName))
                            if (spec.fingerprintStrength != SjStrength.STRONG) append(" · 弱指纹")
                        },
                        value = "重采",
                        accent = true,
                        chevron = true,
                    ) {
                        val reason = startFingerRuleReplace(spec)
                        ShanjingToast.show(reason ?: "已打开采集，去目标界面重新选按钮")
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        SjGroup("按应用分数门槛（可选）") {
            SjNote(
                "给某个应用单独设一个命中门槛，高于指法自身门槛时生效。留空/0=不覆盖。" +
                    "误点太多就调高，漏点太多就调低或留空。",
            )
            val byApp =
                remember(details) {
                    details.groupBy { it.detail.packageName }.mapValues { (_, list) ->
                        list.count { it.detail.hit } to list.count { !it.detail.hit }
                    }
                }
            val pkgs = (state.rules.map { it.packageName } + state.groups.map { it.packageName })
                .filter { it.isNotBlank() }
                .distinct()
            if (pkgs.isEmpty()) {
                SjNote("还没有指法，先去建一条再回来设门槛。")
            } else {
                pkgs.forEachIndexed { index, pkg ->
                    if (index > 0) SjDivider()
                    val (hits, misses) = byApp[pkg] ?: (0 to 0)
                    ThresholdRow(pkg, appNameOf(pkg), hits, misses)
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        SjGroup("任务组执行历史") {
            SjRow("记录", "${groupHistory.size} 条 · 上限 120")
            SjDivider()
            SjRow("清空", "只清任务组历史", accent = true, chevron = true) {
                SjGroupRunLog.clear()
                groupHistory = SjGroupRunLog.recent()
            }
            if (groupHistory.isNotEmpty()) {
                SjDivider()
                groupHistory.take(30).forEachIndexed { index, entry ->
                    GroupRunRow(entry) { appNameOf(it) }
                    if (index != minOf(30, groupHistory.size) - 1) SjDivider()
                }
            } else {
                SjDivider()
                SjNote("还没有任务组执行记录。进一次带任务组的应用就能看到起步延迟与每步结果。")
            }
        }

        Spacer(Modifier.height(8.dp))
        if (details.isEmpty()) {
            SjNote("还没有匹配记录。去一个加了指法的应用里试一下，再回来这里看。")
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
private fun ThresholdRow(pkg: String, name: String, hits: Int, misses: Int) {
    var text by remember(pkg) {
        mutableStateOf(SjFingerStore.appMinScore(pkg).takeIf { it > 0 }?.toString().orEmpty())
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(name, fontSize = 14.sp, color = SjColor.TextMain, fontWeight = FontWeight.Medium)
            val hint =
                when {
                    hits == 0 && misses >= 8 -> "命中 0 / 未中 $misses · 可重采或调高门槛"
                    hits + misses > 0 -> "命中 $hits / 未中 $misses"
                    else -> pkg
                }
            Text(hint, fontSize = 10.sp, color = SjColor.Foot)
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
private fun GroupRunRow(entry: SjGroupRunEntry, nameOf: (String) -> String) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(entry.time, fontSize = 10.5.sp, color = SjColor.Foot)
            Spacer(Modifier.width(8.dp))
            Text(
                groupStageText(entry.stage),
                fontSize = 12.5.sp,
                color = if (entry.stage == "fail" || entry.stage == "timeout") SjColor.Warn else SjColor.Green,
                fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.weight(1f))
            Text(nameOf(entry.appId), fontSize = 11.sp, color = SjColor.TextSub, maxLines = 1)
        }
        val step = if (entry.step > 0) "第 ${entry.step}/${entry.stepCount} 步" else entry.groupName
        Text(
            listOfNotNull(entry.groupName.takeIf { it.isNotEmpty() }, step.takeIf { entry.step > 0 }, entry.detail.takeIf { it.isNotEmpty() })
                .joinToString(" · "),
            fontSize = 10.5.sp,
            color = SjColor.Foot,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}

private fun groupStageText(stage: String): String =
    when (stage) {
        "start" -> "起步"
        "step" -> "完成步骤"
        "retry" -> "重试"
        "skip" -> "跳过步骤"
        "timeout" -> "超时"
        "fail" -> "失败"
        "done" -> "完成"
        else -> stage
    }

@Composable
private fun DetailRow(entry: SjMatchEntry, nameOf: (String) -> String) {
    val detail = entry.detail
    val hitColor = if (detail.hit) SjColor.Green else SjColor.Warn
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(entry.time, fontSize = 10.5.sp, color = SjColor.Foot)
            Spacer(Modifier.width(6.dp))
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
        Text(
            buildString {
                if (detail.stepNo > 0) append("第 ${detail.stepNo} 步 · ")
                append(detail.ruleSummary)
                if (entry.repeat > 1) append(" · ×${entry.repeat}")
            },
            fontSize = 11.5.sp,
            color = SjColor.TextMain,
            modifier = Modifier.padding(top = 3.dp),
        )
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
            append("扫 ${detail.scanned} 节点 · ${strengthText(detail.strength)}")
            if (ev.isNotBlank()) append(" · 证据 $ev")
            if (!detail.hit && detail.strength != SjStrength.STRONG) append(" · 指纹偏弱，建议重采补强")
        }
        Text(sub, fontSize = 10.5.sp, color = SjColor.TextSub, modifier = Modifier.padding(top = 3.dp))
        Text(detail.reason, fontSize = 10.5.sp, color = SjColor.Foot, modifier = Modifier.padding(top = 2.dp))
    }
}

private fun strengthText(strength: SjStrength): String =
    when (strength) {
        SjStrength.STRONG -> "强"
        SjStrength.WEAK -> "弱"
        SjStrength.NONE -> "仅坐标"
    }
