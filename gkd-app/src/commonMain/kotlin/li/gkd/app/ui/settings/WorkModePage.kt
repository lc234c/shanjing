/*
 * 闪净 —— 基于 gkd-kit/gkd 修改 (GPL-3.0-only)
 *
 * 连接与授权页（1.8.2e D 方案，1.8.2f F1/F2 融合）：首页「连接 → 连接与授权」
 * 是全 App 唯一的授权入口，页内两块底层各管各的、操作层自动对齐：
 *   · 点击方式（工作模式）：无障碍 / 自动化（Shizuku / ADB 特权服务），走上游；
 *   · 视觉取帧：默认「跟随点击方式」，也可手动指定 MediaProjection / Shizuku /
 *     Root / 强制无障碍 + 常驻 shell，仅视觉识别总开关打开时显示，走闪净自有通道。
 * 1.8.2f 起 Shizuku 授权只在此处出现一次（取帧侧只读共用状态），没有改上游判定逻辑。
 */
package li.gkd.app.ui.settings

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.shanjing.vision.SjVisionConfig
import app.shanjing.vision.SjVisionStore
import app.shanjing.vision.launchSjMediaProjection
import app.shanjing.vision.sjDegradeVisionChannel
import app.shanjing.vision.sjRestoreChannelFollow
import app.shanjing.vision.sjSwitchVisionChannel
import app.shanjing.vision.sjVisionDiagnostic
import li.gkd.app.model.findOption
import li.gkd.app.network.AppLinks
import li.gkd.app.resources.*
import li.gkd.app.settings.AutomatorMode
import li.gkd.app.settings.SettingsRepository
import li.gkd.app.ui.MainViewModel
import li.gkd.app.ui.component.GkPermissionRestrictionDialog
import li.gkd.app.ui.home.DashboardPrivilegeStatus
import li.gkd.app.ui.home.SjChoice
import li.gkd.app.ui.home.SjDivider
import li.gkd.app.ui.home.SjGroup
import li.gkd.app.ui.home.SjNote
import li.gkd.app.ui.home.SjNumberField
import li.gkd.app.ui.home.SjPage
import li.gkd.app.ui.home.SjRow
import li.gkd.app.ui.home.SjSwitchRow
import li.gkd.app.ui.home.dashboardPlatformState
import li.gkd.app.ui.navigation.PrivilegeServiceRoute
import li.gkd.app.ui.platform.RefreshPermissions
import org.jetbrains.compose.resources.stringResource

