package li.gkd.app.time

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 格式化时间戳。
 *
 * 原来每调用一次就 new 一个 SimpleDateFormat，并且每次都重新编译 pattern ——
 * 触发记录这种一屏要格式化几十上百次的页面，光这一项就能吃掉一整帧。
 * 现在按 (pattern, locale) 缓存实例：SimpleDateFormat 不是线程安全的，所以缓存按线程隔离。
 */
private val formatters = ThreadLocal.withInitial { HashMap<String, SimpleDateFormat>() }

fun Long.format(pattern: String): String {
    val locale = Locale.getDefault()
    val key = "$pattern@${locale.toLanguageTag()}"
    val cache = formatters.get()!!
    val formatter =
        cache.getOrPut(key) {
            // 缓存里可能积压旧 locale 的实例（极少见），顺手清掉避免无限增长
            if (cache.size > 8) cache.clear()
            SimpleDateFormat(pattern, locale)
        }
    return formatter.format(Date(this))
}
