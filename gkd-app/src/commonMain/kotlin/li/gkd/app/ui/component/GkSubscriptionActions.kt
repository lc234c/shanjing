/*
 * 闪净 —— 基于 gkd-kit/gkd 修改 (GPL-3.0-only)
 *
 * 规则包页顶栏动作：匹配开关 + 设置。
 * 「新增应用规则 / 全局规则」原来也在这里，但它们写的是本地订阅；
 * 本地规则整体挪到「闪净一指」之后，这两个入口跟着一起搬过去了，
 * 留在订阅页只会让人建完规则却在本页找不到。
 */
package li.gkd.app.ui.component

import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable

@Composable
fun RowScope.GkSubscriptionActions(
    matching: Boolean,
    onToggleMatching: () -> Unit,
    onSettings: () -> Unit,
) {
    SjChip(
        text = if (matching) "匹配中" else "已暂停",
        active = matching,
        onClick = onToggleMatching,
    )
    SjChip(text = "设置", onClick = onSettings)
}
