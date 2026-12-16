package li.gkd.app.ui.navigation

import java.net.URI
import java.net.URLDecoder

sealed interface GkdLink {
    data class Home(val tab: Int?) : GkdLink

    data class Page(val route: AppRoute, val section: AdvancedSection? = null) : GkdLink

    data object WeChatScanner : GkdLink

    companion object {
        fun parse(value: String): GkdLink? = runCatching {
            val uri = URI(value)
            fun query(name: String) =
                uri.rawQuery
                    ?.split('&')
                    ?.firstOrNull { it.substringBefore('=') == name }
                    ?.substringAfter('=', "")
                    ?.let { URLDecoder.decode(it, "UTF-8") }
            if (!uri.scheme.equals("gkd", ignoreCase = true)) null
            else
                when (uri.host) {
                    "page" ->
                        when (uri.path.orEmpty()) {
                            "" ->
                                Home(
                                    query("tab")?.toIntOrNull(),
                                )

                            // 闪净删除了调试/快照页：这些旧链接一律回到首页，避免空白页
                            "/1", "/2", "/matching-diagnostics" -> Home(null)
                            "/3",
                            "/4" -> Page(PrivilegeServiceRoute)
                            else -> null
                        }

                    "invoke" -> if (uri.path == "/1") WeChatScanner else null
                    else -> null
                }
        }
            .getOrNull()
    }
}
