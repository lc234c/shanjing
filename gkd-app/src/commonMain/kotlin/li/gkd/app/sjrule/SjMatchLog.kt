/*
 * 闪净 —— 基于 gkd-kit/gkd 修改 (GPL-3.0-only)
 *
 * 明鉴引擎匹配日志（1.8.0 可观测性，1.8.0o 起落盘，1.8.0p 起聚合重复未中）。
 *
 * 放在 commonMain，让运行时（androidMain）写入、调试面板（commonMain）读取，
 * 两边不互相依赖。内存环形缓冲 + 磁盘各一份，重启后仍可查；
 * 用 Tab 分隔行文本，编码与词捕 SkipDiag 同款，损坏时按空表启动。
 */
package li.gkd.app.sjrule

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 一条带墙上时间的匹配明细（落盘与展示共用）。 */
data class SjMatchEntry(
    val time: String,
    val detail: SjMatchDetail,
    /** 1.8.0p：连续同键未中合并次数；命中恒为 1。 */
    val repeat: Int = 1,
)

/** 匹配明细环形缓冲。最多保留 200 条，最新在最后。 */
object SjMatchLog {
    private const val CAPACITY = 200
    private const val PERSIST_GAP_MS = 2_000L
    /** 1.8.0p：相同未中明细 1 秒内合并为一条，避免任务组等页面期间刷屏。 */
    private const val AGGREGATE_WINDOW_MS = 1_000L
    private val buffer = ArrayDeque<SjMatchEntry>(CAPACITY)
    private val clock: ThreadLocal<SimpleDateFormat> =
        ThreadLocal.withInitial { SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT) }

    private var store: SjLogStore? = null
    private var lastPersistAt = 0L
    private var lastMissKey = ""
    private var lastMissAt = 0L

    /** 注入磁盘实现并恢复上次记录。只在 Application.onCreate 调一次。 */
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

    private fun aggregateKey(d: SjMatchDetail): String =
        "${d.channel}|${d.stepNo}|${d.ruleSummary}|${d.packageName}|${d.reason}"

    @Synchronized
    fun record(detail: SjMatchDetail) {
        val now = System.currentTimeMillis()
        val time = clock.get()?.format(Date(now)).orEmpty()
        // 命中永不合并；仅连续同键未中在 1 秒窗口内折叠到队尾并累加次数。
        if (!detail.hit) {
            val key = aggregateKey(detail)
            val last = buffer.lastOrNull()
            if (key == lastMissKey && now - lastMissAt <= AGGREGATE_WINDOW_MS &&
                last != null && !last.detail.hit
            ) {
                buffer.removeLast()
                buffer.addLast(last.copy(time = time, repeat = last.repeat + 1))
                lastMissAt = now
                if (now - lastPersistAt >= PERSIST_GAP_MS) {
                    lastPersistAt = now
                    persistLocked()
                }
                return
            }
            lastMissKey = key
            lastMissAt = now
        } else {
            lastMissKey = ""
            lastMissAt = 0L
        }
        if (buffer.size >= CAPACITY) buffer.removeFirst()
        buffer.addLast(SjMatchEntry(time, detail))
        if (now - lastPersistAt >= PERSIST_GAP_MS) {
            lastPersistAt = now
            persistLocked()
        }
    }

    /** 返回最近 [limit] 条，最新在前。 */
    @Synchronized
    fun recent(limit: Int = CAPACITY): List<SjMatchEntry> =
        buffer.takeLast(limit).asReversed()

    @Synchronized
    fun clear() {
        buffer.clear()
        lastPersistAt = 0L
        lastMissKey = ""
        lastMissAt = 0L
        persistLocked()
    }

    private fun persistLocked() {
        val s = store ?: return
        val text = runCatching { encode(buffer.toList()) }.getOrNull() ?: return
        runCatching { s.save(text) }
    }

    // ---------------------------------------------------------------- 磁盘格式

    private fun clean(value: String): String =
        value.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ')

    private fun encode(entries: List<SjMatchEntry>): String =
        entries.joinToString("\n") { (time, d, repeat) ->
            val ev =
                d.evidence.joinToString(",") { "${it.label}@${it.score}@${if (it.hit) 1 else 0}" }
            listOf(
                time,
                d.ruleSummary,
                d.packageName,
                d.activityName.orEmpty(),
                if (d.hit) "1" else "0",
                d.score.toString(),
                d.threshold.toString(),
                d.strength.name,
                d.scanned.toString(),
                ev,
                d.reason,
                d.channel,
                d.stepNo.toString(),
                repeat.toString(),
            ).joinToString("\t") { clean(it) }
        }

    private fun decode(text: String): List<SjMatchEntry> =
        text.lineSequence()
            .filter { it.isNotBlank() }
            .mapNotNull { line ->
                val p = line.split('\t')
                if (p.size < 11) return@mapNotNull null
                val strength =
                    runCatching { SjStrength.valueOf(p[7]) }.getOrDefault(SjStrength.NONE)
                val evidence =
                    if (p[9].isEmpty()) emptyList()
                    else
                        p[9].split(',').mapNotNull { item ->
                            val e = item.split('@')
                            if (e.size < 3) return@mapNotNull null
                            SjEvidenceLine(e[0], e[1].toIntOrNull() ?: 0, e[2] == "1")
                        }
                SjMatchEntry(
                    time = p[0],
                    detail =
                        SjMatchDetail(
                            ruleSummary = p[1],
                            packageName = p[2],
                            activityName = p[3].takeIf { it.isNotEmpty() },
                            hit = p[4] == "1",
                            score = p[5].toIntOrNull() ?: 0,
                            threshold = p[6].toIntOrNull() ?: 0,
                            strength = strength,
                            scanned = p[8].toIntOrNull() ?: 0,
                            evidence = evidence,
                            reason = p[10],
                            channel = p.getOrNull(11).orEmpty().ifEmpty { "rule" },
                            stepNo = p.getOrNull(12)?.toIntOrNull() ?: 0,
                        ),
                    repeat = (p.getOrNull(13)?.toIntOrNull() ?: 1).coerceAtLeast(1),
                )
            }
            .toList()
}
