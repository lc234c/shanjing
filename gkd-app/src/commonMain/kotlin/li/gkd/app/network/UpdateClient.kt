package li.gkd.app.network

import io.ktor.client.call.body
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.plugins.onDownload
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.util.cio.writeChannel
import io.ktor.utils.io.copyAndClose
import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

object UpdateClient {
    private const val GithubApi = "https://api.github.com/"
    private const val UserAgent = "LingxiJump"

    /**
     * 支持两种更新源：
     * - 本项目 GitHub Release（默认）：解析 release 的 tag / assets，得到版本名与 APK 地址；
     * - 兼容旧的 index.json（[NewVersion] 序列化结果），便于自建静态更新页。
     */
    suspend fun fetch(url: String): NewVersion {
        if (url.startsWith(GithubApi)) {
            val text =
                NetworkClients.client
                    .get(url) {
                        expectSuccess = true
                        header("User-Agent", UserAgent)
                        header("Accept", "application/vnd.github+json")
                    }
                    .bodyAsText()
            return parseRelease(text)
        }
        return NetworkClients.client.get(url) { expectSuccess = true }.body()
    }

    private fun parseRelease(text: String): NewVersion {
        val root = Json.parseToJsonElement(text)
        val release =
            when (root) {
                is JsonArray -> root.firstOrNull()?.jsonObject
                else -> root.jsonObject
            } ?: error("no release found")

        val tag =
            release["tag_name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: error("release has no tag_name")
        val versionName = tag.trim().removePrefix("v").substringBefore('-').ifEmpty { tag }

        val asset =
            release["assets"]
                ?.jsonArray
                ?.mapNotNull { it as? JsonObject }
                ?.firstOrNull { asset ->
                    asset["name"]?.jsonPrimitive?.contentOrNull?.endsWith(".apk") == true
                } ?: error("release $tag has no apk asset")

        val downloadUrl =
            asset["browser_download_url"]?.jsonPrimitive?.contentOrNull
                ?: error("release asset has no download url")
        val size = asset["size"]?.jsonPrimitive?.longOrNull ?: 0L
        val notes = release["body"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val code = versionOrdinal(versionName)

        return NewVersion(
            versionCode = code,
            versionName = versionName,
            downloadUrl = downloadUrl,
            fileSize = size,
            versionLogs =
                if (notes.isEmpty()) emptyList()
                else listOf(VersionLog(name = versionName, code = code, desc = notes)),
        )
    }

    suspend fun download(url: String, file: File, size: Long, progress: (Float) -> Unit) {
        NetworkClients.client
            .prepareGet(url) {
                expectSuccess = true
                onDownload { received, _ -> if (size > 0) progress(received.toFloat() / size) }
            }
            .execute { response ->
                response.bodyAsChannel().copyAndClose(file.writeChannel())
            }
    }
}
