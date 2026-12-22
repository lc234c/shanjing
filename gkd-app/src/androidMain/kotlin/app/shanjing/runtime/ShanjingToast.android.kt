/*
 * 闪净自有 Toast 的 Android 实现。
 * 直接用 Toaster（第三方库 com.github.getActivity:Toaster，api 依赖已可用），
 * 不经过上游 MainActivityVisibility 判断——自有提示均在用户交互前台场景触发，
 * 提示行为等价且彻底摆脱上游依赖。
 */
package app.shanjing.runtime

import com.hjq.toast.Toaster

actual fun showShanjingPlatformToast(text: CharSequence, forced: Boolean) {
    Toaster.show(text)
}
