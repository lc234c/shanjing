package li.gkd.app.network

import kotlinx.serialization.Serializable

@Serializable
data class NewVersion(
    val versionCode: Int,
    val versionName: String,
    val downloadUrl: String,
    val fileSize: Long,
    val versionLogs: List<VersionLog> = emptyList(),
)

@Serializable data class VersionLog(val name: String, val code: Int, val desc: String)

/**
 * 把 3.10.9 这类版本名折算成可比较的整数。
 *
 * 上游 GKD 的 versionCode 是一个递增的构建计数（本分支是 275），而发布 tag 是语义化版本号，
 * 两者不能直接比较。这里统一用版本名折算出的序数做比较，忽略 -beta.1 之类的后缀，
 * 保证 3.10.10 一定大于 3.10.9。
 */
fun versionOrdinal(name: String): Int {
    val core =
        name.trim().removePrefix("v").substringBefore('-').substringBefore('+').ifEmpty { "0" }
    val parts = core.split('.')
    val major = parts.getOrNull(0)?.toIntOrNull() ?: 0
    val minor = parts.getOrNull(1)?.toIntOrNull() ?: 0
    val patch = parts.getOrNull(2)?.toIntOrNull() ?: 0
    return major * 1_000_000 + minor * 1_000 + patch
}
