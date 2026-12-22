/*
 * 闪净 —— 自有运行时层（第二步：逐模块替换上游依赖）
 *
 * 模块 1：协程基础设施
 * ------------------------------------------------------------------
 * 上游 li.gkd.app.appScope 定义在 App.kt（Application 全局单例），
 * li.gkd.app.util.launchLogged 是带异常日志的协程启动器。
 * 闪净自有代码（悬浮球 / 框选 / 认词记录）此前直接 import 这两个上游符号，
 * 构成对上游 Application 单例的直接耦合。
 *
 * 本文件提供等价的自有实现，签名与上游保持一致（含 @CallSite 编译器注解，
 * 以保留调用点定位能力），仅把日志输出从上游 LogUtils 换成 android.util.Log。
 * 自有代码改 import 到本包后，即切断对上述上游符号的直接依赖。
 *
 * 注意：上游代码仍继续使用 li.gkd.app.appScope / li.gkd.app.util.launchLogged，
 * 两者并存互不冲突——这是「逐模块替换、每步保持可编译」的预期中间状态。
 */
package app.shanjing.runtime

import android.util.Log
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import li.songe.codeorigin.CallSite

/** 闪净自有全局协程作用域，等价于上游 li.gkd.app.appScope。 */
val appScope by lazy { MainScope() }

/** 闪净自有带异常日志的协程启动器，等价于上游 li.gkd.app.util.launchLogged。 */
fun CoroutineScope.launchLogged(
    context: CoroutineContext = EmptyCoroutineContext,
    start: CoroutineStart = CoroutineStart.DEFAULT,
    @CallSite loc: String = "",
    block: suspend CoroutineScope.() -> Unit,
) =
    launch(context, start) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("ShanjingCoroutines", "launchLogged error$loc", e)
        }
    }
