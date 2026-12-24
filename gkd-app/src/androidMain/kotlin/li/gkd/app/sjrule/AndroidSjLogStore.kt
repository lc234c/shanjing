/*
 * 闪净 —— 自有功能「闪净一指」· 诊断日志的 Android 磁盘实现
 *
 * 与 AndroidDiagStore 同款：SharedPreferences + apply()，数据量固定，
 * 只有调试页会读，没必要为它开一张表。
 */
package li.gkd.app.sjrule

import android.content.Context

class AndroidSjLogStore(context: Context, private val key: String) : SjLogStore {
    private val prefs =
        context.applicationContext.getSharedPreferences("sj_diag", Context.MODE_PRIVATE)

    override fun load(): String? = runCatching { prefs.getString(key, null) }.getOrNull()

    override fun save(text: String) {
        runCatching { prefs.edit().putString(key, text).apply() }
    }
}
