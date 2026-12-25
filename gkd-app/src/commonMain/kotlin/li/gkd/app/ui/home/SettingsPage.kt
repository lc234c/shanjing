/*
 * 闪净 —— 基于 gkd-kit/gkd 修改 (GPL-3.0-only)
 *
 * 设置页只放"首页没有的东西"：跳过提示、自启与省电、其他。
 * 与首页重复的入口（无障碍开关、工作模式、订阅）一律不在这里出现。
 *
 * 1.3.8：原首页「其他 → 自启与省电」那个二级页整体并进来。首页少一次点击，
 * KeepAlivePage / KeepAliveRoute 下线。保活说明也从二级页搬到「其他」组，
 * 点开是原来的「快捷开关」三步引导弹窗；通知文案从「其他」挪到「跳过提示」，
 * 两处文案设置挨着更好找。
 *
 * 「屏蔽名单」已于 1.3.7 移除：它和应用策略页里的「仅认词」写的是同一份
 * blockMatchAppList，两处入口会让 appPolicy 与 blocked 失去同步（界面显示禁用、
 * 引擎却在跑规则）。现在应用策略页是应用级策略的唯一入口。
 *
 * 「特权服务」入口不再出现在设置页：它和首页「连接与授权」里的
 * 「修改安全设置 / Shizuku · ADB」两行是同一件事，留着就是第二个入口。
 */
package li.gkd.app.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.launch
import li.gkd.app.META
import li.gkd.app.permission.AppPermission
import li.gkd.app.resources.*
import li.gkd.app.settings.SettingsRepository
import li.gkd.app.ui.MainViewModel
import li.gkd.app.ui.component.GkAlertDialog
import app.shanjing.ui.SjIcons
import app.shanjing.vision.SjVisionStore
import li.gkd.app.ui.navigation.AboutRoute
import li.gkd.app.ui.navigation.NotificationTextRoute
import li.gkd.app.ui.navigation.PrivilegeServiceRoute
import li.gkd.app.ui.navigation.SjVisionRoute
import li.gkd.app.ui.navigation.WorkModeRoute
import li.gkd.app.ui.platform.LocalUiHost
import li.gkd.app.ui.platform.ignoresBatteryOptimizations
import li.gkd.app.ui.platform.openAppDetails
import li.gkd.app.ui.platform.openRecents
import li.gkd.app.ui.platform.setStatusServiceEnabled
import li.gkd.app.ui.settings.KeepAliveViewModel
import org.jetbrains.compose.resources.stringResource

