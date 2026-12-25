/*
 * 闪净 —— 基于 gkd-kit/gkd 修改 (GPL-3.0-only)
 *
 * 闪净一词页。
 *
 * 三段：总开关 + 内置词 / 自定义词 / 排查。
 *
 * 「生效范围」那段（应用策略入口 + 说明）已移除：首页「识别方式」组里本来就是
 * 同一个 PolicyRoute，认词页再放一个是第二个入口。去哪改写在底部注记里。
 *
 * 跳过提示不在这里 —— 它和规则命中共用一套文案，统一放在设置页，
 * 一个功能只留一个入口。
 */
package li.gkd.app.ui.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import li.gkd.app.settings.KeywordItem
import li.gkd.app.settings.ScanProfile
import app.shanjing.keyword.SjKeywordStore
import app.shanjing.vision.SjVisionStore
import li.gkd.app.ui.MainViewModel
import app.shanjing.ui.SjIcons
import app.shanjing.ui.SjSwitch
import li.gkd.app.ui.navigation.DiagRoute

/** 内置词，与引擎侧 BASE_WORDS 一致，这里只负责展示 */
private val BUILTIN_WORDS = listOf("跳过", "跳過", "略過", "关闭广告", "skip")

/** 自定义词上限，与引擎侧 MAX_CUSTOM_WORDS 一致 */
private const val MAX_CUSTOM = 6

