/*
 * 闪净 —— 基于 gkd-kit/gkd 修改 (GPL-3.0-only)
 *
 * 语言：固定简体中文。
 *
 * 2026-11-29 精简：不再跟随系统语言、也不再提供切换入口。
 * 原来的实现要读系统 LocaleManager、写迁移标记、处理旧偏好迁移，
 * 还有两条分支会在启动时反复改 Resources 配置 —— 全部去掉。
 */
package li.gkd.app.settings

import android.app.LocaleManager
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import li.gkd.app.app
import li.gkd.app.appScope
import li.gkd.app.notif.NotificationChannels
import li.gkd.app.notif.NotificationDispatcher
import priv.kit.ui.PrivilegeUi

private val FIXED_LOCALE = Locale.SIMPLIFIED_CHINESE

/** 启动时调用，固定中文。保留函数名以免改动调用点。 */
fun syncSystemLanguage() = applyAppLanguage(null)

actual fun applyAppLanguage(languageTag: String?) {
    appScope.launch(Dispatchers.Default) {
        if (Build.VERSION.SDK_INT >= 33) {
            runCatching {
                val manager = app.getSystemService(LocaleManager::class.java)
                manager.applicationLocales = LocaleList.forLanguageTags("zh-CN")
            }
        } else {
            runCatching {
                val config =
                    Configuration(app.resources.configuration).apply {
                        setLocale(FIXED_LOCALE)
                    }
                @Suppress("DEPRECATION")
                app.resources.updateConfiguration(config, app.resources.displayMetrics)
            }
        }
        val changed = AppLanguage.locale.value != FIXED_LOCALE
        AppLanguage.applyLocale(FIXED_LOCALE)
        PrivilegeUi.setLocale(FIXED_LOCALE)
        if (changed) {
            NotificationChannels.initialize()
            NotificationDispatcher.refreshForegroundLanguages()
        }
    }
}