@Composable
fun WorkModePage() {
    val mainVm = MainViewModel.requireCurrent()
    val vm = viewModel { WorkModeViewModel() }
    RefreshPermissions()
    val platform = dashboardPlatformState()
    val store by SettingsRepository.settings.collectAsStateWithLifecycle()
    val visionCfg by SjVisionStore.state.collectAsStateWithLifecycle()
    val automatorMode: AutomatorMode = AutomatorMode.entries.findOption(store.automatorMode)

    val automationAvailable =
        platform.privilegeAvailable && platform.privilegeCapabilities?.restricted != true
    val privilegeAction by vm.privilegeAction.collectAsStateWithLifecycle()
    if (privilegeAction != null) {
        GkPermissionRestrictionDialog(
            privilegeAvailable = platform.privilegeAvailable,
            capabilities = platform.privilegeCapabilities,
            appRestrictions = platform.appRestrictions,
            onDismiss = { vm.setPrivilegeAction(null) },
            onPrivilege = { mainVm.navigator.navigate(PrivilegeServiceRoute) },
            description = Res.string.automation_mode_privilege_notice,
            alternativeButton = {
                TextButton(
                    onClick = {
                        vm.setPrivilegeAction(null)
                        SettingsRepository.updateAutomatorMode(AutomatorMode.Automation.value)
                    },
                ) {
                    Text(stringResource(Res.string.action_switch_only))
                }
            },
        )
    }

    val privilegeConnected = platform.privilegeStatus == DashboardPrivilegeStatus.Connected

    SjPage(
        title = "连接与授权",
        onBack = mainVm.navigator::pop,
        subtitle = "点击与取帧自动对齐 · 授权只此一处",
    ) {
        SjGroup("点击方式（工作模式）", subtitle = "决定「怎么点」") {
            SjChoice(
                title = stringResource(AutomatorMode.A11y.labelResource),
                subtitle = "系统无障碍服务 · 免 root · 够用",
                selected = automatorMode == AutomatorMode.A11y,
            ) { SettingsRepository.updateAutomatorMode(AutomatorMode.A11y.value) }
            SjDivider()
            SjChoice(
                title = stringResource(AutomatorMode.Automation.labelResource),
                subtitle = if (automationAvailable) "Shizuku / ADB 注入 · 触摸更顺"
                else "未授权 · 不可用",
                selected = automatorMode == AutomatorMode.Automation,
                enabled = automationAvailable,
            ) {
                mainVm.navigator.navigate(PrivilegeServiceRoute)
            }
        }

        SjGroup("授权状态") {
            SjRow(
                "无障碍服务",
                if (platform.a11yRunning) "已连接" else if (platform.a11yEnabled) "已开启" else "未开启",
                accent = !platform.a11yEnabled,
                chevron = true,
            ) { vm.requestA11yEnable() }
            SjDivider()
            SjRow(
                "修改安全设置",
                if (platform.writeSecureSettings) "已授予" else "未授予",
                accent = !platform.writeSecureSettings,
                chevron = true,
            ) { mainVm.navigator.navigate(PrivilegeServiceRoute) }
            SjDivider()
            SjRow(
                "Shizuku / ADB",
                if (privilegeConnected) "已连接" else if (automationAvailable) "未连接" else "不可用",
                accent = !privilegeConnected,
                chevron = true,
            ) { mainVm.navigator.navigate(PrivilegeServiceRoute) }
        }

        Spacer(Modifier.height(10.dp))
        if (visionCfg.visionEnabled) {
            val actualChannel = visionCfg.effectiveChannelName(store.useA11y)
            SjGroup("视觉取帧", subtitle = "仅视觉识别开启时生效 · 决定「怎么取画面」") {
                SjChoice(
                    title = "跟随点击方式",
                    subtitle = "当前实际通道：$actualChannel · 无需再单独同步",
                    selected = visionCfg.channelFollowMode,
                ) { sjRestoreChannelFollow() }
                SjDivider()
                val channels =
                    listOf(
                        SjVisionConfig.CHANNEL_MEDIA_PROJECTION to "MediaProjection" to "每次会话用户授权，绕开无障碍频控",
                        SjVisionConfig.CHANNEL_SHIZUKU to "Shizuku" to "需安装 Shizuku 并授权，特权 screencap",
                        SjVisionConfig.CHANNEL_ROOT to "Root" to "需设备已 Root 并授权，特权 screencap",
                        SjVisionConfig.CHANNEL_A11Y to "强制无障碍" to "始终走系统 takeScreenshot，不跟随点击方式",
                    )
                for (entry in channels) {
                    val id = entry.first.first
                    SjDivider()
                    SjChoice(
                        title = entry.first.second,
                        subtitle = entry.second,
                        selected = !visionCfg.channelFollowMode && visionCfg.channel == id,
                        onClick = { sjSwitchVisionChannel(id) },
                    )
                }
                SjDivider()
                SjRow("MediaProjection 授权", "打开", chevron = true) { launchSjMediaProjection() }
                SjDivider()
                SjRow(
                    "Shizuku 授权（与点击共用）",
                    if (privilegeConnected) "已连接" else if (automationAvailable) "未连接" else "不可用",
                    chevron = true,
                ) { mainVm.navigator.navigate(PrivilegeServiceRoute) }
                SjDivider()
                SjRow("降级回无障碍", "立即", chevron = true) { sjDegradeVisionChannel() }
            }

            Spacer(Modifier.height(10.dp))
            SjGroup("常驻 shell（可选）") {
                SjSwitchRow(
                    title = "启用常驻 shell 会话",
                    checked = visionCfg.shellEnabled,
                    subtitle = "一次 fork 长期复用，命令后回传退出码；读超时自动重建",
                    onChange = { on -> SjVisionStore.update { it.copy(shellEnabled = on) } },
                )
                SjDivider()
                Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                    SjNumberField(
                        label = "读超时 ms",
                        value = visionCfg.shellTimeoutMs.toInt(),
                        modifier = Modifier.weight(1f),
                        onChange = { v ->
                            SjVisionStore.update { it.copy(shellTimeoutMs = (v ?: 3000).coerceIn(500, 15000).toLong()) }
                        },
                    )
                }
                SjNote("仅用于高频文本命令（dumpsys / settings get）；特权截图走同通道独立进程，不混用二进制流。")
            }

            Spacer(Modifier.height(10.dp))
            SjGroup("通道诊断") {
                SjNote("${sjVisionDiagnostic()}\n跟随模式下点击无障碍→无障碍取帧、点击自动化→Shizuku 取帧，自动对齐；手动通道失效会自动降级回无障碍并关闭跟随。")
            }
        } else {
            SjGroup("视觉取帧", subtitle = "视觉识别关 · 隐藏") {
                SjNote("在设置页打开「视觉识别」后，这里才会显示跟随设置、手动通道与常驻 shell。默认跟随点击方式；切换工作模式不会改动手动指定的通道。")
            }
        }

        Spacer(Modifier.height(10.dp))
        SjGroup("说明") {
            SjNote(
                "· 无障碍模式：无需额外授权，系统无障碍服务直接完成点击，绝大多数场景够用。\n" +
                    "· Shizuku / ADB 模式：通过 Shizuku 或一次性 ADB 授权拿到注入能力，" +
                    "点击更贴近真实触摸，个别 App 的触摸卡顿会消失。\n" +
                    "· 两种模式共用同一套规则，随时可以切换；这里的授权是全 App 唯一入口，跟随模式下视觉取帧自动对齐点击方式。\n" +
                    "· Shizuku 系统权限授一次，点击与取帧共用（取帧走闪净独立 UserService，不改变点击方式）。\n" +
                    "· 视觉取帧与常驻 shell 默认关闭，需主动授权，失效自动降级回无障碍。",
            )
            SjDivider()
            SjRow("使用帮助", "查看", chevron = true) {
                mainVm.navigator.openWebPage(AppLinks.WorkModeHelp)
            }
        }
    }
}
