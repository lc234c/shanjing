package li.gkd.app.settings

object AppScopePolicy {
    fun blocksCompanion(
        settings: SettingsStore,
        companionScope: Set<String>,
        appId: String,
    ): Boolean = settings.useAutomation && appId in companionScope

    fun blockedA11y(
        settings: SettingsStore,
        blockedMatch: Set<String>,
        blockedA11y: Set<String>,
    ): Set<String> = if (settings.blockA11yAppListFollowMatch) blockedMatch else blockedA11y

    fun blocksMatch(
        settings: SettingsStore,
        blockedMatch: Set<String>,
        blockedA11y: Set<String>,
        appId: String,
    ): Boolean {
        // 应用策略优先：仅认词 / 禁用 都意味着规则不参与。
        // 老的黑名单（blockedMatch）已经被 AppPolicies.of 吸收成对应策略，
        // 这里不再重复判断，避免两套判据各说各话。
        if (!AppPolicies.rulesOn(settings, blockedMatch, appId)) return true
        return settings.enableBlockA11yAppList &&
            appId in
                blockedA11y(
                    settings,
                    blockedMatch,
                    blockedA11y,
                )
    }
}
