/*
 * 闪净 —— 基于 gkd-kit/gkd 修改 (GPL-3.0-only)
 *
 * SkipDiag 的 Android 磁盘实现。
 *
 * 用 SharedPreferences 而不是数据库：数据量固定（200 条 × 几十字节），
 * 只有诊断页会读，没必要为它开一张表。apply() 是内存写入 + 异步落盘，
 * 引擎那条每秒几条的写入频率完全扛得住。
 */
package li.gkd.app.keyword

import android.content.Context

class AndroidDiagStore(context: Context) : DiagStore {
    private val prefs =
        context.applicationContext.getSharedPreferences("skip_diag", Context.MODE_PRIVATE)

    override fun load(): String? = runCatching { prefs.getString(KEY, null) }.getOrNull()

    override fun save(text: String) {
        runCatching { prefs.edit().putString(KEY, text).apply() }
    }

    private companion object {
        const val KEY = "entries"
    }
}
