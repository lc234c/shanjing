/*
 * 闪净 —— 自有视觉识别基础设施（M0 截图链路加固）
 *
 * 上游 A11yService.screenshot() 直接把 takeScreenshot 返回的 hardwareBuffer
 * 包成硬件位图交给调用方，且 finally 里立刻 close 了 buffer；任何读像素的
 * 消费方（找色 / 找图 / OCR / 采集器）都会抛 IllegalStateException 或读到
 * 已释放内存。这里统一 copy 成可读的 ARGB_8888 软位图，并补 SoftReference
 * 帧缓存与失败回退上一帧。
 *
 * 边界：
 *   · 全部为闪净自有实现，不修改 GKD 上游识别引擎与匹配循环；
 *   · 绝不在主线程 runBlocking 取帧，只通过 takeScreenshot 回调 suspend；
 *   · 整屏位图只在内存里流转，不落盘、不上传；息屏与服务销毁时清理缓存。
 */
package app.shanjing.vision

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.view.Display
import java.lang.ref.SoftReference
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import li.gkd.app.util.AndroidTarget

object SjFrameProvider {
    /** 失败回退上一帧的最大年龄；超过就宁可返回 null，避免拿过时画面误触 */
    private const val MAX_STALE_MS = 1_500L

    @Volatile private var softFrame: SoftReference<Bitmap>? = null
    @Volatile private var lastGoodAt = 0L
    @Volatile private var lastError = ""
    @Volatile private var attempts = 0L
    @Volatile private var failures = 0L

    /**
     * 取一帧可读位图。正常返回新帧；失败时在 [MAX_STALE_MS] 内回退上一帧。
     * 供上游 screenshot() 与像素证据共用，返回的是调用方可安全 getPixels 的软位图。
     */
    suspend fun captureA11y(service: AccessibilityService): Bitmap? {
        val fresh = captureFresh(service)
        if (fresh != null) return fresh
        return cachedIfFresh()
    }

    /** 强制取新帧（采集器 / 模板抓取用），不做失败回退。 */
    suspend fun captureFresh(service: AccessibilityService): Bitmap? {
        attempts++
        if (!AndroidTarget.R) {
            lastError = "系统版本不支持无障碍 takeScreenshot"
            failures++
            return null
        }
        val frame =
            suspendCancellableCoroutine<Bitmap?> { cont ->
                try {
                    service.takeScreenshot(
                        Display.DEFAULT_DISPLAY,
                        service.application.mainExecutor,
                        object : AccessibilityService.TakeScreenshotCallback {
                            override fun onFailure(errorCode: Int) {
                                lastError = "takeScreenshot 失败 errorCode=$errorCode"
                                failures++
                                if (cont.isActive) cont.resume(null)
                            }

                            override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                                var hardwareBitmap: Bitmap? = null
                                try {
                                    if (!cont.isActive) return
                                    hardwareBitmap =
                                        Bitmap.wrapHardwareBuffer(
                                            screenshot.hardwareBuffer,
                                            screenshot.colorSpace,
                                        )
                                    val copy =
                                        hardwareBitmap?.copy(Bitmap.Config.ARGB_8888, false)
                                    if (copy != null) {
                                        lastError = ""
                                        if (cont.isActive) cont.resume(copy)
                                    } else {
                                        lastError = "硬件位图 copy 失败"
                                        failures++
                                        if (cont.isActive) cont.resume(null)
                                    }
                                } catch (t: Throwable) {
                                    lastError = "硬件位图转换异常：${t.javaClass.simpleName}"
                                    failures++
                                    if (cont.isActive) cont.resume(null)
                                } finally {
                                    runCatching { hardwareBitmap?.recycle() }
                                    runCatching { screenshot.hardwareBuffer.close() }
                                }
                            }
                        },
                    )
                } catch (t: Throwable) {
                    lastError = "takeScreenshot 调用异常：${t.javaClass.simpleName}"
                    failures++
                    if (cont.isActive) cont.resume(null)
                }
            }
        if (frame != null) remember(frame)
        return frame
    }

    /** 记住最近一帧（SoftReference，内存紧张时由 GC 回收）。 */
    fun remember(frame: Bitmap) {
        softFrame = SoftReference(frame)
        lastGoodAt = System.currentTimeMillis()
    }

    /** 取缓存帧；超过 [MAX_STALE_MS] 或已被 GC 回收时返回 null。 */
    fun cachedIfFresh(): Bitmap? {
        val frame = softFrame?.get() ?: return null
        if (System.currentTimeMillis() - lastGoodAt > MAX_STALE_MS) return null
        return if (frame.isRecycled) null else frame
    }

    /** 返回缓存帧（不检查时效），供诊断展示用。 */
    fun cached(): Bitmap? = softFrame?.get()?.takeIf { !it.isRecycled }

    fun clear() {
        softFrame = null
        lastGoodAt = 0L
        lastError = ""
    }

    fun diagnostic(): String =
        "无障碍取帧 成功=${attempts - failures} 失败=$failures " +
            "缓存=${if (cachedIfFresh() != null) "有效" else "无"} " +
            (lastError.takeIf { it.isNotEmpty() }?.let { " · $it" } ?: "")
}
