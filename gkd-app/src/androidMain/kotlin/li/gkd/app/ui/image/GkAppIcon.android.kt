package li.gkd.app.ui.image

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.accompanist.drawablepainter.rememberDrawablePainter
import li.gkd.app.app.AppInfoRepository
import li.gkd.app.data.appinfo.PackageAppCatalog
import li.gkd.app.model.AppInfo
import li.gkd.app.ui.component.GkAppIcon as SharedGkAppIcon

@Composable
actual fun GkAppIcon(
    appId: String,
    size: Dp,
    catalog: Map<String, AppInfo>?,
) {
    // 有外部索引就不再单独订阅：几百个图标各订阅一次 state 是进入长列表卡顿的主因
    val info =
        if (catalog != null) {
            catalog[appId]
        } else {
            AppInfoRepository.state
                .collectAsStateWithLifecycle()
                .value.snapshot
                ?.apps
                ?.get(appId)
        }
    val icon = PackageAppCatalog.icon(info)
    SharedGkAppIcon(
        painter = icon?.let { rememberDrawablePainter(it) },
        size = size,
    )
}
