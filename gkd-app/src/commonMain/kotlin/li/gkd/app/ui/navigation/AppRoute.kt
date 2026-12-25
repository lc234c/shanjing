package li.gkd.app.ui.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable
import li.gkd.db.ActionLog

enum class RouteTransition {
    Standard,
    Editor,
}

/**
 * 所有路由都带同一套过渡。
 *
 * 2026-11-29：原来 Standard 返回空 map（=硬切，所以"应用列表没有动画"），
 * Editor 是另一套竖直滑入。现在统一成 GkNavigationTransitions.standard，
 * 页面切换手感一致，也不再出现"有的有动画、有的没有"。
 */
fun RouteTransition.toMetadata(): Map<String, Any> = GkNavigationTransitions.standard

@Serializable
sealed interface AppRoute : NavKey {
    val transition: RouteTransition
        get() = RouteTransition.Standard
}

@Serializable
data class AppConfigRoute(
    val appId: String,
    val focusLog: ActionLog? = null,
) : AppRoute

@Serializable data object CompanionScopeAppListRoute : AppRoute

@Serializable data object BlockA11yAppListRoute : AppRoute

@Serializable
data object EditBlockAppListRoute : AppRoute {
    override val transition
        get() = RouteTransition.Editor
}

@Serializable data object PrivilegeServiceRoute : AppRoute

@Serializable data class WebViewRoute(val initUrl: String) : AppRoute

@Serializable
data object ActionToastRoute : AppRoute {
    override val transition
        get() = RouteTransition.Editor
}

@Serializable
data object BlockA11ySetupRoute : AppRoute {
    override val transition
        get() = RouteTransition.Editor
}

@Serializable data object HomeRoute : AppRoute

@Serializable data object KeywordRoute : AppRoute

/** 认词的应用名单：哪些应用参与认词（与 GKD 的屏蔽名单无关） */
@Serializable data object KeywordAppRoute : AppRoute

/** 应用策略：每个应用按词捕 / 明鉴 / GKD 三路独立开关设置（底层兼容四态） */
@Serializable data object PolicyRoute : AppRoute

/** 诊断日志：词捕最近做了什么决策 */
@Serializable data object DiagRoute : AppRoute

/** GKD 继承功能聚合：订阅规则 + 手写规则 + 规则编写助手 */
@Serializable data object GkdRoute : AppRoute

/** GKD 手写规则管理：本地订阅里的规则组（编辑/匹配走 GKD） */
@Serializable data object GkdHandRulesRoute : AppRoute

/** 规则编写助手：给手写规则减负的四件工具（节点树/拼装/试运行/模板） */
@Serializable data object SelectorToolboxRoute : AppRoute

/** 本地规则总表：一指采集 + 手写，按应用合并 */
@Serializable data object SjRuleListRoute : AppRoute

/** 明鉴引擎调试面板：最近匹配明细 + 按应用分数门槛（1.8.0 可观测性） */
@Serializable data object SjDebugRoute : AppRoute

/** 1.8.0s 手势连点：独立纯坐标回放模块，不并入三路识别统计 */
@Serializable data object SjGestureListRoute : AppRoute

/** 1.8.2e 视觉识别参数与 OCR 模型（授权与取帧通道已并入 WorkModeRoute） */
@Serializable data object SjVisionRoute : AppRoute

/**
 * 任务组编辑器。payload 为空=新建，否则是组的 JSON（含若干步骤规则）。
 * 用 @Serializable class 带一个可空字符串参数，避免把整段 JSON 塞进路由 key。
 */
@Serializable data class SjGroupEditorRoute(val payload: String = "") : AppRoute

/**
 * 应用内指法分组编辑器。payload 为空=新建，否则是分组 JSON。
 * [appId] 是新分组预置的归属应用（从某应用详情页进入时带上）。
 */
@Serializable data class SjRuleGroupEditorRoute(
    val payload: String = "",
    val appId: String = "",
) : AppRoute

/** 应用规则页聚焦哪一类规则：本地（一指+自定义）或订阅组 */
@Serializable
enum class SjRulesFocus {
    LOCAL,
    SUBS,
}

/**
 * 单个应用的规则页。
 *
 * [focus] 决定进页只看哪一类：
 *  - LOCAL（默认）：一指规则 + 自定义规则组，去掉订阅区；
 *  - SUBS：订阅里这个应用的规则组，去掉本地编辑区。
 * 默认值保证旧入口与导航序列化兼容。
 */
@Serializable
data class SjAppRulesRoute(
    val appId: String,
    val focus: SjRulesFocus = SjRulesFocus.LOCAL,
) : AppRoute {
    override val transition
        get() = RouteTransition.Editor
}

/**
 * 订阅规则管理。
 *
 * 原来它是首页内部的 tab（selectTab），现在入口挪到「闪净一指」页里，
 * 改成正式路由，从一指页压栈进来、返回正好回到一指页。
 */
@Serializable data object SubsManageRoute : AppRoute

/** 自定义规则编辑页；payload 是 SjRuleSpec 的 JSON，null 表示新建 */
@Serializable
data class SjRuleEditorRoute(val payload: String? = null) : AppRoute {
    override val transition
        get() = RouteTransition.Editor
}



@Serializable
data object NotificationTextRoute : AppRoute {
    override val transition
        get() = RouteTransition.Editor
}

@Serializable data object A11yEventLogRoute : AppRoute

@Serializable
data class ActionLogRoute(
    val subsId: Long? = null,
    val appId: String? = null,
) : AppRoute

@Serializable data object ActivityLogRoute : AppRoute

@Serializable data object AboutRoute : AppRoute

@Serializable data object AdvancedPageRoute : AppRoute

@Serializable data object DebugSettingsRoute : AppRoute

@Serializable data object MatchDebugRoute : AppRoute

@Serializable data object ExternalCallsRoute : AppRoute

@Serializable data object QuickSettingsTilesRoute : AppRoute

@Serializable data object WorkModeRoute : AppRoute

@Serializable
data class CategoryEditorRoute(val subsId: Long, val categoryKey: Int? = null) : AppRoute {
    override val transition
        get() = RouteTransition.Editor
}

@Serializable
data class RuleExcludeEditorRoute(
    val subsId: Long,
    val groupKey: Int,
    val appId: String? = null,
) : AppRoute {
    override val transition
        get() = RouteTransition.Editor
}

@Serializable
data class SubsAppGroupListRoute(
    val subsItemId: Long,
    val appId: String,
    val focusGroupKey: Int? = null,
) : AppRoute

@Serializable data class SubsAppListRoute(val subsItemId: Long) : AppRoute

@Serializable data class SubsCategoryGroupRoute(val subsId: Long, val categoryKey: Int?) : AppRoute

@Serializable data class SubsCategoryRoute(val subsItemId: Long) : AppRoute

@Serializable
data class SubsGlobalGroupExcludeRoute(val subsItemId: Long, val groupKey: Int) : AppRoute

@Serializable
data class SubsGlobalGroupListRoute(val subsItemId: Long, val focusGroupKey: Int? = null) : AppRoute

@Serializable
data class UpsertRuleGroupRoute(
    val subsId: Long,
    val groupKey: Int? = null,
    val appId: String? = null,
    val forward: Boolean = false,
) : AppRoute {
    override val transition
        get() = RouteTransition.Editor
}

