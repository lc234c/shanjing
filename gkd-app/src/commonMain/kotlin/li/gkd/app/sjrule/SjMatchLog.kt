/*
 * 闪净 —— 基于 gkd-kit/gkd 修改 (GPL-3.0-only)
 *
 * 明鉴引擎匹配日志（1.8.0 可观测性）。
 *
 * 放在 commonMain，让运行时（androidMain）写入、调试面板（commonMain）读取，
 * 两边不互相依赖。内存环形缓冲，重启清零，不落盘、不影响匹配性能。
 */
package li.gkd.app.sjrule

/** 匹配明细环形缓冲。最多保留 120 条，最新在最后。 */
object SjMatchLog {
    private const val CAPACITY = 120
    private val buffer = ArrayDeque<SjMatchDetail>()

    @Synchronized
    fun record(detail: SjMatchDetail) {
        buffer.addLast(detail)
        while (buffer.size > CAPACITY) buffer.removeFirst()
    }

    /** 返回最近 [limit] 条，最新在前。 */
    @Synchronized
    fun recent(limit: Int = CAPACITY): List<SjMatchDetail> =
        buffer.takeLast(limit).asReversed()

    @Synchronized
    fun clear() = buffer.clear()
}
