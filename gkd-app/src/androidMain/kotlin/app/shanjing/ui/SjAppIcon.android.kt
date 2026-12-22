/*
 * 闪净 —— 自有应用图标组件（Android）
 *
 * 与上游 li.gkd.app.ui.image.GkAppIcon.android.kt 等价，但去掉了
 * AppInfoRepository.state 订阅分支：闪净自有页面始终传 catalog，
 * 直接从 catalog 取 AppInfo 再查图标缓存，零订阅。
 *
 * 仍依赖 PackageAppCatalog（上游数据层，图标来源，非 UI 组件）和
 * accompanist 的 rememberDrawablePainter（第三方库）；渲染部分自有。
 */
package app.shanjing.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.unit.Dp
import com.google.accompanist.drawablepainter.rememberDrawablePainter
import li.gkd.app.data.appinfo.PackageAppCatalog
import li.gkd.app.model.AppInfo

@Composable
actual fun SjAppIcon(
    appId: String,
    size: Dp,
    catalog: Map<String, AppInfo>?,
) {
    val icon = PackageAppCatalog.icon(catalog?.get(appId))
    val painter: Painter? = icon?.let { rememberDrawablePainter(it) }
    val modifier = Modifier.size(size)
    if (painter != null) {
        Image(painter = painter, contentDescription = null, modifier = modifier)
    } else {
        Icon(imageVector = SjIcons.AndroidHead, contentDescription = null, modifier = modifier)
    }
}
