package li.gkd.app.ui.navigation

import androidx.compose.runtime.Composable
import androidx.navigation3.runtime.NavEntry
import li.gkd.app.ui.MainViewModel
import li.gkd.app.ui.PrivilegeServicePage
import li.gkd.app.ui.WebViewPage
import li.gkd.app.ui.home.BlockA11ySetupPage
import li.gkd.app.ui.home.HomePage
import li.gkd.app.ui.home.DiagPage
import li.gkd.app.ui.home.GkdHandRulesPage
import li.gkd.app.ui.home.GkdPage
import li.gkd.app.ui.home.KeywordPage
import li.gkd.app.ui.home.PolicyPage
import li.gkd.app.ui.home.SjRuleEditorPage
import li.gkd.app.ui.home.SjGroupEditorPage
import li.gkd.app.ui.home.SjRuleGroupEditorPage
import li.gkd.app.ui.home.SjAppRulesPage
import li.gkd.app.ui.home.SjRuleListPage
import li.gkd.app.ui.home.SjDebugPage
import li.gkd.app.ui.home.SjGesturePage
import li.gkd.app.ui.home.SjPrivilegePage
import li.gkd.app.ui.home.SelectorToolboxPage
import li.gkd.app.ui.home.NotificationTextPage
import li.gkd.app.ui.home.subsManageRoutePage
import li.gkd.app.ui.settings.AboutPage
import li.gkd.app.ui.settings.AppWhitelistPage
import li.gkd.app.ui.settings.ServiceScopeAppListPage
import li.gkd.app.ui.settings.ServiceScopeKind
import li.gkd.app.ui.settings.WorkModePage
import li.gkd.app.ui.subscription.ActionLogPage
import li.gkd.app.ui.subscription.AppConfigPage
import li.gkd.app.ui.subscription.CategoryEditorPage
import li.gkd.app.ui.subscription.RuleExcludeEditorPage
import li.gkd.app.ui.subscription.SubsAppGroupListPage
import li.gkd.app.ui.subscription.SubsAppListPage
import li.gkd.app.ui.subscription.SubsCategoryGroupPage
import li.gkd.app.ui.subscription.SubsCategoryPage
import li.gkd.app.ui.subscription.SubsGlobalGroupExcludePage
import li.gkd.app.ui.subscription.SubsGlobalGroupListPage
import li.gkd.app.ui.subscription.UpsertRuleGroupPage

/** Shared production route registry for both hosts. */
@Composable
fun GkAppNavigation() {
    val mainVm = MainViewModel.requireCurrent()
    GkNavigation(mainVm.navigator.backStack, mainVm.navigator::pop) { entry ->
        val route = entry.route
        NavEntry(
            entry,
            contentKey = entry.id,
            metadata = route.transition.toMetadata(),
        ) {
            when (route) {
                is SubsAppListRoute -> SubsAppListPage(route)
                is SubsAppGroupListRoute -> SubsAppGroupListPage(route)
                is SubsGlobalGroupListRoute -> SubsGlobalGroupListPage(route)
                is SubsGlobalGroupExcludeRoute -> SubsGlobalGroupExcludePage(route)
                is SubsCategoryRoute -> SubsCategoryPage(route)
                is SubsCategoryGroupRoute -> SubsCategoryGroupPage(route)
                is RuleExcludeEditorRoute -> RuleExcludeEditorPage(route)
                is AppConfigRoute -> AppConfigPage(route)
                is ActionLogRoute -> ActionLogPage(route)
                is UpsertRuleGroupRoute -> UpsertRuleGroupPage(route)
                is CategoryEditorRoute -> CategoryEditorPage(route)
                is WebViewRoute -> WebViewPage(route)

                BlockA11yAppListRoute -> ServiceScopeAppListPage(ServiceScopeKind.Disabled)
                CompanionScopeAppListRoute -> ServiceScopeAppListPage(ServiceScopeKind.Companion)
                EditBlockAppListRoute -> AppWhitelistPage()
                HomeRoute -> HomePage()
                KeywordRoute -> KeywordPage()
                PolicyRoute -> PolicyPage()
                KeywordAppRoute -> PolicyPage()
                DiagRoute -> DiagPage()
                GkdRoute -> GkdPage()
                GkdHandRulesRoute -> GkdHandRulesPage()
                SjRuleListRoute -> SjRuleListPage()
                SjDebugRoute -> SjDebugPage()
                SjGestureListRoute -> SjGesturePage()
                SjPrivilegeRoute -> SjPrivilegePage(SjPrivilegeRoute)
                SelectorToolboxRoute -> SelectorToolboxPage()
                is SjAppRulesRoute -> SjAppRulesPage(route)
                SubsManageRoute -> subsManageRoutePage()
                is SjRuleEditorRoute -> SjRuleEditorPage(route)
                is SjGroupEditorRoute -> SjGroupEditorPage(route)
                is SjRuleGroupEditorRoute -> SjRuleGroupEditorPage(route)
                NotificationTextRoute -> NotificationTextPage()
                WorkModeRoute -> WorkModePage()
                AboutRoute -> AboutPage()
                BlockA11ySetupRoute -> BlockA11ySetupPage()
                PrivilegeServiceRoute -> PrivilegeServicePage()
                // 闪净：工具类页面（动作提示/备份/高级/调试/快照/外部调用/磁贴）已移除
                else -> Unit
            }
        }
    }
}
