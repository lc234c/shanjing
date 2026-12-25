/*
 * 闪净 —— 视觉识别设置页（1.8.2e 从原「视觉识别与特权通道」拆出）
 *
 * 这里只放视觉识别的功能配置：识别参数、OCR 文字证据、识别诊断。
 * 取帧通道、授权与常驻 shell 已统一并入首页「连接与授权」（WorkModePage），
 * 全 App 不再出现第二个 Shizuku / 特权入口；两组各管各的，互不改动。
 *
 * 只写闪净自有 shanjing-vision.json，不动上游 SettingsRepository / PrivilegeContext。
 */
package li.gkd.app.ui.home

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.shanjing.vision.SjVisionStore
import app.shanjing.vision.launchSjOcrModelImport
import app.shanjing.vision.sjDeleteOcrModel
import app.shanjing.vision.sjOcrAvailableModels
import app.shanjing.vision.sjOcrDiagnostic
import app.shanjing.vision.sjSelectOcrModel
import li.gkd.app.settings.SettingsRepository
import li.gkd.app.ui.MainViewModel
import li.gkd.app.ui.navigation.SjVisionRoute
import li.gkd.app.ui.navigation.WorkModeRoute

@Composable
fun SjVisionPage(route: SjVisionRoute) {
    val mainVm = MainViewModel.requireCurrent()
    val cfg by SjVisionStore.state.collectAsStateWithLifecycle()
    val store by SettingsRepository.settings.collectAsStateWithLifecycle()
    SjPage(
        title = "视觉识别",
        onBack = mainVm.navigator::pop,
        subtitle = "识别参数 · OCR 模型 · 默认全关",
    ) {
        SjGroup("识别参数") {
            Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                SjNumberField(
                    label = "取帧间隔 ms",
                    value = cfg.frameIntervalMs.toInt(),
                    modifier = Modifier.weight(1f),
                    onChange = { v ->
                        SjVisionStore.update { it.copy(frameIntervalMs = (v ?: 800).coerceIn(200, 5000).toLong()) }
                    },
                )
                SjNumberField(
                    label = "弱身份门槛 %",
                    value = (cfg.weakThreshold * 100).toInt(),
                    modifier = Modifier.weight(1f),
                    onChange = { v ->
                        SjVisionStore.update { it.copy(weakThreshold = (v ?: 60).coerceIn(20, 95) / 100f) }
                    },
                )
            }
            SjNote("总开关在设置页主页；强身份门槛在每条指法的「视觉证据」卡片里单独设置（默认 85%）。整屏截图只在内存处理，不落盘、不上传。个别应用想单独放开或收紧，去「应用策略」里那个应用的「视觉证据」开关（一指与词捕兜底共用，关掉只是不为它抓屏，指法照跑）。")
        }

        Spacer(Modifier.height(10.dp))
        SjGroup("OCR 文字证据（1.8.2d · 默认关闭）") {
            SjSwitchRow(
                title = "启用 OCR 文字证据",
                checked = cfg.ocrEnabled,
                subtitle = "需导入 .nb 模型并选定语言；仅控制指法「OCR文字」视觉证据，与词捕 OCR 兜底共用模型",
                onChange = { on -> SjVisionStore.update { it.copy(ocrEnabled = on) } },
            )
            SjNote("词捕 OCR 兜底：打开视觉识别总开关 + 闪净一词页「OCR 兜底」+ 本应用「视觉证据」并导入模型后，词捕语义树全未命中、开屏窗口内才懒抓一帧识别静态动作词（跳过 / 关闭广告 / skip）；不做倒计时确认。")
            SjDivider()
            SjRow("导入 OCR 模型 zip", "选择文件", chevron = true) { launchSjOcrModelImport() }
            val models = sjOcrAvailableModels()
            var confirmDelete by remember { mutableStateOf<String?>(null) }
            for (lang in models) {
                SjDivider()
                SjChoice(
                    title = if (lang == "zh") "中文模型（6622 字）" else "英文模型（126 字符）",
                    subtitle = "det.nb / rec.nb / keys.txt · cls.nb 可选（180° 方向纠正）· 已导入应用私有目录",
                    selected = cfg.ocrModel == lang,
                    onClick = { sjSelectOcrModel(lang) },
                )
                SjRow(
                    if (confirmDelete == lang) "再点一次确认删除 $lang 模型" else "删除 $lang 模型",
                    if (confirmDelete == lang) "确认" else "删除",
                    chevron = true,
                ) {
                    if (confirmDelete == lang) {
                        sjDeleteOcrModel(lang)
                        confirmDelete = null
                    } else confirmDelete = lang
                }
            }
            SjDivider()
            SjNote("模型不打包进 APK，由你主动导入；中文包约 14.2MB、英文包约 3.2MB。整屏截图只在内存推理，不落盘、不上传。")
        }

        Spacer(Modifier.height(10.dp))
        SjGroup("取帧通道（只读）") {
            SjRow(
                "当前通道",
                cfg.effectiveChannelName(store.useA11y),
                chevron = true,
            ) { mainVm.navigator.navigate(WorkModeRoute) }
            SjNote("改通道、授权或开关常驻 shell，请去首页「连接 → 连接与授权」；这里只显示当前状态，不重复放授权按钮。")
        }

        Spacer(Modifier.height(10.dp))
        SjGroup("识别诊断") {
            SjNote("OCR：${sjOcrDiagnostic()}")
        }
    }
}
