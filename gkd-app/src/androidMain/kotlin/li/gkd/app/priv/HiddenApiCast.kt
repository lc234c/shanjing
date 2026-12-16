@file:Suppress("CAST_NEVER_SUCCEEDS")

package li.gkd.app.priv

import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.AccessibilityServiceInfoHidden
import android.app.UiAutomation
import android.app.UiAutomationHidden
import android.content.pm.PackageInfo

inline val UiAutomationHidden.toPublic
    get() = this as UiAutomation
inline val UiAutomation.toHidden
    get() = this as UiAutomationHidden

inline val AccessibilityServiceInfoHidden.toPublic
    get() = this as AccessibilityServiceInfo
inline val AccessibilityServiceInfo.toHidden
    get() = this as AccessibilityServiceInfoHidden

/**
 * 安全读取 PackageInfo.overlayTarget（隐藏字段）。
 *
 * 为什么不用 `as PackageInfoHidden`：那是 compileOnly 的桩类，运行时不打包，
 * 一旦执行到就 NoClassDefFoundError（应用列表页列到系统应用时必崩）。
 * 这里用反射，读不到就返回 null —— 只是少一个"是否是隐藏应用"的判断，不影响主流程。
 */
val android.content.pm.PackageInfo.safeOverlayTarget: String?
    get() =
        runCatching {
                val field = android.content.pm.PackageInfo::class.java.getDeclaredField("overlayTarget")
                field.isAccessible = true
                field.get(this) as? String
            }
            .getOrNull()
