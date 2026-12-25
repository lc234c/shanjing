/*
 * 闪净 —— 基于 gkd-kit/gkd 修改 (GPL-3.0-only)
 *
 * 首页。这一版是重新设计的：不再复刻旧版 9.00 的「吉祥物当开关」，
 * 改成一张深绿的状态卡 + 分组列表。
 *
 *   状态卡 首行 品牌名 + 状态胶囊 / 一行渐变标语 / 三项统计，右侧一枚淡水印闪电
 *   列表   所有入口都带图标胶囊，分「连接 / 识别方式 / 其他」三组
 *
 * 品牌名与状态胶囊同处卡片首行，首页不再有独立页头，也不再显示版本号。
 * 点击状态卡仍然是原来的授权流程；其余功能全部走上游实现。
 */
package li.gkd.app.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import li.gkd.app.rule.RuleGroupSummary
import li.gkd.app.rule.ruleGroupState
import li.gkd.app.resources.*
import li.gkd.app.settings.AppPolicies
import li.gkd.app.settings.SettingsRepository
import li.gkd.app.ui.MainViewModel
import app.shanjing.ui.SjIcons
import app.shanjing.ui.SjSwitch
import li.gkd.app.ui.navigation.ActionLogRoute
import li.gkd.app.ui.navigation.GkdRoute
import li.gkd.app.ui.navigation.KeywordRoute
import li.gkd.app.ui.navigation.PolicyRoute
import li.gkd.app.ui.navigation.WorkModeRoute
import li.gkd.app.ui.platform.LocalUiHost
import li.gkd.app.ui.platform.RefreshPermissions
import li.gkd.app.ui.platform.refreshWriteSecureSettings
import li.gkd.app.ui.platform.switchAutomator
import org.jetbrains.compose.resources.stringResource