@Composable
fun KeywordPage() {
    val mainVm = MainViewModel.requireCurrent()
    val kwData by SjKeywordStore.state.collectAsStateWithLifecycle()
    val visionCfg by SjVisionStore.state.collectAsStateWithLifecycle()
    var draft by remember { mutableStateOf("") }
    var showAdd by remember { mutableStateOf(false) }

    val items = kwData.keywordItems
    val enabledCount = items.count { it.enabled }

    fun saveItems(list: List<KeywordItem>) {
        // setItems 会顺手清掉旧版那串词，避免升级前的老数据再冒出来
        SjKeywordStore.setItems(list)
    }

    SjPage(title = "闪净一词", onBack = mainVm.navigator::pop, subtitle = "认字 · 倒计时确认") {
        SjGroup(null) {
            SjSwitchRow(
                title = "闪净一词",
                checked = kwData.keywordEnabled,
                icon = SjIcons.Key,
                subtitle =
                    if (kwData.keywordEnabled) "已开启 · ${enabledCount + BUILTIN_WORDS.size} 个词生效中"
                    else "已关闭 · 不会自动点任何东西",
            ) { on ->
                SjKeywordStore.setEnabled(on)
            }
        }

        Spacer(Modifier.height(6.dp))
        SjGroup("内置词") {
            SjRow(
                title = "固定 ${BUILTIN_WORDS.size} 个",
                subtitle = BUILTIN_WORDS.joinToString(" · "),
                icon = SjIcons.StackedDocuments,
            )
            SjDivider(startIndent = 50)
            SjNote(
                "内置词不可删除。除了原样匹配，「跳过广告」「点击跳过」「5s 跳过」" +
                    "「跳过此广告」「skip ad」这些写法也认。"
            )
        }

        Spacer(Modifier.height(6.dp))
        SjGroup("自定义词") {
            if (items.isEmpty()) {
                SjRow("还没有自定义词", "点这里添加", icon = SjIcons.Add, chevron = true) {
                    draft = ""
                    showAdd = true
                }
            } else {
                items.forEachIndexed { index, item ->
                    if (index > 0) SjDivider(startIndent = 50)
                    WordRow(
                        item = item,
                        onToggle = { on ->
                            saveItems(items.toMutableList().also { it[index] = item.copy(enabled = on) })
                        },
                        onDelete = { saveItems(items.filterIndexed { i, _ -> i != index }) },
                    )
                }
                SjDivider(startIndent = 50)
                SjRow(
                    title = "添加词",
                    value = if (items.size >= MAX_CUSTOM) "已达上限 $MAX_CUSTOM" else "${items.size} / $MAX_CUSTOM",
                    icon = SjIcons.Add,
                    accent = items.size < MAX_CUSTOM,
                    chevron = items.size < MAX_CUSTOM,
                ) {
                    if (items.size < MAX_CUSTOM) {
                        draft = ""
                        showAdd = true
                    }
                }
            }
            SjDivider(startIndent = 50)
            SjNote("每个词 2~10 个字。越短越容易误点，「关闭」这种两个字的不要加。关掉的词不参与查找，也省一次索引调用。")
        }

        Spacer(Modifier.height(6.dp))
        SjGroup("视觉证据") {
            SjSwitchRow(
                title = "OCR 兜底（抓帧认词）",
                checked = visionCfg.keywordOcrEnabled,
                icon = SjIcons.FrameInspect,
                subtitle =
                    if (visionCfg.keywordOcrEnabled) {
                        "已开启 · 语义树未命中且开屏窗口内才抓一帧；需视觉识别总闸开 + 已导入模型"
                    } else {
                        "已关闭 · 词捕只用语义树，不抓帧"
                    },
            ) { on -> SjVisionStore.update { it.copy(keywordOcrEnabled = on) } }
        }

        Spacer(Modifier.height(6.dp))
        SjGroup("扫描调优") {
            val current = kwData.scanProfile
            ScanProfile.options.forEachIndexed { index, opt ->
                if (index > 0) SjDivider(startIndent = 14)
                SjChoice(
                    title = opt.title + if (opt.badge.isNotEmpty()) "（${opt.badge}）" else "",
                    subtitle = opt.subtitle,
                    selected = current == opt.value,
                ) {
                    SjKeywordStore.setScanProfile(opt.value)
                }
            }
            SjNote("调的是「开屏后词捕还会看多久」。到了档位最长窗口就彻底停扫、不再记日志，下次打开重新计时。标准档按行业规律设（广告最晚约 6s 加载完、8s 结束）。")
        }

        Spacer(Modifier.height(6.dp))
        SjGroup("排查") {
            SjRow("诊断日志", "看它最近为什么没点", icon = SjIcons.History, chevron = true) {
                mainVm.navigator.navigate(DiagRoute)
            }
        }

        Spacer(Modifier.height(6.dp))
        SjNote(
            "词捕引擎：认字跳开屏，也认「跳过|5」里跳动的倒计时——数字在变，才是真广告，" +
                "本地自学习越用越准：没广告的少扫，广告晚的多等。只在开屏窗口动作，其余一概不碰。"
        )
    }

    if (showAdd) {
        val trimmed = draft.trim()
        val duplicate = items.any { it.text.equals(trimmed, ignoreCase = true) }
        val valid = trimmed.length in 2..10 && !duplicate
        AlertDialog(
            onDismissRequest = { showAdd = false },
            title = { Text("添加自定义词", fontSize = 16.sp) },
            text = {
                Column {
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = {
                            Text("例如：跳过广告", fontSize = 13.sp, color = SjColor.Foot)
                        },
                    )
                    if (trimmed.isNotEmpty() && !valid) {
                        Text(
                            when {
                                duplicate -> "这个词已经有了"
                                trimmed.length < 2 -> "至少 2 个字"
                                else -> "最多 10 个字"
                            },
                            fontSize = 11.sp,
                            color = SjColor.Warn,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        saveItems(items + KeywordItem(trimmed))
                        showAdd = false
                    },
                    enabled = valid,
                ) { Text("添加") }
            },
            dismissButton = {
                TextButton(onClick = { showAdd = false }) { Text("取消") }
            },
        )
    }

}

/** 一条自定义词：文字 + 删除 + 开关 */
@Composable
private fun WordRow(
    item: KeywordItem,
    onToggle: (Boolean) -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            item.text,
            fontSize = 15.sp,
            color = if (item.enabled) SjColor.TextMain else SjColor.Foot,
            modifier = Modifier.weight(1f),
        )
        Text(
            "删除",
            fontSize = 12.sp,
            color = SjColor.Warn,
            modifier =
                Modifier
                    .clickable { onDelete() }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
        )
        SjSwitch(
            checked = item.enabled,
            onCheckedChange = onToggle,
            colors = sjSwitchColors(),
        )
    }
}
