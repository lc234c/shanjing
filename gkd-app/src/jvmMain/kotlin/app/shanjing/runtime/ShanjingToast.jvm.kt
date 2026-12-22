/*
 * 闪净自有 Toast 的 JVM（桌面）实现：no-op。
 * 桌面端不进 APK；自有页面若在桌面端触发提示，静默忽略即可。
 */
package app.shanjing.runtime

actual fun showShanjingPlatformToast(text: CharSequence, forced: Boolean) {
    // 桌面端无 Toast 概念，静默忽略
}
