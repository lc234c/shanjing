package li.gkd.app.ui.image

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import li.gkd.app.model.AppInfo

/**
 * 应用图标。
 *
 * [catalog] 是调用方已经拿到的一份 appId -> AppInfo 索引：长列表（应用策略、应用名单）
 * 必须传进来。不传时这里会自己订阅 AppInfoRepository，每个图标一份订阅 ——
 * 几百行就是几百份，进入页面时明显卡。
 */
@Composable
expect fun GkAppIcon(
    appId: String,
    size: Dp,
    catalog: Map<String, AppInfo>? = null,
)
