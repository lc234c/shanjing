/*
 * 闪净 —— 自有截图通道与特权会话（1.8.2a M3）
 *
 * 四态通道：无障碍（默认）/ MediaProjection / Shizuku / Root，全部默认关闭或
 * 需用户主动授权；切换时先 exit() 再重建，不保留双通道；任一通道失效自动
 * 降级回无障碍，并在诊断里写明原因。
 *
 * 边界：全部写在闪净自有代码，不动 GKD 上游 PrivilegeContext / CompatScreenshot；
 * 不使用隐藏 API 反射、native hook 或任何破解绕过。
 */
package app.shanjing.vision

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import li.gkd.app.app
import li.gkd.app.settings.SettingsRepository
import rikka.shizuku.Shizuku

object SjPrivilegeChannel {
    private var shellSession: SjShellSession? = null
    @Volatile private var lastDiagnostic = "无障碍通道"

    fun diagnostic(): String {
        val cfg = SjVisionStore.snapshot()
        val shell = shellSession?.let { if (it.alive()) "常驻shell在线" else "常驻shell离线" } ?: "常驻shell未开"
        val mp = if (SjMediaProjectionSession.active()) "录屏在线" else "录屏未开"
        val useA11y = SettingsRepository.settings.value.useA11y
        return "通道=${cfg.effectiveChannelName(useA11y)} · $shell · $mp · $lastDiagnostic"
    }

    /** 切换为手动通道：先退出旧会话，再更新配置并关闭跟随，避免双通道并存。 */
    fun switchChannel(target: Int): Boolean {
        if (target !in 0..3) return false
        exitSessions()
        SjVisionStore.update { it.copy(channel = target, channelFollowMode = false, shellEnabled = false) }
        lastDiagnostic = "已切至 ${SjVisionStore.snapshot().effectiveChannelName(SettingsRepository.settings.value.useA11y)}"
        return true
    }

    /** 恢复「跟随点击方式」：自动对齐点击注入与取帧，不再需要手动同步两处。 */
    fun restoreFollow() {
        exitSessions()
        SjVisionStore.update { it.copy(channelFollowMode = true, shellEnabled = false) }
        lastDiagnostic = "已恢复跟随点击方式（${SjVisionStore.snapshot().effectiveChannelName(SettingsRepository.settings.value.useA11y)}）"
    }

    /** 失效降级回无障碍并持久化，同时关闭跟随，避免反复失败。 */
    fun degradeToA11y(reason: String) {
        exitSessions()
        SjVisionStore.update {
            it.copy(
                channel = SjVisionConfig.CHANNEL_A11Y,
                channelFollowMode = false,
                shellEnabled = false,
            )
        }
        lastDiagnostic = "已降级回无障碍：$reason"
    }

    fun exitSessions() {
        shellSession?.exit()
        shellSession = null
        SjMediaProjectionSession.stop()
    }

    /** 常驻 shell 文本命令入口（仅在用户开启常驻 shell 时复用）。 */
    fun shellExec(command: String, timeoutMs: Long = 3_000L): SjShellResult? {
        val cfg = SjVisionStore.snapshot()
        return activeShell(cfg)?.exec(command, timeoutMs)
    }

    private fun activeShell(cfg: SjVisionConfig): SjShellSession? {
        if (!cfg.shellEnabled) return null
        val expected =
            if (cfg.effectiveChannel(SettingsRepository.settings.value.useA11y) == SjVisionConfig.CHANNEL_ROOT) "su" else "sh"
        val current = shellSession
        if (current != null && current.alive() && current.shellName == expected) return current
        current?.exit()
        val created = SjShellSession(expected)
        shellSession = created
        return created
    }

