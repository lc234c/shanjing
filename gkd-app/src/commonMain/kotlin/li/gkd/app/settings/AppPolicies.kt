package li.gkd.app.settings

/*
 * 应用级策略：两套引擎（认词 / 规则）在每个应用上怎么分工。
 *
 * 之前是两个独立的开关体系：
 *   keywordAppMode / keywordWhitelistOnly   管认词
 *   blockMatchAppList                       管规则
 * 两者可以配出矛盾状态（关掉认词但规则还在跑），界面上又分处两页，
 * 用户以为"这个应用关了"，实际只关了一半。这里把它们收成一个四态。
 *
 * 读取顺序（兼容老数据）：
 *   ① appPolicy 里有显式记录 → 用它
 *   ② 旧字段 keywordAppMode == "off" 且 blockMatchAppList 含该应用 → 禁用
 *   ③ 只有 keywordAppMode == "off" → 仅规则
 *   ④ 只有 blockMatchAppList 含该应用 → 仅认词
 *   ⑤ 白名单模式下：在名单里 → 双引擎，不在 → 跟随默认
 *   ⑥ 其余 → 全局默认
 *
 * 写入时同时维护 appPolicy 与旧字段，保证引擎、备份导出、旧单测都拿到一致数据。
 */

enum class AppPolicy(val value: String, val label: String) {
    // value 是持久化真相（appPolicy / defaultAppPolicy 里存的就是它），改名只动 label。
    BOTH("both", "双引擎叠加"),
    KEYWORD("keyword", "词捕引擎"),
    RULE("rule", "GKD 引擎"),
    OFF("off", "禁用");

    val keywordOn: Boolean get() = this == BOTH || this == KEYWORD

    val rulesOn: Boolean get() = this == BOTH || this == RULE

    val description: String
        get() =
            when (this) {
                BOTH -> "词捕引擎和 GKD 引擎同时跑，谁先命中用谁"
                KEYWORD -> "词捕认字；GKD 引擎不参与"
                RULE -> "只走订阅 / 一指规则，词捕连扫描都不做"
                OFF -> "这个应用完全不碰"
            }

    companion object {
        fun of(value: String?): AppPolicy? = entries.firstOrNull { it.value == value }
    }
}

object AppPolicies {
    /** 全局默认策略。空串表示从未设置，按老字段推导 */
    fun defaultOf(settings: SettingsStore): AppPolicy =
        AppPolicy.of(settings.defaultAppPolicy)
            ?: if (settings.keywordWhitelistOnly) AppPolicy.RULE else AppPolicy.BOTH

    fun of(
        settings: SettingsStore,
        blocked: Set<String>,
        appId: String,
    ): AppPolicy {
        AppPolicy.of(settings.appPolicy[appId])?.let {
            return it
        }
        val keywordOff = settings.keywordAppMode[appId] == "off"
        val ruleBlocked = appId in blocked
        if (keywordOff && ruleBlocked) return AppPolicy.OFF
        if (keywordOff) return AppPolicy.RULE
        if (ruleBlocked) return AppPolicy.KEYWORD
        if (settings.keywordWhitelistOnly) {
            return if (appId in settings.keywordWhitelist) AppPolicy.BOTH else AppPolicy.RULE
        }
        return defaultOf(settings)
    }

    fun keywordOn(
        settings: SettingsStore,
        blocked: Set<String>,
        appId: String,
    ): Boolean = of(settings, blocked, appId).keywordOn

    fun rulesOn(
        settings: SettingsStore,
        blocked: Set<String>,
        appId: String,
    ): Boolean = of(settings, blocked, appId).rulesOn

    /**
     * 词捕在这个应用上是否参与：四态允许 + 没被单应用开关关掉。
     *
     * 和 [keywordOn] 的区别：那个只看四态，回答「语义引擎跑不跑」；
     * 这个再叠加单应用名单，回答「词捕这一步跑不跑」。
     */
    fun keywordChannelOn(
        settings: SettingsStore,
        blocked: Set<String>,
        appId: String,
    ): Boolean = keywordOn(settings, blocked, appId) && appId !in settings.keywordOffApps

