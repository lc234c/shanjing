/*
 * 闪净 —— 自有功能「闪净一指」· 任务组执行历史
 *
 * 记录任务组每一步的推进、重试、跳过与超时原因。以前这些只写 Log.d，
 * 用户无从知道「签到组为什么今天没跑完」。现与明鉴匹配日志同款：
 * 内存环形缓冲 + 磁盘各一份，重启可查，调试面板展示。
 */
package app.shanjing.finger

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import li.gkd.app.sjrule.SjLogStore

/** 任务组执行历史的一条记录。 */
data class SjGroupRunEntry(
    val time: String,
    val appId: String,
    val groupName: String,
    /** 当前步骤序号（1 起）；组级事件为 0 */
    val step: Int = 0,
    val stepCount: Int = 0,
    /** start / step / retry / skip / timeout / fail / done */
    val stage: String,
    val detail: String = "",
)

object SjGroupRunLog {
    private const val CAPACITY = 120
    private const val PERSIST_GAP_MS = 2_000L
    private val buffer = ArrayDeque<SjGroupRunEntry>(CAPACITY)
    private val clock: ThreadLocal<SimpleDateFormat> =
        ThreadLocal.withInitial { SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT) }

    private var store: SjLogStore? = null
    private var lastPersistAt = 0L

    fun attach(store: SjLogStore) {
        this.store = store
        val text = runCatching { store.load() }.getOrNull() ?: return
        val restored = runCatching { decode(text) }.getOrElse { emptyList() }
        if (restored.isEmpty()) return
        synchronized(buffer) {
            buffer.clear()
            restored.takeLast(CAPACITY).forEach { buffer.addLast(it) }
        }
    }

    @Synchronized
    fun record(
        appId: String,
        groupName: String,
        stage: String,
        step: Int = 0,
        stepCount: Int = 0,
        detail: String = "",
    ) {
        val now = System.currentTimeMillis()
        if (buffer.size >= CAPACITY) buffer.removeFirst()
        buffer.addLast(
            SjGroupRunEntry(
                time = clock.get().format(Date(now)),
                appId = appId,
                groupName = groupName,
                step = step,
                stepCount = stepCount,
                stage = stage,
                detail = detail,
            )
        )
        if (now - lastPersistAt >= PERSIST_GAP_MS) {
            lastPersistAt = now
            persistLocked()
        }
    }

    /** 返回最近 [limit] 条，最新在前。 */
    @Synchronized
    fun recent(limit: Int = CAPACITY): List<SjGroupRunEntry> =
        buffer.takeLast(limit).asReversed()

    @Synchronized
    fun clear() {
        buffer.clear()
        lastPersistAt = 0L
        persistLocked()
    }

    private fun persistLocked() {
        val s = store ?: return
        val text = runCatching { encode(buffer.toList()) }.getOrNull() ?: return
        runCatching { s.save(text) }
    }

    private fun clean(value: String): String =
        value.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ')

    private fun encode(entries: List<SjGroupRunEntry>): String =
        entries.joinToString("\n") { e ->
            listOf(
                e.time,
                e.appId,
                e.groupName,
                e.step.toString(),
                e.stepCount.toString(),
                e.stage,
                e.detail,
            ).joinToString("\t") { clean(it) }
        }

    private fun decode(text: String): List<SjGroupRunEntry> =
        text.lineSequence()
            .filter { it.isNotBlank() }
            .mapNotNull { line ->
                val p = line.split('\t')
                if (p.size < 6) return@mapNotNull null
                SjGroupRunEntry(
                    time = p[0],
                    appId = p[1],
                    groupName = p[2],
                    step = p[3].toIntOrNull() ?: 0,
                    stepCount = p[4].toIntOrNull() ?: 0,
                    stage = p[5],
                    detail = p.getOrNull(6).orEmpty(),
                )
            }
            .toList()
}
