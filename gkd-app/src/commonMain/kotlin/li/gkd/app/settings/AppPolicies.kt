package li.gkd.app.settings

/*
 * 应用级策略：词捕 / 明鉴 / GKD 三路在每个应用上怎么分工。
 *
 * 界面上是三路独立开关，关一路不影响另两路；其中明鉴走独立名单
 * （SettingsStore.fingerOffApps / defaultFingerOn），词捕与 GKD 两路
 * 仍收在四态 appPolicy 里作为持久化真相源。
 *
 * 1.8.2b 起还有一条「视觉证据」（找图 / 找色 / OCR，要抓屏），
 * 它不是第四路引擎，而是一指与词捕兜底共用的应用级抓屏允许开关，名单写法与明鉴完全同构
 * （SettingsStore.visionOffApps / visionOnApps / defaultVisionOn）。
 *
 * 历史上是两个独立的开关体系：
 *   keywordAppMode / keywordWhitelistOnly   管认词
 *   blockMatchAppList                       管规则
 * 两者可以配出矛盾状态（关掉认词但规则还在跑），界面上又分处两页，
 * 用户以为"这个应用关了"，实际只关了一半。这里把它们收成一个四态，
 * 再由三路开关界面统一表达。
 *
 * 四态读取顺序（兼容老数据）：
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
                RULE -> "只走 GKD 订阅 / 本地规则，词捕连扫描都不做"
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

    // ---------------------------------------------------------------- 明鉴引擎（闪净一指）独立通道
    // 方案一：明鉴与词捕 / GKD 平级，三路各自独立开关。默认全开，名单里的是显式关。

    /**
     * 明鉴在这个应用上是否参与（三态）：
     *   ① 显式关名单 → 关；② 显式开名单 → 开；③ 都没有 → 跟随全局默认 [defaultFingerOn]。
     *
     * 旧配置 defaultFingerOn=true、fingerOnApps=空，等价于原来的「默认全开、名单里关」，
     * 行为零变化。
     */
    fun fingerOn(settings: SettingsStore, appId: String): Boolean =
        when {
            appId in settings.fingerOffApps -> false
            appId in settings.fingerOnApps -> true
            else -> settings.defaultFingerOn
        }

    /** 这个应用有没有显式设置过明鉴（开或关都算，用于「恢复默认」是否出现） */
    fun isFingerOffExplicit(settings: SettingsStore, appId: String): Boolean =
        appId in settings.fingerOffApps || appId in settings.fingerOnApps

    /**
     * 写单个应用的明鉴开关：同时维护开/关两个名单，保证互斥。
     * 写入后该应用的三态判定必然等于 [fingerOn]，与全局默认无关（显式覆盖）。
     */
    fun withFingerOn(
        settings: SettingsStore,
        appId: String,
        fingerOn: Boolean,
    ): SettingsStore {
        val off = settings.fingerOffApps.toMutableList()
        val on = settings.fingerOnApps.toMutableList()
        off.remove(appId)
        on.remove(appId)
        if (fingerOn) on.add(appId) else off.add(appId)
        return settings.copy(fingerOffApps = off, fingerOnApps = on)
    }

    /**
     * 删掉某个应用的明鉴显式设置，回到跟随全局默认。
     * 供「恢复默认」使用。
     */
    fun clearFingerOverride(settings: SettingsStore, appId: String): SettingsStore =
        settings.copy(
            fingerOffApps = settings.fingerOffApps - appId,
            fingerOnApps = settings.fingerOnApps - appId,
        )

    /**
     * 改明鉴的全局默认档（不影响任何显式名单）。 */
    fun withDefaultFingerOn(settings: SettingsStore, on: Boolean): SettingsStore =
        settings.copy(defaultFingerOn = on)

    // ---------------------------------------------------------------- 视觉证据（找图 / 找色 / OCR）单应用开关
    // 1.8.2b：视觉证据是唯一要抓屏的一路，一指指法与词捕 OCR 兜底共用这份允许名单。
    // 判定完全照搬明鉴的三态范式（显式关 → 显式开 → 跟随全局默认），
    // 只是它比明鉴更窄：明鉴关了这里必然不生效，这里关了明鉴的节点规则照跑。

    /**
     * 这个应用是否允许视觉证据（三态）：
     *   ① 显式关名单 → 关；② 显式开名单 → 开；③ 都没有 → 跟随 [defaultVisionOn]。
     *
     * 旧配置 defaultVisionOn=true、两个名单为空，等价于 1.8.2b 刚上线时的「全部允许」，
     * 行为零变化。注意这里只回答「应用级允不允许」，运行时还要过明鉴总开关与
     * SjVisionConfig.visionEnabled。
     */
    fun visionOn(settings: SettingsStore, appId: String): Boolean =
        when {
            appId in settings.visionOffApps -> false
            appId in settings.visionOnApps -> true
            else -> settings.defaultVisionOn
        }

    /** 这个应用有没有显式设置过视觉证据（开或关都算，用于「恢复默认」是否出现） */
    fun isVisionExplicit(settings: SettingsStore, appId: String): Boolean =
        appId in settings.visionOffApps || appId in settings.visionOnApps

    /**
     * 写单个应用的视觉证据开关：同时维护开/关两个名单，保证互斥（与 [withFingerOn] 同构）。
     */
    fun withVisionOn(
        settings: SettingsStore,
        appId: String,
        visionOn: Boolean,
    ): SettingsStore {
        val off = settings.visionOffApps.toMutableList()
        val on = settings.visionOnApps.toMutableList()
        off.remove(appId)
        on.remove(appId)
        if (visionOn) on.add(appId) else off.add(appId)
        return settings.copy(visionOffApps = off, visionOnApps = on)
    }

    /** 删掉某个应用的视觉证据显式设置，回到跟随全局默认。 */
    fun clearVisionOverride(settings: SettingsStore, appId: String): SettingsStore =
        settings.copy(
            visionOffApps = settings.visionOffApps - appId,
            visionOnApps = settings.visionOnApps - appId,
        )

    /** 改视觉证据的全局默认档（不影响任何显式名单）。 */
    fun withDefaultVisionOn(settings: SettingsStore, on: Boolean): SettingsStore =
        settings.copy(defaultVisionOn = on)

    /**
     * 按「词捕单路开关」写回四态：保留该应用当前的 GKD 路状态，只翻词捕这一路。
     * 四态仍是词捕 / GKD 两路的真相源，这里把开关翻译成对应的四态值。
     */
    fun withKeywordOn(
        settings: SettingsStore,
        blocked: Set<String>,
        appId: String,
        keywordOn: Boolean,
    ): Pair<SettingsStore, Set<String>> {
        val rulesOn = rulesOn(settings, blocked, appId)
        val policy =
            when {
                keywordOn && rulesOn -> AppPolicy.BOTH
                keywordOn -> AppPolicy.KEYWORD
                rulesOn -> AppPolicy.RULE
                else -> AppPolicy.OFF
            }
        return withPolicy(settings, blocked, appId, policy)
    }

    /**
     * 按「GKD 单路开关」写回四态：保留该应用当前的词捕路状态，只翻 GKD 这一路。
     */
    fun withRulesOn(
        settings: SettingsStore,
        blocked: Set<String>,
        appId: String,
        rulesOn: Boolean,
    ): Pair<SettingsStore, Set<String>> {
        val keywordOn = keywordOn(settings, blocked, appId)
        val policy =
            when {
                keywordOn && rulesOn -> AppPolicy.BOTH
                keywordOn -> AppPolicy.KEYWORD
                rulesOn -> AppPolicy.RULE
                else -> AppPolicy.OFF
            }
        return withPolicy(settings, blocked, appId, policy)
    }

    /** 这个应用是不是显式设置过（不是跟随默认） */
    fun isExplicit(settings: SettingsStore, blocked: Set<String>, appId: String): Boolean {
        if (appId in settings.appPolicy) return true
        if (settings.keywordAppMode[appId] == "off") return true
        if (appId in blocked) return true
        if (settings.keywordWhitelistOnly && appId in settings.keywordWhitelist) return true
        // 只关了词捕 / 明鉴 / 视觉、没动四态，也算单独设置过 —— 否则「恢复默认」不出现，用户没法一键还原
        if (isChannelExplicit(settings, appId)) return true
        if (isFingerOffExplicit(settings, appId)) return true
        if (isVisionExplicit(settings, appId)) return true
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
            // 恢复默认连单应用词捕 / 明鉴 / 视觉开关一起还原，否则「恢复默认」只还原了一半
            keywordOffApps = settings.keywordOffApps - appId,
            fingerOffApps = settings.fingerOffApps - appId,
            fingerOnApps = settings.fingerOnApps - appId,
            visionOffApps = settings.visionOffApps - appId,
            visionOnApps = settings.visionOnApps - appId,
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
