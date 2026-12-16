package li.gkd.app.ui.theme

import androidx.activity.ComponentActivity
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import li.gkd.app.app
import li.gkd.app.settings.SettingsRepository

fun ComponentActivity.installThemedSplashScreen() {
    val defaultTheme = packageManager.getActivityInfo(componentName, 0).themeResource

    fun themeId(darkTheme: Boolean?): Int =
        when (darkTheme) {
            false -> app.splashScreenLightTheme
            true -> app.splashScreenNightTheme
            // Zero clears the system override and restores the manifest theme.
            null -> 0
        }

    val settings = SettingsRepository.settings
    val initialTheme = themeId(false)
    // Apply the same resources to the compatibility splash and its handoff to the Activity.
    setTheme(initialTheme.takeUnless { it == 0 } ?: defaultTheme)
    installSplashScreen()
}