    /** 这个应用有没有单独关过词捕，用于弹层显示「已单独设置」 */
    fun isChannelExplicit(settings: SettingsStore, appId: String): Boolean =
        appId in settings.keywordOffApps

    /**
     * 写单个应用的词捕开关。
     *
     * 开关打开 = 从关闭名单里移除（回到跟随），不是写一条「开」的记录；
     * 这样用户关掉再打开会和从没设过完全一样，不会留下看不见的脏数据。
     */
    fun withChannel(
        settings: SettingsStore,
        appId: String,
        keywordOn: Boolean,
    ): SettingsStore {
        val keywordOff = settings.keywordOffApps.toMutableList()
        if (keywordOn) {
            keywordOff.remove(appId)
        } else if (appId !in keywordOff) {
            keywordOff.add(appId)
        }
        return settings.copy(keywordOffApps = keywordOff)
    }

    /** 这个应用是不是显式设置过（不是跟随默认） */
    fun isExplicit(settings: SettingsStore, blocked: Set<String>, appId: String): Boolean {
        if (appId in settings.appPolicy) return true
        if (settings.keywordAppMode[appId] == "off") return true
        if (appId in blocked) return true
        if (settings.keywordWhitelistOnly && appId in settings.keywordWhitelist) return true
        // 只关了词捕、没动四态，也算单独设置过 —— 否则「恢复默认」不出现，用户没法一键还原
        if (isChannelExplicit(settings, appId)) return true
        return false
    }

    /**
     * 写入单个应用的策略，同时同步旧字段。
     *
     * 返回新的 [SettingsStore] 和新的屏蔽名单 —— 后者不在 SettingsStore 里，
     * 是独立的持久化文件，调用方要一起提交。
     */
    fun withPolicy(
        settings: SettingsStore,
        blocked: Set<String>,
        appId: String,
        policy: AppPolicy,
    ): Pair<SettingsStore, Set<String>> {
        val policyMap = settings.appPolicy.toMutableMap()
        policyMap[appId] = policy.value

        val modeMap = settings.keywordAppMode.toMutableMap()
        if (policy.keywordOn) modeMap.remove(appId) else modeMap[appId] = "off"

        val blockSet = blocked.toMutableSet()
        if (policy.rulesOn) blockSet.remove(appId) else blockSet.add(appId)

        return settings.copy(
            appPolicy = policyMap,
            keywordAppMode = modeMap,
        ) to blockSet
    }

    /** 恢复跟随默认：删掉显式记录，旧字段按默认策略落回 */
    fun withDefault(
        settings: SettingsStore,
        blocked: Set<String>,
        appId: String,
    ): Pair<SettingsStore, Set<String>> {
        val policy = defaultOf(settings)
        val policyMap = settings.appPolicy.toMutableMap()
        policyMap.remove(appId)

        val modeMap = settings.keywordAppMode.toMutableMap()
        if (policy.keywordOn) modeMap.remove(appId) else modeMap[appId] = "off"

        val blockSet = blocked.toMutableSet()
        if (policy.rulesOn) blockSet.remove(appId) else blockSet.add(appId)

        return settings.copy(
            appPolicy = policyMap,
            keywordAppMode = modeMap,
            // 恢复默认连单应用词捕开关一起还原，否则「恢复默认」只还原了一半
            keywordOffApps = settings.keywordOffApps - appId,
        ) to blockSet
    }

    /**
     * 改全局默认模式。
     *
     * 白名单模式（1.1.8）在这里退役：名单里的应用转成显式的「双引擎」，
     * 清空名单但保留它们的设置，不会因为切默认模式而丢掉用户选过的应用。
     */
    fun withDefaultPolicy(settings: SettingsStore, policy: AppPolicy): SettingsStore {
        val policyMap = settings.appPolicy.toMutableMap()
        if (settings.keywordWhitelistOnly) {
            settings.keywordWhitelist.forEach { appId ->
                policyMap[appId] = AppPolicy.BOTH.value
            }
        }
        return settings.copy(
            appPolicy = policyMap,
            defaultAppPolicy = policy.value,
            keywordWhitelistOnly = false,
            keywordWhitelist = emptyList(),
        )
    }
}
