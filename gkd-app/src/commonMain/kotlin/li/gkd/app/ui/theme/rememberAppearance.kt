package li.gkd.app.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

/**
 * 固定外观：浅色 + 应用自有配色。
 *
 * 闪净不再提供主题/取色开关（2026-11-29 精简），
 * 这里直接返回常量，避免整套外观流在主线程上跟着设置变化重组。
 */
@Composable
fun rememberAppearance(): androidx.compose.runtime.State<AppearanceState> =
    remember { androidx.compose.runtime.mutableStateOf(AppearanceState(false, false)) }
