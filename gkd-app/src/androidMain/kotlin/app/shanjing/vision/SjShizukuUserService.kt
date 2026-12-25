/*
 * 闪净 —— Shizuku 公开 UserService（1.8.2a M3）
 *
 * 由 Shizuku.bindUserService 绑定后在 Shizuku 授权进程里运行，用公开
 * Messenger 协议返回 screencap -p 的 PNG 字节；不使用隐藏 API 反射或 native hook。
 */
package app.shanjing.vision

import android.app.Service
import android.content.Intent
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger

class SjShizukuUserService : Service() {
    private val handler =
        Handler(Looper.getMainLooper()) { msg ->
            if (msg.what == MSG_CAPTURE) {
                val reply = Message.obtain().apply { what = MSG_RESULT }
                val png =
                    runCatching {
                        Runtime.getRuntime()
                            .exec(arrayOf("sh", "-c", "screencap -p"))
                            .inputStream.use { it.readBytes() }
                    }.getOrNull()
                if (png != null && png.isNotEmpty()) reply.data.putByteArray(KEY_PNG, png)
                runCatching { msg.replyTo?.send(reply) }
            }
            true
        }
    private val messenger = Messenger(handler)

    override fun onBind(intent: Intent?): IBinder = messenger.binder

    companion object {
        const val MSG_CAPTURE = 1
        const val MSG_RESULT = 2
        const val KEY_PNG = "png"
    }
}
