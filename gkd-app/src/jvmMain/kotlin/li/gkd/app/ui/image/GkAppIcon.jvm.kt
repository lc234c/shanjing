package li.gkd.app.ui.image

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import li.gkd.app.DesktopRuntime
import li.gkd.app.model.AppInfo
import li.gkd.app.ui.component.GkAppIcon

@Composable
actual fun GkAppIcon(
    appId: String,
    size: Dp,
    catalog: Map<String, AppInfo>?,
) {
    // 桌面端图标本来就是内存表查询，catalog 只用于保证 expect/actual 签名一致
    GkAppIcon(DesktopRuntime.requireCurrent().appIcon(appId), size = size)
}