    /** 统一取帧入口。任何特权通道失败都降级回无障碍，绝不静默失败。 */
    suspend fun capture(
        service: AccessibilityService,
        fresh: Boolean = false,
    ): Bitmap? =
        withContext(Dispatchers.IO) {
            val cfg = SjVisionStore.snapshot()
            val effective = cfg.effectiveChannel(SettingsRepository.settings.value.useA11y)
            when (effective) {
                SjVisionConfig.CHANNEL_MEDIA_PROJECTION -> {
                    val bmp = SjMediaProjectionSession.capture()
                    if (bmp != null) {
                        lastDiagnostic = "MediaProjection 取帧成功"
                        bmp
                    } else {
                        val reason = SjMediaProjectionSession.lastError.ifEmpty { "会话未授权或已结束" }
                        degradeToA11y(reason)
                        if (fresh) SjFrameProvider.captureFresh(service) else SjFrameProvider.captureA11y(service)
                    }
                }
                SjVisionConfig.CHANNEL_SHIZUKU -> {
                    val bmp = captureByShizuku(cfg.shellTimeoutMs)
                    if (bmp != null) {
                        lastDiagnostic = "Shizuku 特权截图成功"
                        bmp
                    } else {
                        degradeToA11y("Shizuku 不可用")
                        if (fresh) SjFrameProvider.captureFresh(service) else SjFrameProvider.captureA11y(service)
                    }
                }
                SjVisionConfig.CHANNEL_ROOT -> {
                    val bmp = captureByRoot(cfg.shellTimeoutMs)
                    if (bmp != null) {
                        lastDiagnostic = "Root 特权截图成功"
                        bmp
                    } else {
                        degradeToA11y("Root 不可用")
                        if (fresh) SjFrameProvider.captureFresh(service) else SjFrameProvider.captureA11y(service)
                    }
                }
                else -> {
                    if (fresh) SjFrameProvider.captureFresh(service) else SjFrameProvider.captureA11y(service)
                }
            }
        }

    private suspend fun captureByShizuku(timeoutMs: Long): Bitmap? =
        runCatching {
            if (!shizukuAvailable()) return null
            val latch = CountDownLatch(1)
            var result: ByteArray? = null
            val replyMessenger =
                Messenger(
                    Handler(Looper.getMainLooper()) { msg ->
                        if (msg.what == SjShizukuUserService.MSG_RESULT) {
                            result = msg.data.getByteArray(SjShizukuUserService.KEY_PNG)
                            latch.countDown()
                        }
                        true
                    },
                )
            val binding = CompletableDeferred<IBinder>()
            val connection =
                object : ServiceConnection {
                    override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                        if (binder != null) binding.complete(binder)
                        else binding.completeExceptionally(IllegalStateException("Shizuku binder null"))
                    }

                    override fun onServiceDisconnected(name: ComponentName?) {
                        binding.completeExceptionally(IllegalStateException("Shizuku service disconnected"))
                    }
                }
            val args =
                Shizuku.UserServiceArgs(
                    ComponentName(app.packageName, SjShizukuUserService::class.java.name),
                ).daemon(false)
                    .processNameSuffix("shanjing-vision")
                    .version(1)
            Shizuku.bindUserService(args, connection)
            val binder = withTimeoutOrNull(8_000L) { binding.await() } ?: return null
            try {
                val req =
                    Message.obtain().apply {
                        what = SjShizukuUserService.MSG_CAPTURE
                        replyTo = replyMessenger
                    }
                Messenger(binder).send(req)
                if (!latch.await(timeoutMs.coerceIn(1_000L, 15_000L), TimeUnit.MILLISECONDS)) return null
                val bytes = result ?: return null
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            } finally {
                runCatching { Shizuku.unbindUserService(args, connection, true) }
            }
        }.getOrNull()

    private fun captureByRoot(timeoutMs: Long): Bitmap? =
        runCatching {
            val process = ProcessBuilder("su", "-c", "screencap -p")
                .redirectErrorStream(false)
                .start()
            val bytes = process.inputStream.use { it.readBytes() }
            val finished = process.waitFor(timeoutMs.coerceIn(1_000L, 15_000L), java.util.concurrent.TimeUnit.MILLISECONDS)
            if (!finished) {
                process.destroyForcibly()
                return null
            }
            if (process.exitValue() != 0 || bytes.isEmpty()) return null
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }.getOrNull()

    fun shizukuAvailable(): Boolean =
        runCatching {
            Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)

    fun shizukuNeedsPermission(): Boolean =
        runCatching {
            Shizuku.pingBinder() && Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)

    fun requestShizukuPermission(code: Int = 1024) {
        runCatching {
            if (Shizuku.pingBinder()) Shizuku.requestPermission(code)
        }
    }
}
