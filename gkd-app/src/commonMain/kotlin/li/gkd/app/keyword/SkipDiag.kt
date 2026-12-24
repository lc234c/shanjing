/*
 * 闪净 —— 基于 gkd-kit/gkd 修改 (GPL-3.0-only)
 *
 * 词捕的决策记录（诊断用）。
 *
 * 引擎每次"找按钮"都会在这里留一条：找到了什么、为什么没点、点了用哪种通道、
 * 点完有没有生效。环形缓冲最多 200 条，进程内存 + 磁盘各一份：内存给界面读，
 * 磁盘保证重启后还能回答「昨天那个应用为什么没跳过」。
 *
 * 放在 commonMain 是因为界面（诊断页）也要读它；引擎在 androidMain，同包可见。
 * 磁盘实现由各平台注入（Android 见 AndroidDiagStore），commonMain 不碰 Context。
 */
package li.gkd.app.keyword

/** 一次决策记录 */
data class DiagEntry(
    /** 墙上时间，HH:mm:ss.SSS，引擎侧格式化好，界面直接显示 */
    val time: String,
    val appId: String,
    val activityId: String?,
    /** 结果类别：clicked / no-candidate / vetoed / out-of-region / retry / verify / countdown（倒计时递减确认） */
    val stage: String,
    /** 命中的文字或词，可能为空 */
    val word: String? = null,
    /** 实际用的点击通道：touch / action */
    val mode: String? = null,
    /** 补充说明 */
    val detail: String? = null,
    /** 点击落点（屏幕像素），供「点错了」反馈拉黑；-1 表示无坐标 */
    val x: Int = -1,
    val y: Int = -1,
)

/**
 * 按应用聚合后的一行。
 *
 * `missed` 是三个失败类别的和 —— 它才是用户关心的数字：
 * 这个应用有多少次「该跳却没跳」。
 */
data class DiagAppSummary(
    val appId: String,
    val clicked: Int,
    val verified: Int,
    val missed: Int,
    /** 这个应用一共被真实扫描了多少次。高但 clicked 为 0，说明一直在空耗 */
    val attempts: Int,
    val lastTime: String,
    val lastStage: String,
    /** 判为内容页的次数：这个应用多半没有开屏广告，关掉词捕最省电 */
    val vetoed: Int = 0,
    /** 有页面但没认出（没候选 / 位置不对）：多半是开屏形态没覆盖，值得留着 */
    val notCovered: Int = 0,
)

/** 磁盘存储的最小接口。由平台侧实现，避免 commonMain 依赖 Context */
interface DiagStore {
    fun load(): String?
    fun save(text: String)
}

object SkipDiag {
    private const val CAPACITY = 200

    /** 两次落盘的最小间隔。信息流页面一秒能写好几条，没必要条条刷盘 */
    private const val PERSIST_GAP_MS = 2_000L

    private val buffer = ArrayDeque<DiagEntry>(CAPACITY)

    /** 最近一次写入的 (appId + stage) 与时间，用来压掉 120ms 一次的重复记录 */
    private var lastKey: String? = null
    private var lastAt = 0L

    /** 同一应用同一结果 1.5 秒内只记一条 */
    private const val DEDUP_MS = 1_500L

    private var store: DiagStore? = null
    private var lastPersistAt = 0L

    /**
     * 注入磁盘实现并恢复上次的记录。
     *
     * 只在 Application.onCreate 调一次；测试或不带存储的平台可以不调，
     * 此时行为和以前完全一样（纯内存）。
     */
    fun attach(store: DiagStore) {
        this.store = store
        val text = runCatching { store.load() }.getOrNull() ?: return
        val restored = runCatching { decode(text) }.getOrElse { emptyList() }
        if (restored.isEmpty()) return
        synchronized(buffer) {
            buffer.clear()
            restored.takeLast(CAPACITY).forEach { buffer.addLast(it) }
        }
    }

    fun record(
        now: Long,
        time: String,
        appId: String,
        activityId: String?,
        stage: String,
        word: String? = null,
        mode: String? = null,
        detail: String? = null,
        x: Int = -1,
        y: Int = -1,
    ) {
        val key = "$appId|$stage"
        if (key == lastKey && now - lastAt < DEDUP_MS) return
        lastKey = key
        lastAt = now
        synchronized(buffer) {
            if (buffer.size >= CAPACITY) buffer.removeFirst()
            buffer.addLast(
                DiagEntry(
                    time = time,
                    appId = appId,
                    activityId = activityId,
                    stage = stage,
                    word = word,
                    mode = mode,
                    detail = detail,
                    x = x,
                    y = y,
                )
            )
        }
        if (now - lastPersistAt >= PERSIST_GAP_MS) {
            lastPersistAt = now
            persist()
        }
    }

