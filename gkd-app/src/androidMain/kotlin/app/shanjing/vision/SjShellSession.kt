/*
 * 闪净 —— 自有常驻 shell 会话（1.8.2a M3）
 *
 * 一次 fork 长期复用，命令结束追加 `echo SJ_EXIT_MARKER:$?` 回传退出码，
 * 高频 dumpsys / settings get / screencap 免去每次起进程。
 *
 * 安全与健壮性：
 *   · synchronized 串行，防止并发写同一个 stdin 造成输出错位；
 *   · 读超时即关闭并重建进程，绝不让调用方永久挂死；
 *   · 命令禁止包含 marker 字面量，防止输出伪造退出码；
 *   · 通道切换先 exit() 再重建，不保留双通道；
 *   · 所有通道均为用户主动授权，不触碰隐藏 API 反射。
 */
package app.shanjing.vision

import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.concurrent.TimeUnit

data class SjShellResult(val exitCode: Int, val output: String, val costMs: Long)

class SjShellSession(private val shell: String) {
    val shellName: String get() = shell

    companion object {
        private const val MARKER = "SJ_EXIT_MARKER:"
        private const val MAX_OUTPUT_CHARS = 8 * 1024 * 1024
    }

    @Volatile private var process: Process? = null
    private var stdin: BufferedWriter? = null
    private var stdout: BufferedReader? = null

    private val lock = Any()

    @Volatile var lastError = ""
        private set

    fun alive(): Boolean =
        synchronized(lock) {
            val p = process ?: return false
            p.isAlive
        }

    /** 执行一条命令；读超时失败时自动关闭进程，下次调用重建。 */
    fun exec(command: String, timeoutMs: Long = 3_000L): SjShellResult? =
        synchronized(lock) {
            if (command.contains(MARKER) || command.contains('\n')) {
                lastError = "命令包含禁止字符"
                return null
            }
            val start = System.currentTimeMillis()
            val p = ensureProcess()
            if (p == null) {
                lastError = "无法启动 $shell 会话"
                return null
            }
            val writer = stdin ?: return null
            val reader = stdout ?: return null
            try {
                writer.write(command)
                writer.write("; echo $MARKER\$?\n")
                writer.flush()

                val sb = StringBuilder()
                val deadline = start + timeoutMs.coerceIn(500L, 15_000L)
                var code: Int? = null
                while (true) {
                    val remaining = deadline - System.currentTimeMillis()
                    if (remaining <= 0) {
                        lastError = "读取超时 ${timeoutMs}ms"
                        closeLocked()
                        return null
                    }
                    // 用线程+wait 无法逐行限时，这里用 ready() 轮询，避免阻塞读卡死
                    if (!reader.ready()) {
                        Thread.sleep(10)
                        continue
                    }
                    val line = reader.readLine() ?: break
                    if (line.startsWith(MARKER)) {
                        code = line.removePrefix(MARKER).trim().toIntOrNull() ?: -1
                        break
                    }
                    if (sb.length < MAX_OUTPUT_CHARS) {
                        if (sb.isNotEmpty()) sb.append('\n')
                        sb.append(line)
                    }
                }
                if (code == null) {
                    lastError = "进程提前结束或退出码丢失"
                    closeLocked()
                    return null
                }
                lastError = ""
                SjShellResult(code, sb.toString(), System.currentTimeMillis() - start)
            } catch (t: Throwable) {
                lastError = "会话异常：${t.javaClass.simpleName}"
                closeLocked()
                null
            }
        }

    /** 显式退出并释放进程，通道切换前调用。 */
    fun exit() =
        synchronized(lock) {
            closeLocked()
        }

    private fun ensureProcess(): Process? {
        process?.takeIf { it.isAlive }?.let { return it }
        closeLocked()
        return try {
            val p =
                ProcessBuilder(shell)
                    .redirectErrorStream(true)
                    .start()
            stdin = BufferedWriter(OutputStreamWriter(p.outputStream, Charsets.UTF_8))
            stdout = BufferedReader(InputStreamReader(p.inputStream, Charsets.UTF_8))
            process = p
            p
        } catch (t: Throwable) {
            lastError = "启动失败：${t.javaClass.simpleName}"
            closeLocked()
            null
        }
    }

    private fun closeLocked() {
        runCatching { stdin?.write("exit\n"); stdin?.flush() }
        runCatching { stdin?.close() }
        runCatching { stdout?.close() }
        process?.let { p ->
            runCatching { p.destroy() }
            if (!p.waitFor(300, TimeUnit.MILLISECONDS)) {
                runCatching { p.destroyForcibly() }
            }
        }
        stdin = null
        stdout = null
        process = null
    }
}