@Composable
fun settingsPage(
    vm: HomeViewModel,
    onBack: (() -> Unit)? = null,
): ScaffoldExt {
    val mainVm = MainViewModel.requireCurrent()
    val host = LocalUiHost.current
    val aliveVm = viewModel { KeepAliveViewModel() }
    val scope = rememberCoroutineScope()
    val store by SettingsRepository.settings.collectAsStateWithLifecycle()
    val visionCfg by SjVisionStore.state.collectAsStateWithLifecycle()
    val platform = dashboardPlatformState()
    val batteryUnrestricted = ignoresBatteryOptimizations() == true
    val showKeepAlive by aliveVm.showKeepAlive.collectAsStateWithLifecycle()
    var showToastEdit by remember { mutableStateOf(false) }
    var toastDraft by remember { mutableStateOf("") }
    var pendingAction by remember { mutableStateOf<PendingAction?>(null) }

    val scaffold = ScaffoldExt(
        navItem = BottomNavItem.Settings,
        topBar = {},
        content = {
            Column(
                Modifier
                    .fillMaxSize()
                    .background(SjColor.Bg),
            ) {
                SjPage(title = "设置", onBack = onBack, subtitle = "提示 · 自启 · 关于") {
                    // ---------------- 跳过提示 ----------------
                    // 通知文案也放这里：两处都是"给用户看的字"，分开在两个组里找起来费劲。
                    SjGroup("跳过提示") {
                        SjSwitchRow(
                            title = "显示提示",
                            checked = store.toastWhenClick,
                            icon = SjIcons.FlashOn,
                            subtitle = "确认跳过成功之后，在屏幕底部弹一条",
                        ) { on ->
                            SettingsRepository.updateSettings { it.copy(toastWhenClick = on) }
                        }
                        SjDivider(startIndent = 50)
                        SjSwitchRow(
                            title = "提示方式",
                            checked = store.useSystemToast,
                            icon = SjIcons.Bolt,
                            subtitle = "关 = 无障碍悬浮窗",
                        ) { on ->
                            SettingsRepository.updateSettings { it.copy(useSystemToast = on) }
                        }
                        SjDivider(startIndent = 50)
                        SjRow("提示文字", store.actionToast, icon = SjIcons.Edit, chevron = true) {
                            toastDraft = store.actionToast
                            showToastEdit = true
                        }
                        SjDivider(startIndent = 50)
                        SjRow("通知文案", "", icon = SjIcons.PageInfo, chevron = true) {
                            mainVm.navigator.navigate(NotificationTextRoute)
                        }
                        SjDivider()
                        SjNote(
                            "可用变量：\${1} 按钮文字、\${2} 功能名、\${3} 累计次数。" +
                                "例如「\${1} · 累计 \${3} 次」。认词和规则命中共用这一套文案。"
                        )
                    }

                    // ---------------- 自启与省电 ----------------
                    // 原「自启与省电」二级页的三段（应用内 / 系统设置 / 更多）压成一张卡：
                    // 前三个是 App 自己能开的开关，后三个必须去系统里点，用值和箭头区分。
                    SjGroup("自启与省电") {
                        SjSwitchRow(
                            title = "常驻通知",
                            checked = platform.statusRunning && store.enableStatusService,
                            icon = SjIcons.Notifications,
                        ) { host.setStatusServiceEnabled(it) }
                        SjDivider(startIndent = 50)
                        SjSwitchRow(
                            title = "状态悬浮窗",
                            checked = store.enableStatusOverlay,
                            icon = SjIcons.Layers,
                        ) { aliveVm.requestStatusOverlayEnabled(it) }
                        SjDivider(startIndent = 50)
                        // 隐藏后台卡片：字段和 MainActivity 的任务控制本来就有，只是界面上没露出来
                        SjSwitchRow(
                            title = "后台隐藏",
                            checked = store.excludeFromRecents,
                            icon = SjIcons.FrameInspect,
                            subtitle = "隐藏最近任务卡片；建议先加锁后台",
                        ) { on ->
                            SettingsRepository.updateSettings { it.copy(excludeFromRecents = on) }
                        }
                        SjDivider(startIndent = 50)
                        SjRow(
                            "忽略电池优化",
                            if (batteryUnrestricted) "已忽略" else "去设置",
                            icon = SjIcons.Bolt,
                            accent = !batteryUnrestricted,
                            chevron = true,
                        ) {
                            if (batteryUnrestricted) {
                                openAppDetails()
                            } else {
                                scope.launch {
                                    mainVm.permissions.ensurePermissions(
                                        AppPermission.IgnoreBatteryOptimizations,
                                    )
                                }
                            }
                        }
                        SjDivider(startIndent = 50)
                        SjRow(
                            "允许自启动",
                            "去设置",
                            icon = SjIcons.RocketLaunch,
                            chevron = true,
                        ) { pendingAction = PendingAction.Autostart }
                        SjDivider(startIndent = 50)
                        SjRow(
                            "锁定后台（最近任务）",
                            "去设置",
                            icon = SjIcons.Lock,
                            chevron = true,
                        ) { pendingAction = PendingAction.Recents }
                    }

                    // ---------------- 视觉识别（1.8.2e：授权与取帧通道统一收进「连接与授权」） ----------------
                    SjGroup("视觉识别") {
                        SjSwitchRow(
                            title = "视觉识别",
                            checked = visionCfg.visionEnabled,
                            icon = SjIcons.FrameInspect,
                            subtitle = "默认关；开启后节点树未命中才抓帧（含指法视觉证据与词捕 OCR 兜底）",
                        ) { on ->
                            SjVisionStore.update { it.copy(visionEnabled = on) }
                        }
                        SjDivider(startIndent = 50)
                        SjRow(
                            "识别设置与 OCR 模型",
                            "参数 · 模型",
                            icon = SjIcons.FrameInspect,
                            chevron = true,
                        ) {
                            mainVm.navigator.navigate(SjVisionRoute)
                        }
                        SjDivider(startIndent = 50)
                        SjRow(
                            "取帧通道",
                            visionCfg.effectiveChannelName(store.useA11y),
                            icon = SjIcons.Layers,
                            chevron = true,
                        ) {
                            mainVm.navigator.navigate(WorkModeRoute)
                        }
                        SjDivider(startIndent = 50)
                        SjNote("这里只读显示通道；改跟随、手动选通道、授权与常驻 shell 在首页「连接 → 连接与授权」，默认跟随点击方式自动对齐。视觉识别与指法视觉证据默认关闭，需主动授权；整屏截图仅内存处理，不落盘不上传。")
                    }

                    // ---------------- 其他 ----------------
                    SjGroup("其他") {
                        SjRow("保活说明", "查看", icon = SjIcons.HelpOutline, chevron = true) {
                            aliveVm.setShowKeepAlive(true)
                        }
                        SjDivider(startIndent = 50)
                        SjRow("关于", "v${META.versionName}", icon = SjIcons.Info, chevron = true) {
                            mainVm.navigator.navigate(AboutRoute)
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    Text(
                        "闪净 · 基于 GKD 1.13.2 内核 · GPL-3.0",
                        fontSize = 11.sp,
                        color = SjColor.Foot,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 12.dp),
                    )
                }
            }
        },
    )

    if (showToastEdit) {
        AlertDialog(
            onDismissRequest = { showToastEdit = false },
            title = { Text("提示文字", fontSize = 16.sp) },
            text = {
                Column {
                    OutlinedTextField(
                        value = toastDraft,
                        onValueChange = { toastDraft = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = {
                            Text("例如：\${1} · 累计 \${3} 次", fontSize = 13.sp, color = SjColor.Foot)
                        },
                    )
                    Text(
                        "留空则恢复默认。变量：\${1} 按钮文字、\${2} 功能名、\${3} 次数",
                        fontSize = 11.sp,
                        color = SjColor.Foot,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val v = toastDraft.trim().ifEmpty { META.appName }
                    SettingsRepository.updateSettings { it.copy(actionToast = v) }
                    showToastEdit = false
                }) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { showToastEdit = false }) { Text("取消") }
            },
        )
    }

    // 保活说明：原二级页顶部的「快捷开关」三步引导，整段搬到弹窗里
    if (showKeepAlive) {
        GkAlertDialog(
            onDismissRequest = { aliveVm.setShowKeepAlive(false) },
            title = { Text(stringResource(Res.string.keep_alive_title)) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Text(
                        stringResource(Res.string.keep_alive_tile_description, META.appName).trim(),
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            stringResource(Res.string.keep_alive_setup_heading).trim(),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(stringResource(Res.string.keep_alive_setup_open_tiles).trim())
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(
                                modifier = Modifier.width(64.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                androidx.compose.foundation.Image(
                                    painter = org.jetbrains.compose.resources.painterResource(
                                        li.gkd.app.resources.Res.drawable.brand_mark,
                                    ),
                                    contentDescription = null,
                                    modifier = Modifier.size(40.dp),
                                )
                                Text(
                                    META.appName,
                                    style = MaterialTheme.typography.labelMedium,
                                    textAlign = TextAlign.Center,
                                )
                            }
                            Text(
                                stringResource(Res.string.keep_alive_setup_add_tile, META.appName)
                                    .trim(),
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Text(stringResource(Res.string.keep_alive_setup_place_tile))
                    }
                    // 1.3.8 迁移时漏掉的分支：没授予写入安全设置时，明确告诉用户为什么
                    // 常驻通知打不开、该去哪儿授权。不提示的话这里只剩一句「知道了」。
                    if (!platform.writeSecureSettings) {
                        Text(
                            stringResource(Res.string.keep_alive_permission_missing).trimStart() +
                                stringResource(Res.string.keep_alive_permission_description),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        aliveVm.setShowKeepAlive(false)
                        if (!platform.writeSecureSettings) {
                            mainVm.navigator.navigate(PrivilegeServiceRoute)
                        }
                    },
                ) {
                    Text(
                        stringResource(
                            if (platform.writeSecureSettings) Res.string.action_understood
                            else Res.string.settings_go_to,
                        ),
                    )
                }
            },
            dismissButton =
                if (platform.writeSecureSettings) {
                    null
                } else {
                    {
                        TextButton(onClick = { aliveVm.setShowKeepAlive(false) }) {
                            Text(stringResource(Res.string.action_close))
                        }
                    }
                },
        )
    }

    // 自启动 / 锁定后台：国产 ROM 不给应用自己改，只能讲清楚再去系统页
    pendingAction?.let { action ->
        AlertDialog(
            onDismissRequest = { pendingAction = null },
            title = {
                Text(
                    if (action == PendingAction.Autostart) "去系统设置开启自启动"
                    else "去最近任务锁定后台",
                    fontSize = 16.sp,
                )
            },
            text = {
                Text(
                    if (action == PendingAction.Autostart)
                        "国产 ROM 不允许应用自己开自启动，需要你在系统设置里手动允许。点「去设置」会直接打开本应用的系统详情页。"
                    else
                        "在最近任务里长按本应用卡片并加锁，可以避免被系统清理。点「去设置」会打开最近任务。",
                    fontSize = 13.sp,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingAction = null
                    if (action == PendingAction.Autostart) {
                        openAppDetails()
                    } else {
                        scope.launch { openRecents() }
                    }
                }) { Text("去设置") }
            },
            dismissButton = {
                TextButton(onClick = { pendingAction = null }) { Text("取消") }
            },
        )
    }

    return scaffold
}

private enum class PendingAction { Autostart, Recents }
