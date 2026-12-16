package li.gkd.app.ui.platform

import androidx.compose.runtime.Composable
import li.gkd.app.platform.PlatformResult

@Composable expect fun privilegeAvailable(): Boolean

/** Null until the system has reported its battery optimization setting. */
@Composable expect fun ignoresBatteryOptimizations(): Boolean?

@Composable expect fun RefreshPermissions()

expect fun openAppDetails()

/** Success indicates whether a launcher activity was found and handed to the OS. */
expect fun UiHost.launchApp(appId: String): PlatformResult<Boolean>

expect suspend fun openRecents()

expect fun openA11ySettings()

expect fun switchAutomator()

/**
 * 当场重查「写入安全设置」权限，返回最新结果。
 *
 * 页面里的 platform 状态是快照，权限刚在别处（Shizuku / adb）授予后不会立刻反映，
 * 直接用快照判断会把「已授权」误判成「没授权」。
 */
expect fun refreshWriteSecureSettings(): Boolean

expect fun dynamicColorAvailable(): Boolean
