/*
 * 闪净 —— 视觉识别与特权通道设置页（1.8.2a M1 / M3）
 *
 * 像素证据、视觉识别总开关、特权通道、常驻 shell 全部默认关闭；
 * 所有通道均需用户主动授权，失效自动降级回无障碍。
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
import app.shanjing.vision.SjVisionConfig
import app.shanjing.vision.SjVisionPicker
import app.shanjing.vision.SjVisionStore
import app.shanjing.vision.launchSjMediaProjection
import app.shanjing.vision.launchSjOcrModelImport
import app.shanjing.vision.requestSjShizukuPermission
import app.shanjing.vision.sjDegradeVisionChannel
import app.shanjing.vision.sjDeleteOcrModel
import app.shanjing.vision.sjOcrAvailableModels
import app.shanjing.vision.sjOcrDiagnostic
import app.shanjing.vision.sjSelectOcrModel
import app.shanjing.vision.sjSwitchVisionChannel
import app.shanjing.vision.sjVisionDiagnostic
import li.gkd.app.ui.MainViewModel
import li.gkd.app.ui.navigation.SjPrivilegeRoute

@Composable
fun SjPrivilegePage(route: SjPrivilegeRoute) {
    val mainVm = MainViewModel.requireCurrent()
    val cfg by SjVisionStore.state.collectAsStateWithLifecycle()
    SjPage(
        title = "视觉识别与特权通道",
        onBack = mainVm.navigator::pop,
        subtitle = "默认全关 · 主动授权 · 失效自动降级",
    ) {
        SjGroup("视觉识别") {
            SjSwitchRow(
                title = "视觉识别总开关",
                checked = cfg.visionEnabled,
                subtitle = "关 = 不抓帧；开启后也只在节点树未命中且指法勾选像素证据时抓帧",
                onChange = { on -> SjVisionStore.update { it.copy(visionEnabled = on) } },
            )
            SjDivider()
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
            SjNote("强身份门槛在每条指法的像素证据卡片里单独设置（默认 85%）。整屏截图只在内存处理，不落盘、不上传。个别应用想单独放开或收紧，去「应用策略」里那个应用的「视觉证据」开关（明鉴的子路，关掉只是不为它抓屏，指法照跑）。")
        }

        Spacer(Modifier.height(10.dp))
        SjGroup("OCR 文字证据（1.8.2b · 默认关闭）") {
            SjSwitchRow(
                title = "启用 OCR 文字证据",
                checked = cfg.ocrEnabled,
                subtitle = "需导入 .nb 模型并选定语言；只在指法勾选「OCR文字」时推理",
                onChange = { on -> SjVisionStore.update { it.copy(ocrEnabled = on) } },
            )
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
        SjGroup("截图通道") {
            val channels =
                listOf(
                    SjVisionConfig.CHANNEL_A11Y to "无障碍（默认）" to "系统无障碍 takeScreenshot，部分 ROM 约 1 次/秒频控",
                    SjVisionConfig.CHANNEL_MEDIA_PROJECTION to "MediaProjection" to "每次会话用户授权，绕开无障碍频控",
                    SjVisionConfig.CHANNEL_SHIZUKU to "Shizuku" to "需安装 Shizuku 并授权，特权 screencap",
                    SjVisionConfig.CHANNEL_ROOT to "Root" to "需设备已 Root 并授权，特权 screencap",
                )
            for (index in channels.indices) {
                val entry = channels[index]
                val id = entry.first.first
                val title = entry.first.second
                val subtitle = entry.second
                if (index > 0) SjDivider()
                SjChoice(
                    title = title,
                    subtitle = subtitle,
                    selected = cfg.channel == id,
                    onClick = { sjSwitchVisionChannel(id) },
                )
            }
            SjDivider()
            SjRow("MediaProjection 授权", "打开", chevron = true) { launchSjMediaProjection() }
            SjDivider()
            SjRow("Shizuku 授权", "请求", chevron = true) { requestSjShizukuPermission() }
            SjDivider()
            SjRow("降级回无障碍", "立即", chevron = true) { sjDegradeVisionChannel() }
        }

        Spacer(Modifier.height(10.dp))
        SjGroup("常驻 shell（可选）") {
            SjSwitchRow(
                title = "启用常驻 shell 会话",
                checked = cfg.shellEnabled,
                subtitle = "一次 fork 长期复用，命令后回传退出码；读超时自动重建",
                onChange = { on -> SjVisionStore.update { it.copy(shellEnabled = on) } },
            )
            SjDivider()
            Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                SjNumberField(
                    label = "读超时 ms",
                    value = cfg.shellTimeoutMs.toInt(),
                    modifier = Modifier.weight(1f),
                    onChange = { v ->
                        SjVisionStore.update { it.copy(shellTimeoutMs = (v ?: 3000).coerceIn(500, 15000).toLong()) }
                    },
                )
            }
            SjNote("仅用于高频文本命令（dumpsys / settings get）；特权截图走同通道独立进程，不混用二进制流。")
        }

        Spacer(Modifier.height(10.dp))
        SjGroup("通道与 OCR 诊断") {
            SjNote("${sjVisionDiagnostic()}\nOCR：${sjOcrDiagnostic()}")
        }
    }
}
