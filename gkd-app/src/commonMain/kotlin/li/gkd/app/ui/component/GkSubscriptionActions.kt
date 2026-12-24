/*
 * 闪净 —— 基于 gkd-kit/gkd 修改 (GPL-3.0-only)
 *
 * 规则包页顶栏动作：设置。
 * 1.8.1e 起「匹配中 / 已暂停」小胶囊下线，规则匹配开关统一到页内首行的
 * SjSwitchRow（与「闪净一词」「闪净一指」同款），避免两处入口两种样式。
 */
package li.gkd.app.ui.component

import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable

@Composable
fun RowScope.GkSubscriptionActions(
    onSettings: () -> Unit,
) {
    SjChip(text = "设置", onClick = onSettings)
}
