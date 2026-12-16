/*
 * 闪净 —— 基于 gkd-kit/gkd 修改 (GPL-3.0-only)
 *
 * 为什么需要这个文件：
 *   `gkd-hidden-api` 是 compileOnly 的桩类（android.app.AppOpsManagerHidden），
 *   运行时**不存在**，也从来没被包进 APK。一旦代码里保留了对它的直接引用，
 *   执行到那行就会 NoClassDefFoundError（2.2.8 的崩溃就是这么来的）。
 *
 * 所以这里把它换成两样东西：
 *   · op 字符串用字面量（它本来就是协议字符串，稳定不变）
 *   · op 整数用反射从真实的 AppOpsManager 上取，取不到就跳过，绝不硬编码
 */
package li.gkd.app.permission

import android.app.AppOpsManager

object AppOpsCompat {
    /** 无障碍开关的 appops 名字 */
    const val OPSTR_ACCESS_ACCESSIBILITY = "android:access_accessibility"

    /** 受限设置（API 34） */
    const val OPSTR_ACCESS_RESTRICTED_SETTINGS = "android:access_restricted_settings"

    /** 特殊用途前台服务（API 34） */
    const val OPSTR_FOREGROUND_SERVICE_SPECIAL_USE = "android:foreground_service_special_use"

    /**
     * 取 op 整数码。真实框架里这些字段大部分是 @hide，
     * 用反射读，读不到说明这版系统没有这个概念，返回 -1 让调用方跳过。
     */
    fun intOp(name: String): Int {
        runCatching {
                val field = AppOpsManager::class.java.getField(name)
                field.isAccessible = true
                return field.getInt(null)
            }
            .onFailure { return -1 }
        return -1
    }
}
