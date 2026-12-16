package li.gkd.app

import kotlinx.serialization.Serializable
import li.gkd.app.network.AppLinks

@Serializable
data class AppMeta(
    val channel: String,
    val buildKey: String,
    val commitId: String,
    val commitTime: Long,
    val tagName: String?,
    val debuggable: Boolean,
    val versionCode: Int,
    val versionName: String,
    val appId: String,
    val appName: String,
) {
    val commitUrl = AppLinks.revision(commitId, tagName)
    val isGkdChannel
        get() = channel == "gkd"

    /**
     * 是否启用在线检查更新。
     *
     * 自用改版一律关闭：启动时不联网比对版本，也不弹升级提示。
     * 置 false 后 MainViewModel 不会创建 UpdateStatus，整条更新链路都不运行。
     */
    val updateEnabled
        get() = false

    /** 版本名折算的可比较序数，见 [versionOrdinal]。 */
    val versionOrdinal
        get() = li.gkd.app.network.versionOrdinal(versionName)

    val isBeta
        get() = versionName.contains("beta")
}

expect val META: AppMeta
