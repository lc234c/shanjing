/*
 * 闪净 —— 自有应用图标组件（脱离上游 li.gkd.app.ui.image.GkAppIcon）
 *
 * 上游 GkAppIcon 的实现里，catalog 为 null 时会订阅 AppInfoRepository.state，
 * 长列表几百个图标就是几百份订阅。闪净自有页面的调用全部显式传 catalog，
 * 因此自有实现不再订阅 AppInfoRepository，直接从传入的 catalog 取 AppInfo。
 */
package app.shanjing.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import li.gkd.app.model.AppInfo

@Composable
expect fun SjAppIcon(
    appId: String,
    size: Dp,
    catalog: Map<String, AppInfo>?,
)
