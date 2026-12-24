package li.gkd.app.settings

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import li.gkd.app.app.AppGroupFlags
import li.gkd.app.app.AppSort
import li.gkd.app.rule.RuleDisplayMode
import li.gkd.app.rule.RuleSort

@Serializable
data class SettingsStore(
    val enableAutomator: Boolean = false,
    val automatorMode: Int = AutomatorMode.A11y.value,
    val enableMatch: Boolean = true,
    val enableStatusService: Boolean = false,
    val enableStatusOverlay: Boolean = true,
    val excludeFromRecents: Boolean = false,
    /** 认词：总开关 */
    val keywordEnabled: Boolean = false,
    /** 认词：旧版的一整串词。仅用于迁移，界面改成逐条列表后会清空 */
    val keywordText: String = "",
    /** 认词：自定义词，逐条可开关、可删除 */
    val keywordItems: List<KeywordItem> = emptyList(),
    /**
     * 按应用的通道选择。键是包名，值：
     *   "keyword"      该应用只走认词（订阅规则不参与）
     *   "subscription" 该应用只走订阅规则（认词不参与）
     * 不在表里 = 两条通道都正常
     */
    val keywordAppMode: Map<String, String> = emptyMap(),

    /**
     * 认词只对 [keywordWhitelist] 里的应用生效。
     *
     * 默认关：保持「默认所有应用都参与、逐个关」的老行为。
     * 打开后，没在名单里的应用连一次扫描都不做 —— 这是目前省电最彻底的方式，
     * 比任何缓存都直接（缓存只是让重复的空查变少，这个是根本不查）。
     */
    val keywordWhitelistOnly: Boolean = false,

    /** 认词白名单（包名）。只在 [keywordWhitelistOnly] 打开时才有意义 */
    val keywordWhitelist: List<String> = emptyList(),

    /**
     * 每个应用的策略：`both` / `keyword` / `rule` / `off`。
     *
     * 这是「应用策略」页的唯一真相源。旧的 [keywordAppMode]、[blockMatchAppList]
     * 仍然兼容读取（见 [AppPolicies.of]），写入时也会同步一份，保证老版本回滚、
     * 备份导出、已有单元测试都拿到一致的数据。
     */
    val appPolicy: Map<String, String> = emptyMap(),

    /**
     * 全局默认策略。空串 = 从未设置，此时按老字段推导：
     * 白名单模式开着 → 仅规则，否则 → 双引擎。
     */
    val defaultAppPolicy: String = "",

    /**
     * 单应用关掉「词捕」的名单。
     *
     * 和 [appPolicy] 是两层：四态决定词捕/GKD 两路跑不跑，这里决定词捕这一步跳过哪些应用。
     * 空集合 = 全部跟随，行为和 1.4.5 完全一致，不改任何默认值。
     */
    val keywordOffApps: List<String> = emptyList(),

    /**
     * 明鉴引擎（闪净一指）的全局默认：默认开。
     *
     * 1.8.0 方向二：明鉴与词捕 / GKD 一样在「全局默认」里有一路开关。
     * true = 没单独设置的应用都跑明鉴（与原「默认全开」行为一致，零迁移）；
     * false = 默认都不跑，只有 [fingerOnApps] 里的应用显式开。
     */
    val defaultFingerOn: Boolean = true,

    /**
     * 单应用关掉「明鉴引擎」的名单（显式关，覆盖全局默认）。
     */
    val fingerOffApps: List<String> = emptyList(),

    /**
     * 单应用显式开「明鉴引擎」的名单（覆盖全局默认关）。
     *
     * 只有 [defaultFingerOn] = false 时才用得上：全局默认关、个别应用要开。
     * 空集合 = 无显式开。与 [fingerOffApps] 互斥，同一应用只会在其中一个里。
     */
    val fingerOnApps: List<String> = emptyList(),

    /**
     * 视觉证据（找图 / 找色 / OCR）的全局默认：默认开。
     *
     * 1.8.2b 的像素通道是明鉴里的一条子路：它要抓屏，代价和功耗都远高于读节点树。
     * 明鉴总开关（[defaultFingerOn] / fingerOffApps）管的是整条指法，这里只管「要不要
     * 为这个应用截图比对像素」，关掉后指法规则照常跑，只是 `pixelEnabled` 的规则不再取帧。
     * true = 没单独设置的应用都能用视觉证据（与 1.8.2b 上线时行为一致，零迁移）；
     * false = 默认都不给，只有 [visionOnApps] 里的应用显式开。
     */
    val defaultVisionOn: Boolean = true,

    /** 单应用关掉「视觉证据」的名单（显式关，覆盖全局默认）。 */
    val visionOffApps: List<String> = emptyList(),

    /**
     * 单应用显式开「视觉证据」的名单（覆盖全局默认关）。
     *
     * 与 [visionOffApps] 互斥，同一应用只会在其中一个里。
     */
    val visionOnApps: List<String> = emptyList(),

    /**
     * 每个应用的开屏习惯（自学习，纯本地）。键是包名。
     *
     * 引擎用它在"这个应用到底有没有开屏广告、广告来得多晚"上越来越准：
     * 连续多次没认出 → 判定无广告、 largely 停扫省电；一旦认出过就永不判无广告
     * （照顾京东那种"不是每次都有"的应用）；认出得晚 → 补探窗口量身延长。
     * 字段缺省即"没学过"，行为与 1.4.7 一致，不改任何默认值。
     */
    val splashHabits: Map<String, SplashHabit> = emptyMap(),

    /**
     * 词捕扫描档位：`saving` / `standard` / `thorough`（见 [ScanProfile]）。
     * 缺省即标准档，行为与引入档位前完全一致，不改任何默认值。
     */
    val scanProfile: String = ScanProfile.DEFAULT,

    /**
     * 每个应用"哪种点击方式有效"：值 `touch` 或 `action`。
     * 广告 SDK 差异很大，有的只认真实触摸，有的只认无障碍点击；
     * 记下成功的那一种，下次直接用它，省掉一半无效点击。
     */
    val keywordClickMode: Map<String, String> = emptyMap(),
    val httpServerPort: Int = 8888,
    val updateSubsInterval: Long = SubscriptionUpdateInterval.Daily,
    val captureVolumeChange: Boolean = false,
    val toastWhenClick: Boolean = true,
    val actionToast: String = "闪净",
    val autoClearMemorySubs: Boolean = false,
    val useSystemToast: Boolean = false,
    val useCustomNotifText: Boolean = false,
    val useCustomNotifSubtitle: Boolean = false,
    val customNotifTitle: String = "闪净",
    val customNotifText: String = "",
    val updateChannel: Int = UpdateChannel.Stable.value,
    val appSort: Int = AppSort.ByUsedTime.value,
    val showBlockApp: Boolean = true,
    val appRuleSort: Int = RuleSort.ByDefault.value,
    val appRuleSummaryDisplayMode: Int = RuleDisplayMode.Flat.value,
    val subsAppRuleDisplayMode: Int = RuleDisplayMode.Flat.value,
    val subsAppSort: Int = AppSort.ByUsedTime.value,
    val subsCategorySort: Int = AppSort.ByUsedTime.value,
    val subsAppShowUninstall: Boolean = false,
    val subsAppGroupType: Int = AppGroupFlags.Installed,
    val subsCategoryGroupType: Int = AppGroupFlags.Installed,
    val subsAppShowBlock: Boolean = false,
    val subsCategoryShowBlock: Boolean = false,
    val subsExcludeSort: Int = AppSort.ByUsedTime.value,
    val subsExcludeShowBlockApp: Boolean = true,
    val subsExcludeShowInnerDisabledApp: Boolean = true,
    val subsPowerWarn: Boolean = true,
    val enableBlockA11yAppList: Boolean = false,
    val blockA11yAppListFollowMatch: Boolean = true,
    @SerialName("a11yAppSort") val serviceScopeAppSort: Int = AppSort.ByUsedTime.value,
    val appGroupType: Int = AppGroupFlags.Installed,
    @SerialName("a11yAppGroupType") val serviceScopeAppGroupType: Int = appGroupType,
    val subsExcludeAppGroupType: Int = appGroupType,
    val showDisabledRule: Boolean = true,
    // 应用策略页筛选状态：持久化下来，下次进入保留上次选择。
    // 模式/规则用枚举名存字符串，枚举增删不会因序号错位。
    val policySort: Int = AppSort.ByAppName.value,
    val policyGroupType: Int = AppGroupFlags.User,
    val policyModeFilter: String = "ALL",
    val policyRuleFilter: String = "ALL",
    val policyFingerFilter: String = "ALL",
    // 1.8.0b 筛选「引擎」多选组：逗号分隔的 PolicyEngineFilter 枚举名，空串 = 不过滤。
    // 旧 policyModeFilter / policyFingerFilter 字段保留兼容旧 JSON，UI 已不再读写。
    val policyEngineFilter: String = "",
    // 规则编写助手上次停留的 Tab，默认节点树；存枚举名避免序号错位。
    val selectorToolTab: String = "TREE",
) {
    val useA11y
        get() = automatorMode == AutomatorMode.A11y.value

    val useAutomation
        get() = automatorMode == AutomatorMode.Automation.value
}