    /** 新的在前 */
    fun snapshot(): List<DiagEntry> =
        synchronized(buffer) { buffer.toList().asReversed() }

    fun count(): Int = synchronized(buffer) { buffer.size }

    /**
     * 按应用聚合，漏跳多的排前面。
     *
     * 只聚合缓冲里的 200 条：更早的记录已经被换出，统计意义不大；
     * 这里要回答的是「最近哪个应用在反复失败」，不是年度报表。
     */
    fun summary(): List<DiagAppSummary> {
        val list = synchronized(buffer) { buffer.toList() }
        if (list.isEmpty()) return emptyList()
        return list.groupBy { it.appId }
            .map { (appId, entries) ->
                val vetoed = entries.count { it.stage == "vetoed" }
                val notCovered = entries.count { it.stage == "no-candidate" || it.stage == "out-of-region" }
                DiagAppSummary(
                    appId = appId,
                    clicked = entries.count { it.stage == "clicked" },
                    verified = entries.count { it.stage == "verify" },
                    missed = vetoed + notCovered,
                    // countdown/verify/retry/blocked 是同一次扫描派生出的附加记录，
                    // 不计入"扫描次数"，否则一次命中会被算成两三次。
                    attempts = entries.count { it.stage !in setOf("countdown", "verify", "retry", "blocked", "wrong-spot") },
                    lastTime = entries.last().time,
                    lastStage = entries.last().stage,
                    vetoed = vetoed,
                    notCovered = notCovered,
                )
            }
            // 没认出的漏跳多的排前面，其次按最近时间
            .sortedWith(
                compareByDescending<DiagAppSummary> { it.missed }
                    .thenByDescending { it.lastTime },
            )
    }

    fun clear() {
        synchronized(buffer) { buffer.clear() }
        lastKey = null
        lastAt = 0L
        lastPersistAt = 0L
        persist()
    }

    // ---------------------------------------------------------------- 磁盘格式

    /**
     * 一行一条，Tab 分隔。
     *
     * 不用 JSON 是因为这里的数据结构和字段顺序都固定，TSV 省掉一层依赖，
     * 也方便出问题时直接 cat 文件看。字段内的 Tab 和换行在写入前被替换掉，
     * 所以解码时 split 不会错位。
     */
    private fun encode(entries: List<DiagEntry>): String =
        entries.joinToString("\n") { e ->
            listOf(
                e.time, e.appId, e.activityId.orEmpty(), e.stage,
                e.word.orEmpty(), e.mode.orEmpty(), e.detail.orEmpty(),
                e.x.toString(), e.y.toString(),
            ).joinToString("\t") { it.replace('\t', ' ').replace('\n', ' ') }
        }

    private fun decode(text: String): List<DiagEntry> =
        text.lineSequence()
            .filter { it.isNotBlank() }
            .mapNotNull { line ->
                val p = line.split('\t')
                if (p.size < 4) return@mapNotNull null
                // 1.4.7 及以前角探留下的 corner- 记录：角探已在 1.4.8 移除，读回时丢弃
                if (p[3].startsWith("corner-")) return@mapNotNull null
                DiagEntry(
                    time = p[0],
                    appId = p[1],
                    activityId = p.getOrNull(2)?.takeIf { it.isNotEmpty() },
                    stage = p[3],
                    word = p.getOrNull(4)?.takeIf { it.isNotEmpty() },
                    mode = p.getOrNull(5)?.takeIf { it.isNotEmpty() },
                    detail = p.getOrNull(6)?.takeIf { it.isNotEmpty() },
                    x = p.getOrNull(7)?.toIntOrNull() ?: -1,
                    y = p.getOrNull(8)?.toIntOrNull() ?: -1,
                )
            }
            .toList()

    private fun persist() {
        val s = store ?: return
        val text = runCatching { encode(synchronized(buffer) { buffer.toList() }) }.getOrNull() ?: return
        runCatching { s.save(text) }
    }
}
