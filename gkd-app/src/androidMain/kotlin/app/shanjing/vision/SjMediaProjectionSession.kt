/*
 * 闪净 —— 自有 MediaProjection 取帧会话（1.8.2a M3）
 *
 * 由用户在系统授权面板主动开启；每次会话授权，退出或撤销后立即释放。
 * 只取最新一帧成 ARGB_8888 软位图，不落盘、不上传；Android 14+ 若系统
 * 要求前台服务而我们未持有，捕获失败并自动降级回无障碍通道。
 */
package app.shanjing.vision

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.view.Display
import java.lang.ref.SoftReference

object SjMediaProjectionSession {
    private const val MAX_STALE_MS = 1_500L

    @Volatile private var projection: MediaProjection? = null
    @Volatile private var display: VirtualDisplay? = null
    @Volatile private var reader: ImageReader? = null
    @Volatile private var softFrame: SoftReference<Bitmap>? = null
    @Volatile private var lastAt = 0L
    @Volatile var lastError = ""
        private set

    fun active(): Boolean = projection != null && display != null

    fun start(context: Context, resultCode: Int, data: Intent): Boolean {
        stop()
        return try {
            val manager = context.getSystemService(MediaProjectionManager::class.java)
            val p = manager.getMediaProjection(resultCode, data) ?: return false
            val metrics = context.resources.displayMetrics
            val w = metrics.widthPixels
            val h = metrics.heightPixels
            val r =
                ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2).apply {
                    setOnImageAvailableListener({ imageReader ->
                        val image = imageReader.acquireLatestImage() ?: return@setOnImageAvailableListener
                        try {
                            val plane = image.planes[0]
                            val buffer = plane.buffer
                            val rowBytes = ByteArray(plane.rowStride)
                            val pixels = IntArray(w * h)
                            for (y in 0 until h) {
                                buffer.position(y * plane.rowStride)
                                buffer.get(rowBytes, 0, plane.rowStride)
                                val rowOffset = y * w
                                for (x in 0 until w) {
                                    val i = x * 4
                                    val red = rowBytes[i].toInt() and 0xFF
                                    val green = rowBytes[i + 1].toInt() and 0xFF
                                    val blue = rowBytes[i + 2].toInt() and 0xFF
                                    val alpha = rowBytes[i + 3].toInt() and 0xFF
                                    pixels[rowOffset + x] =
                                        (alpha shl 24) or (red shl 16) or (green shl 8) or blue
                                }
                            }
                            val bmp = Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
                            softFrame = SoftReference(bmp)
                            lastAt = System.currentTimeMillis()
                            lastError = ""
                        } catch (t: Throwable) {
                            lastError = "取帧异常：${t.javaClass.simpleName}"
                        } finally {
                            runCatching { image.close() }
                        }
                    }, null)
                }
            val vd =
                p.createVirtualDisplay(
                    "shanjing-vision",
                    w, h, metrics.densityDpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    r.surface, null, null,
                )
            projection = p
            reader = r
            display = vd
            p.registerCallback(
                object : MediaProjection.Callback() {
                    override fun onStop() {
                        stop()
                    }
                },
                null,
            )
            true
        } catch (t: Throwable) {
            lastError = "MediaProjection 启动失败：${t.javaClass.simpleName}"
            stop()
            false
        }
    }

    fun capture(): Bitmap? {
        val frame = softFrame?.get() ?: return null
        if (frame.isRecycled || System.currentTimeMillis() - lastAt > MAX_STALE_MS) return null
        return frame.copy(Bitmap.Config.ARGB_8888, false)
    }

    fun stop() {
        runCatching { display?.release() }
        runCatching { reader?.close() }
        runCatching { projection?.stop() }
        display = null
        reader = null
        projection = null
        softFrame = null
        lastAt = 0L
    }
}
