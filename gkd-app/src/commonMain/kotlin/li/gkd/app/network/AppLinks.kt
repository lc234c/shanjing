package li.gkd.app.network

object AppLinks {
    const val Home = "https://gkd.li"
    const val Repository = "https://github.com/gkd-kit/gkd"
    const val Issues = "https://github.com/gkd-kit/gkd/issues"
    private const val Inspect = "https://i.gkd.li"
    private const val FileShort = "https://f.gkd.li"
    const val Github = "https://github.com"
    const val GithubUploadReferer = "$Github/gkd-kit/inspect/issues/46"
    const val GithubGraphql = "$Github/_graphql"
    const val GithubUploadPolicies = "$Github/upload/policies/assets"
    const val PrivilegeRepository = "$Github/priv-kit/priv-kit"
    const val WebView2Download = "https://developer.microsoft.com/microsoft-edge/webview2/"
    // 更新源必须是本项目自己的发布渠道。此前指向 npmmirror 上的 @gkd-kit/app，
    // 检查更新会拉到上游 GKD 的安装包（包名不同、versionCode 量纲也不同）。
    const val ReleaseRepository = "$Github/zhaodebing/lingxi-jump"
    const val ReleasesApi = "https://api.github.com/repos/zhaodebing/lingxi-jump/releases"
    const val StableUpdate = "$ReleasesApi/latest"
    const val BetaUpdate = "$ReleasesApi?per_page=1"
    const val DocConfig = "https://registry.npmmirror.com/@gkd-kit/docs/latest/files/_config.json"
    const val ErudaScript = "https://registry.npmmirror.com/eruda/latest/files"
    const val ServerScript =
        "https://registry.npmmirror.com/@gkd-kit/config/latest/files/dist/server.js"
    const val PlayStore = "https://play.google.com/store/apps/details?id=li.songe.gkd"
    const val CookieHelp = "https://gkd.li?r=1"
    const val WorkModeHelp = "https://gkd.li?r=2"
    const val SubscriptionHelp = "https://gkd.li?r=5"
    const val BackgroundRunningHelp = "https://gkd.li?r=6"
    const val Donate = "https://gkd.li?r=10"
    const val PrivacyPolicy = "https://gkd.li?r=11"
    const val TermsOfService = "https://gkd.li?r=12"
    const val GoogleServicesHelp = "https://gkd.li?r=13"
    const val SnapshotHelp = "https://gkd.li?r=15"

    fun log(id: Int) = "$Inspect/log/$id"

    fun snapshot(id: Int) = "$Inspect/i/$id"

    fun file(id: Int) = "$FileShort/$id"

    fun githubAssetUpload(path: String) = Github + path

    fun revision(commitId: String, tagName: String?) =
        "$Repository/" + if (tagName != null) "tree/$tagName" else "commit/$commitId"

    fun localServer(host: String, port: Int) = "http://$host:$port"
}