@Composable
fun dashboardPage(vm: HomeViewModel): ScaffoldExt {
    val mainVm = MainViewModel.requireCurrent()
    val host = LocalUiHost.current
    // 首页也要轮询权限：不然在别处授权后回来，这里还拿着旧快照，会一直误判成「未授权」
    RefreshPermissions()
    val store by SettingsRepository.settings.collectAsStateWithLifecycle()
    val platform = dashboardPlatformState()
    val actionCount by SettingsRepository.actionCount.collectAsStateWithLifecycle()
    val rules by ruleGroupState.collectAsStateWithLifecycle()
    // 触发记录的真实条数（删了会变）
    val recordTotal by li.gkd.app.record.RuntimeRecordRepository.actionCountFlow.collectAsState(0)

    val bound = platform.serviceEnabled
    val ruleAppCount = rules.value?.groups?.appSize ?: 0

    val openA11y: () -> Unit = {
        // 权限可能刚通过 Shizuku / adb 授予，先当场重查一次：
        // platform 里的值是快照，不重查会把「已授权」误判成「没授权」，白跳一趟页。
        val hasWrite = refreshWriteSecureSettings()
        if (bound || hasWrite) {
            // 运行中 → 关；有写权限 → 直接开，都不跳页
            switchAutomator()
        } else {
            when (val route = platform.authorizationRoute(true, store)) {
                null -> switchAutomator()
                else -> mainVm.navigator.navigate(route)
            }
        }
    }

    return ScaffoldExt(
        navItem = BottomNavItem.Dashboard,
        topBar = {},
        content = { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(SjColor.Bg)
                    .padding(padding)
                    .statusBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 20.dp),
            ) {
                // ---------------- 状态卡 ----------------
                // 整卡不再可点：开关只留右上角那一枚，其余区域纯展示，
                // 避免划到卡片或点到统计数字时误触开关。
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(Brush.linearGradient(listOf(SjColor.Deep, SjColor.Green))),
                ) {
                    // 右侧淡水印：品牌闪电，压在统计行后面当纹理
                    Icon(
                        imageVector = SjIcons.Bolt,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .padding(end = 4.dp)
                            .size(134.dp)
                            .alpha(0.075f),
                    )
                    Column(Modifier.padding(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 12.dp)) {
                        // 首行：品牌名 + 唯一开关
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "闪净",
                                fontSize = 20.sp,
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.5.sp,
                            )
                            Spacer(Modifier.weight(1f))
                            // 全卡唯一可切换的地方：状态文字 + 开关
                            Text(
                                text = if (bound) "运行中" else "已停止",
                                fontSize = 12.sp,
                                color = if (bound) SjColor.Lime else Color(0xFFB9C9BE),
                            )
                            Spacer(Modifier.width(6.dp))
                            SjSwitch(
                                checked = bound,
                                onCheckedChange = { openA11y() },
                                colors =
                                    SwitchDefaults.colors(
                                        checkedThumbColor = SjColor.Deep,
                                        checkedTrackColor = SjColor.Lime,
                                        checkedBorderColor = SjColor.Lime,
                                        uncheckedThumbColor = Color(0xFF8FA79A),
                                        uncheckedTrackColor = Color(0x33FFFFFF),
                                        uncheckedBorderColor = Color(0x55FFFFFF),
                                    ),
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        // 一行标语：白到青柠的水平渐变，句尾“净”字回扣品牌名。
                        // 前 48% 停在纯白，避免整句发黄；渐变按文本宽度计算，文案固定一行。
                        Text(
                            "开屏广告，一闪即净",
                            style = TextStyle(
                                brush = Brush.horizontalGradient(
                                    0f to Color.White,
                                    0.48f to Color.White,
                                    0.76f to Color(0xFFE9FCBB),
                                    1f to Color(0xFFCFF58C),
                                ),
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.3.sp,
                            ),
                            modifier = Modifier.alpha(if (bound) 1f else 0.85f),
                        )
                        Spacer(Modifier.height(5.dp))
                        Text(
                            "只跳开屏广告，其余一概不碰",
                            fontSize = 12.sp,
                            color = SjColor.HeadSub,
                        )
                        Spacer(Modifier.height(12.dp))
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Bottom,
                        ) {
                            HeroStat(
                                value = if (recordTotal > 0) "$recordTotal" else "0",
                                unit = "次跳过 ›",
                                accent = true,
                                modifier = Modifier.weight(1f),
                                onClick = { mainVm.navigator.navigate(ActionLogRoute()) },
                            )
                            HeroDivider()
                            HeroStat(
                                value = "$ruleAppCount",
                                unit = "个应用",
                                modifier = Modifier.weight(1f),
                            )
                            HeroDivider()
                            HeroStat(
                                value = if (bound) "在线" else "待机",
                                unit = "服务状态",
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }

                // ---------------- 状态 ----------------
                SjGroup("连接") {
                    // 1.8.2e：点击方式与视觉取帧合并到「连接与授权」一页，仍各管各的；
                    // 视觉识别关闭时，取帧组不显示，默认态与原来的「工作模式」一致。
                    SjRow(
                        "连接与授权",
                        if (store.useA11y) "无障碍" else "Shizuku / ADB",
                        icon = SjIcons.Flowchart,
                        accent = !store.useA11y,
                        chevron = true,
                    ) { mainVm.navigator.navigate(WorkModeRoute) }
                    // 「跳过记录」1.4.4 起并入卡片的「次跳过」数字：那里点一下进记录页，
                    // 连接组只留「连接与授权」一项。数字仍来自触发记录表，删记录就归零。
                }

                // ---------------- 规则 ----------------
                SjGroup("识别方式") {
                    SjRow(
                        "闪净一词",
                        icon = SjIcons.ChannelSearch,
                        chevron = true,
                        subtitle = "认字 · 倒计时确认",
                    ) {
                        mainVm.navigator.navigate(KeywordRoute)
                    }
                    SjDivider(startIndent = 50)
                    SjRow(
                        "闪净一指",
                        icon = SjIcons.ChannelMoveAxis,
                        chevron = true,
                        subtitle = "指法 · 框选教学",
                    ) {
                        mainVm.navigator.navigate(li.gkd.app.ui.navigation.SjRuleListRoute)
                    }
                    SjDivider(startIndent = 50)
                    SjRow(
                        "应用策略",
                        AppPolicies.defaultOf(store).label,
                        icon = SjIcons.Category,
                        chevron = true,
                    ) {
                        mainVm.navigator.navigate(PolicyRoute)
                    }
                }

                // ---------------- 其他 ----------------
                SjGroup("其他") {
                    SjRow(
                        "GKD",
                        if (store.enableMatch) "匹配中" else "已暂停",
                        icon = SjIcons.StackedDocuments,
                        accent = store.enableMatch,
                        chevron = true,
                        subtitle = "订阅 · 手写规则 · 规则助手",
                    ) { mainVm.navigator.navigate(GkdRoute) }
                    SjDivider(startIndent = 50)
                    SjRow(
                        "手势连点",
                        "纯坐标 · 录手势 · 定时循环",
                        icon = SjIcons.ChannelMoveAxis,
                        chevron = true,
                    ) { mainVm.navigator.navigate(li.gkd.app.ui.navigation.SjGestureListRoute) }
                    SjDivider(startIndent = 50)
                    // 「自启与省电」1.3.8 起整组并进设置页，首页不再单开入口
                    SjRow("设置", "提示 · 自启 · 关于", icon = SjIcons.Settings, chevron = true) {
                        vm.homeState.selectTab(BottomNavItem.Settings)
                    }
                }

                // ---------------- 页脚 ----------------
                Spacer(Modifier.height(8.dp))
                Text(
                    "平时离线 · 仅订阅更新时联网",
                    fontSize = 11.sp,
                    color = SjColor.Foot,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(4.dp))
            }
        },
    )
}

/** 状态卡里的一个数字 */
@Composable
private fun HeroStat(
    value: String,
    unit: String,
    modifier: Modifier = Modifier,
    accent: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    // 只有「次跳过」这一格可点：点它进跳过记录。青柠色 + 箭头是它的可点提示，
    // 另外两格保持纯展示。整卡仍不可点，避免划到统计数字时误触总开关。
    val clamp = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier
    Column(modifier.then(clamp)) {
        Text(
            value,
            fontSize = 18.sp,
            color = if (accent) SjColor.Lime else Color.White,
            fontWeight = FontWeight.Bold,
        )
        Text(
            unit,
            fontSize = 10.sp,
            color = if (accent) SjColor.Lime else SjColor.HeadSub,
            modifier = Modifier.padding(top = 1.dp),
        )
    }
}

@Composable
private fun HeroDivider() {
    Box(
        Modifier
            .padding(end = 10.dp)
            .width(1.dp)
            .height(20.dp)
            .background(Color(0x33FFFFFF)),
    )
}

// ---------------------------------------------------------------- 组件

// 上游保留：设置页与通知文案页仍在用
@Composable
fun dashboardSummary(groups: RuleGroupSummary): String? =
    listOfNotNull(
            if (groups.globalGroups.isNotEmpty())
                stringResource(
                    Res.string.subscription_global_count,
                    groups.globalGroups.size.toString(),
                )
            else null,
            if (groups.appGroupSize > 0)
                stringResource(
                    Res.string.subscription_app_rule_counts,
                    groups.appSize.toString(),
                    groups.appGroupSize.toString(),
                )
            else null,
        )
        .joinToString("/")
        .takeIf { it.isNotEmpty() }
