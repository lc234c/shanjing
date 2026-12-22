/*
 * 闪净 —— 自有应用图标组件（Desktop/JVM）
 *
 * 桌面端图标为内存表查询，catalog 仅用于保证 expect/actual 签名一致。
 */
package app.shanjing.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import li.gkd.app.DesktopRuntime
import li.gkd.app.model.AppInfo

@Composable
actual fun SjAppIcon(
    appId: String,
    size: Dp,
    catalog: Map<String, AppInfo>?,
) {
    val painter = DesktopRuntime.requireCurrent().appIcon(appId)
    val modifier = Modifier.size(size)
    if (painter != null) {
        Image(painter = painter, contentDescription = null, modifier = modifier)
    } else {
        Icon(imageVector = SjIcons.AndroidHead, contentDescription = null, modifier = modifier)
    }
}
