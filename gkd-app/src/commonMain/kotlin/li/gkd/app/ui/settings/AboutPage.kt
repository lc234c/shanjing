/*
 * 闪净 —— 基于 gkd-kit/gkd 修改 (GPL-3.0-only)
 *
 * 关于页：只保留「版本 / 内核 / 隐私 / 许可」，视觉与首页一致。
 * 上游的更新渠道、捐赠、彩蛋、反馈等入口已移除。
 *
 * 本应用是自用改版，不提供在线更新入口：既没有「检查更新」按钮，
 * 也不会在启动时联网比对版本。要升级就装新包。
 */
package li.gkd.app.ui.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import li.gkd.app.META
import li.gkd.app.resources.*
import li.gkd.app.ui.MainViewModel
import li.gkd.app.ui.home.SjColor
import li.gkd.app.ui.home.SjDivider
import li.gkd.app.ui.home.SjGroup
import li.gkd.app.ui.home.SjPage
import li.gkd.app.ui.home.SjRow

private const val GKD_REPO = "https://github.com/gkd-kit/gkd"
private const val LINGXI_REPO = "https://github.com/zhaodebing/lingxi-jump"
private const val SHANJING_REPO = "https://github.com/lc234c/shanjing"

@Composable
fun AboutPage() {
    val mainVm = MainViewModel.requireCurrent()
    var showPrivacy by remember { mutableStateOf(false) }
    var showLicense by remember { mutableStateOf(false) }

    SjPage(title = "关于", onBack = { mainVm.navigator.pop() }, subtitle = "版本 · 许可 · 隐私") {
        // 品牌头：图标 + 名字 + 一句话
        Column(
            Modifier
                .fillMaxWidth()
                .padding(top = 12.dp, bottom = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Image(
                painter = org.jetbrains.compose.resources.painterResource(Res.drawable.brand_mark),
                contentDescription = null,
                modifier = Modifier
                    .size(64.dp)
                    .clip(RoundedCornerShape(17.dp)),
            )
            Spacer(Modifier.height(10.dp))
            Text("闪净", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = SjColor.TextMain)
            Spacer(Modifier.height(3.dp))
            Text("开屏广告，一闪即净", fontSize = 11.sp, color = SjColor.Foot)
        }

        SjGroup(null) {
            SjRow("闪净", "v${META.versionName}")
            SjDivider()
            SjRow("包名", META.appId)
            SjDivider()
            SjRow("内核", "GKD 1.13.2 · GPL-3.0")
            SjDivider()
            SjRow("开源仓库", "github.com/lc234c/shanjing", chevron = true) {
                mainVm.navigator.openWebPage(SHANJING_REPO)
            }
        }

        Spacer(Modifier.height(14.dp))

        SjGroup("开源仓库参考", subtitle = "参考过的同类项目") {
            SjRow("GKD", "github.com/gkd-kit/gkd", chevron = true) {
                mainVm.navigator.openWebPage(GKD_REPO)
            }
            SjDivider()
            SjRow("灵犀跳跃", "github.com/zhaodebing/lingxi-jump", chevron = true) {
                mainVm.navigator.openWebPage(LINGXI_REPO)
            }
        }

        Spacer(Modifier.height(14.dp))

        SjGroup("许可") {
            SjRow("开源许可", "GPL-3.0", chevron = true) { showLicense = true }
        }

        Spacer(Modifier.height(14.dp))

        SjGroup("隐私") {
            SjRow("数据收集", "无", chevron = true) { showPrivacy = true }
            SjDivider()
            SjRow("联网行为", "仅订阅更新", chevron = true) { showPrivacy = true }
        }

        Spacer(Modifier.height(14.dp))

        Text(
            "闪净与 GKD 深度融合运行，规则匹配内核来自 gkd-kit/gkd。\n" +
                "按 GPL-3.0-only 授权分发，不得用于商业用途。",
            fontSize = 11.sp,
            color = SjColor.Foot,
        )
    }

    if (showPrivacy) {
        AlertDialog(
            onDismissRequest = { showPrivacy = false },
            title = { Text("隐私说明", fontSize = 16.sp) },
            text = {
                Text(
                    "· 不采集设备信息，不埋点，不上报任何数据\n" +
                        "· 规则、白名单、触发记录只存在本机\n" +
                        "· 唯一的联网行为：你手动添加订阅并点「更新」时访问该链接\n" +
                        "· 没有账号体系、没有云同步",
                    fontSize = 13.sp,
                )
            },
            confirmButton = { TextButton(onClick = { showPrivacy = false }) { Text("好") } },
        )
    }

    if (showLicense) {
        AlertDialog(
            onDismissRequest = { showLicense = false },
            title = { Text("开源许可", fontSize = 16.sp) },
            text = {
                Text(
                    "闪净是 gkd-kit/gkd 的衍生作品。\n\n" +
                        "上游版本：v1.13.2（commit 301e7e0a）\n" +
                        "上游许可：GPL-3.0-only\n" +
                        "本作品同样以 GPL-3.0-only 分发。\n\n" +
                        "分发时须保留 LICENSE 与版权声明，并同样开源。",
                    fontSize = 13.sp,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showLicense = false
                    mainVm.navigator.openWebPage(GKD_REPO)
                }) { Text("查看上游") }
            },
            dismissButton = { TextButton(onClick = { showLicense = false }) { Text("关闭") } },
        )
    }
}
