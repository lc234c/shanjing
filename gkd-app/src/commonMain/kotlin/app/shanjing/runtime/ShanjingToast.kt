/*
 * 闪净 —— 自有运行时层（第二步：逐模块替换上游依赖）
 *
 * 模块 2：Toast 提示
 * ------------------------------------------------------------------
 * 上游 li.gkd.app.util.ToastUtils 依赖 applicationScope()（上游 App 全局单例）
 * 与 showPlatformToast 的 expect/actual（含 MainActivityVisibility 上游可见性状态）。
 * 闪净自有页面的提示此前直接 import 它，构成对上游的依赖。
 *
 * 本文件提供等价的自有实现：
 *  - 用自有 MainScope 在主线程弹出（等价于上游 applicationScope + Dispatchers.Main）
 *  - 平台 toast 做成自有 expect/actual（android 侧直接用 Toaster，jvm 侧 no-op）
 *  - 保留 forced / delayMillis / @CallSite loc 签名，行为与上游一致
 *
 * 上游代码仍继续使用上游 ToastUtils，两者并存互不冲突——这是「逐模块替换、
 * 每步保持可编译」的预期中间状态。
 */
package app.shanjing.runtime

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import li.songe.codeorigin.CallSite

/** 自有 Toast 提示，等价于上游 li.gkd.app.util.ToastUtils.show。 */
object ShanjingToast {
    private val scope = MainScope()

    fun show(
        text: CharSequence,
        forced: Boolean = false,
        delayMillis: Long = 0L,
        @CallSite loc: String = "",
    ) {
        scope.launch(Dispatchers.Main.immediate) {
            if (delayMillis > 0) delay(delayMillis)
            showShanjingPlatformToast(text, forced)
        }
    }
}

/** 自有平台 toast，各平台 actual 实现。 */
expect fun showShanjingPlatformToast(text: CharSequence, forced: Boolean)