/**
 * 一条自定义词。
 *
 * 为什么不用字符串：用户要能单独关掉某一个词而不删掉它 —— 某条广告文案
 * 时灵时不灵的时候，关掉比删掉更合适，过段时间还能再打开。
 */
@Serializable
data class KeywordItem(
    val text: String,
    val enabled: Boolean = true,
)

/**
 * 一个应用的开屏习惯：词捕在真实使用中慢慢攒出来的画像。
 *
 * 只记"这个应用开屏值不值得等、等多久"，不记任何页面内容，纯本地、不联网。
 * 三个判定都故意保守，宁可多扫几次也不漏：
 *   · 无广告：[hits == 0 且 scans >= NO_AD_MIN] 才成立；只要命中过一次，
 *     hits 就不为 0，永不判"无广告" —— 照顾京东那种偶尔才弹的应用。
 *   · 延迟型：命中时距进入应用的延迟超过 [LATE_HIT_MS]，记为一次 lateHit；
 *     累计 [LATE_HIT_MIN] 次后认定，补探窗口随之延长。
 *   · 恢复了：一旦某次在窗口内命中，lateHits 清零、窗口收回，跟着应用变化。
 */
@Serializable
data class SplashHabit(
    /** 进入前台并真实扫描过的会话数 */
    val scans: Int = 0,
    /** 认出并点掉的会话数 */
    val hits: Int = 0,
    /** 连续没认出的会话数：命中即清零 */
    val misses: Int = 0,
    /** 命中时距进入应用的最小延迟（毫秒），用来定探测起点 */
    val minHitDelayMs: Long = 0L,
    /** 命中延迟超过 [LATE_HIT_MS] 的累计次数，决定是否为延迟型 */
    val lateHits: Int = 0,
    /** 用户反馈"点错了"的次数：打破 noAd 僵化，让这个应用重新观察 */
    val falseHits: Int = 0,
) {
    /** 连续这么多次会话没认出，且从未命中、从未误点，才判定"无广告" */
    val noAd: Boolean get() = hits == 0 && falseHits == 0 && scans >= NO_AD_MIN && misses >= NO_AD_MIN
    /** 延迟型：多次命中都来得晚，值得把补探窗口延长 */
    val isLate: Boolean get() = lateHits >= LATE_HIT_MIN

    companion object {
        const val NO_AD_MIN = 6
        const val LATE_HIT_MS = 2_000L
        const val LATE_HIT_MIN = 2
    }
}
