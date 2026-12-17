/*
 * 闪净 —— 基于 gkd-kit/gkd 修改 (GPL-3.0-only)
 *
 * 应用策略：每个应用选一种模式，把「认词」和「规则」两个引擎的分工定死。
 *
 * 参考瞬启的「熔炉」：全局默认 + 逐应用覆盖 + 按模式分组 + 命中次数。
 * 和它的区别是闪净只有两个引擎（认词 / 订阅+一指规则），所以只有四态；
 * 数据落在 AppPolicies 里，旧字段（keywordAppMode / blockMatchAppList）
 * 仍会被同步写入，备份导出和回滚都不受影响。
 *
 * 性能（2026-12）：这个页面可能有上千个应用，之前用竖向滚动 Column 一次性
 * 组合全部行，每行还各自订阅一次 AppInfoRepository，进入时肉眼可见地卡。
 * 现在改成 LazyColumn + 页面级应用索引 + 预计算策略 + SQL 聚合命中数，
 * 并把「用户应用 / 全部 / 已设置」筛选放回顶部。
 */
package li.gkd.app.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import li.gkd.app.app.AppGroupFlags
import li.gkd.app.app.AppInfoRepository
import li.gkd.app.app.AppSort
import li.gkd.app.model.AppInfo
import li.gkd.app.rule.RuleConfigIndex
import li.gkd.app.rule.RuleGroupSummary
import li.gkd.app.rule.RuleSetting
import li.gkd.app.rule.RuleSwitchTarget
import li.gkd.app.rule.ruleGroupState
import li.gkd.app.settings.AppPolicies
import li.gkd.app.settings.AppPolicy
import li.gkd.app.settings.SettingsRepository
import li.gkd.app.sjrule.SjRuleStore
import li.gkd.app.state.Loadable
import li.gkd.app.subscription.SubscriptionRepository
import li.gkd.app.subscription.SubscriptionSnapshot
import li.gkd.app.ui.MainViewModel
import li.gkd.app.ui.component.GkFilterIconButton
import li.gkd.app.ui.component.GkIconButton
import li.gkd.app.ui.component.GkIcons
import li.gkd.app.ui.component.GkSwitch
import li.gkd.app.ui.image.GkAppIcon
import li.gkd.app.ui.navigation.SjAppRulesRoute
import li.gkd.app.ui.navigation.SjRulesFocus
import li.gkd.app.ui.option.AppGroupOption
import li.gkd.db.Db
import li.gkd.db.SubscriptionConfigStore
import li.gkd.db.SubscriptionIds
import org.jetbrains.compose.resources.stringResource

/** 筛选菜单里的排序项，和首页应用列表共用一套枚举，标签取自同一份资源 */
private val POLICY_SORTS = AppSort.options

/**
 * 筛选菜单里的「模式」一档。
 *
 * FOLLOW 单独列，因为它不对应某一个 AppPolicy 值 —— 它指的是「这个应用没有单独
 * 设置过」，引擎实际跑的是全局模式。
 */
private enum class PolicyModeFilter(val label: String, val policy: AppPolicy?) {
    ALL("全部", null),
    BOTH(AppPolicy.BOTH.label, AppPolicy.BOTH),
    KEYWORD(AppPolicy.KEYWORD.label, AppPolicy.KEYWORD),
    RULE(AppPolicy.RULE.label, AppPolicy.RULE),
    OFF(AppPolicy.OFF.label, AppPolicy.OFF),
    FOLLOW("跟随默认", null),
}

/**
 * 筛选菜单里的「规则」一档。
 *
 * 和「按模式」分开：模式讲的是这个应用怎么跑，规则讲的是它有没有规则可跑。
 * 两件事正交，所以单独一组，单选，默认「不限」。
 */
private enum class PolicyRuleFilter(val label: String) {
    ALL("不限"),
    HAS("有规则"),
    BLOCKED("未生效"),
}

/**
 * 一个应用的规则账本：订阅 / 一指 / 手写三处各有多少、其中多少真在跑。
 *
 * 订阅按组存，组里才是规则，所以订阅同时记「组」和「条」；
 * 一指只有条，手写只有组（组内条数另记）。
 * [running] 不算模式闸门，页面渲染时再按 policy.rulesOn 归零 —— 这样切开
 * 之后，弹层既能显示「规则本身开了几条」，也能显示「现在实际跑几条」。
 */
private data class AppRuleStat(
    val subGroups: Int = 0,
    val subRules: Int = 0,
    val subRunning: Int = 0,
    val subNames: String? = null,
    val fingerRules: Int = 0,
    val fingerRunning: Int = 0,
    val handGroups: Int = 0,
    val handRules: Int = 0,
    val handRunning: Int = 0,
    val globalGroups: Int = 0,
) {
    val total: Int get() = subRules + fingerRules + handRules
    val running: Int get() = subRunning + fingerRunning + handRunning
}

private data class PolicyRowUi(
    val app: AppInfo,
    val policy: AppPolicy,
    val explicit: Boolean,
    val hits: Int,
    /** 四态允许词捕、但被单应用开关关掉。列表副标题据此提示，和弹层开关保持一致 */
    val keywordMuted: Boolean,
)

private data class PolicySection(
    val key: String,
    val title: String,
    val rows: List<PolicyRowUi>,
)

private val cardShape = RoundedCornerShape(18.dp)

@Composable
fun PolicyPage() {
    val mainVm = MainViewModel.requireCurrent()
    val scope = rememberCoroutineScope()
    val store by SettingsRepository.settings.collectAsStateWithLifecycle()
    val blocked by SettingsRepository.blockMatchAppList.collectAsStateWithLifecycle()
    val catalogState by AppInfoRepository.state.collectAsStateWithLifecycle()
    val snapshot = catalogState.snapshot
    // 应用索引只算一次，行里的图标直接查它，不再各自订阅仓库
    val apps = remember(snapshot) { snapshot?.visibleApps.orEmpty() }
    val appIndex = remember(snapshot) { snapshot?.apps.orEmpty() }
    // 命中次数在 SQL 里聚合，不把上千条日志整表读进来再分组
    val hitRows by Db.actionLogDao.queryCountByApp().collectAsStateWithLifecycle(emptyList())
    val hits = remember(hitRows) { hitRows.associate { it.appId to it.count } }

    // 规则账本：订阅快照给「有几组/几条」，ruleGroupState 给订阅组实际开着几条，
    // 本地订阅的一指和手写再按组开关单独算。三份数据都已经是页面级 flow，
    // 这里只做一次聚合，行里查表，不给每行加订阅。
    val subsSnapshot by SubscriptionRepository.snapshotFlow.collectAsStateWithLifecycle()
    val groupSnapshot by ruleGroupState.collectAsStateWithLifecycle()
    // 订阅组 / 应用排除 / 分类这些开关直接订阅配置流：在别的页面关掉一个组，
    // 回到这页时数字能跟着变，不用等下一次订阅刷新。
    val ruleConfigs by
        SubscriptionConfigStore.observe().collectAsStateWithLifecycle(initialValue = null)
    val ruleConfigIndex = remember(ruleConfigs) { ruleConfigs?.let(::RuleConfigIndex) }
    val ruleStats =
        remember(subsSnapshot, groupSnapshot, ruleConfigIndex) {
            buildAppRuleStats(subsSnapshot, groupSnapshot.value?.groups, ruleConfigIndex)
        }

    var input by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    // 筛选状态持久化到设置：下次进入保留上次选择，而不是每次回到默认。
    var sort by remember { mutableIntStateOf(store.policySort) }
    // 默认只看用户应用：系统应用数量大又几乎不设策略，默认勾上只是噪声。
    // 菜单里想看系统应用时再单独勾；filtered 基准在 PolicyFilterButton 里同步改为 User。
    var groupType by remember { mutableIntStateOf(store.policyGroupType) }
    var modeFilter by remember {
        mutableStateOf(
            runCatching { PolicyModeFilter.valueOf(store.policyModeFilter) }.getOrDefault(PolicyModeFilter.ALL),
        )
    }
    var ruleFilter by remember {
        mutableStateOf(
            runCatching { PolicyRuleFilter.valueOf(store.policyRuleFilter) }.getOrDefault(PolicyRuleFilter.ALL),
        )
    }
    var menuOpen by remember { mutableStateOf(false) }
    var editingDefault by remember { mutableStateOf(false) }
    var editingApp by remember { mutableStateOf<String?>(null) }
    // 批量选择：进入后行点击变勾选，可全选/反选，再一次性设置同一个模式
    var selectionMode by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var batchDialog by remember { mutableStateOf(false) }

    val visitOrder by Db.appLastVisitDao.query().collectAsStateWithLifecycle(emptyList())
    val recentTrigger by
        produceState(emptyList<String>(), sort) {
            // 只有选到「按最近触发」才查这张表，其它排序下不订阅，省一次全表 DISTINCT
            if (sort == AppSort.ByActionTime.value) {
                Db.actionLogDao.queryLatestUniqueAppIds().collect { value = it }
            } else {
                value = emptyList()
            }
        }
    val visitIndex = remember(visitOrder) { visitOrder.withIndex().associate { it.value to it.index } }
    val recentIndex = remember(recentTrigger) { recentTrigger.withIndex().associate { it.value to it.index } }

    // 输入防抖：不这样做每敲一个字都要重算全表
    LaunchedEffect(input) {
        if (input != query) {
            delay(220)
            query = input
        }
    }

    val defaultPolicy = AppPolicies.defaultOf(store)
    // 规则筛选只筛显示，不筛计数：菜单里的「有规则 12 / 未生效 2」是当前
    // 其它筛选下的全集，点进去之前就知道会剩几个。
    val rowsAndCounts =
        remember(
            apps,
            store,
            blocked,
            hits,
            query,
            groupType,
            modeFilter,
            ruleFilter,
            ruleStats,
        ) {
            val q = query.trim()
            var withRules = 0
            var ruleBlocked = 0
            val list =
                apps.mapNotNull { app ->
                    val flag = if (app.isSystem) AppGroupFlags.System else AppGroupFlags.User
                    if (groupType and flag == 0) return@mapNotNull null
                    if (
                        q.isNotEmpty() &&
                            !app.name.contains(q, ignoreCase = true) &&
                            !app.id.contains(q, ignoreCase = true)
                    ) {
                        return@mapNotNull null
                    }
                    val explicit = AppPolicies.isExplicit(store, blocked, app.id)
                    val policy = AppPolicies.of(store, blocked, app.id)
                    // 模式筛选：FOLLOW 看的是「有没有单独设置」，其余四种看显式策略值。
                    // 跟随默认的应用即使策略值恰好等于 BOTH，也不该出现在「双引擎叠加」里。
                    when (modeFilter) {
                        PolicyModeFilter.ALL -> Unit
                        PolicyModeFilter.FOLLOW -> if (explicit) return@mapNotNull null
                        else -> if (!explicit || policy != modeFilter.policy) return@mapNotNull null
                    }
                    val hasRules = (ruleStats[app.id]?.total ?: 0) > 0
                    if (hasRules) {
                        withRules++
                        if (!policy.rulesOn) ruleBlocked++
                    }
                    when (ruleFilter) {
                        PolicyRuleFilter.ALL -> Unit
                        PolicyRuleFilter.HAS -> if (!hasRules) return@mapNotNull null
                        PolicyRuleFilter.BLOCKED ->
                            if (!hasRules || policy.rulesOn) return@mapNotNull null
                    }
                    PolicyRowUi(
                        app = app,
                        policy = policy,
                        explicit = explicit,
                        hits = hits[app.id] ?: 0,
                        // 四态允许词捕，却被单应用开关关掉 —— 列表里也要能看出来
                        keywordMuted = policy.keywordOn && app.id in store.keywordOffApps,
                    )
                }
            list to (withRules to ruleBlocked)
        }
    val rows = rowsAndCounts.first
    val ruleCounts = rowsAndCounts.second

    // 名称序是 apps 自带的（平台 Collator），其余排序都按索引补位，没有记录的排在最后
    val sortedRows =
        remember(rows, sort, visitIndex, recentIndex) {
            when (sort) {
                AppSort.ByUsedTime.value -> rows.sortedBy { visitIndex[it.app.id] ?: Int.MAX_VALUE }
                AppSort.ByActionTime.value ->
                    rows.sortedBy { recentIndex[it.app.id] ?: Int.MAX_VALUE }
                AppSort.ByTriggerCount.value -> rows.sortedByDescending { it.hits }
                else -> rows
            }
        }

    val sections =
        remember(sortedRows, defaultPolicy) {
            buildList {
                // 禁用单独抽出来垫底：它和「跟随默认」语义相反，混在模式序列里时，
                // 只设过禁用的用户一进页面先看到一串「已关掉」的条目。
                AppPolicy.entries.filterNot { it == AppPolicy.OFF }.forEach { policy ->
                    val group = sortedRows.filter { it.explicit && it.policy == policy }
                    if (group.isNotEmpty()) {
                        add(PolicySection(policy.value, "${policy.label} · ${group.size}", group))
                    }
                }
                val follow = sortedRows.filterNot { it.explicit }
                if (follow.isNotEmpty()) {
                    add(
                        PolicySection(
                            "default",
                            "跟随默认（${defaultPolicy.label}）· ${follow.size}",
                            follow,
                        ),
                    )
                }
                val offGroup = sortedRows.filter { it.explicit && it.policy == AppPolicy.OFF }
                if (offGroup.isNotEmpty()) {
                    add(PolicySection(AppPolicy.OFF.value, "${AppPolicy.OFF.label} · ${offGroup.size}", offGroup))
                }
            }
        }

    fun apply(appId: String, policy: AppPolicy) {
        val (next, nextBlocked) =
            AppPolicies.withPolicy(
                SettingsRepository.settings.value,
                SettingsRepository.blockMatchAppList.value,
                appId,
                policy,
            )
        SettingsRepository.updateSettings { next }
        scope.launch { SettingsRepository.saveBlockMatchAppList(nextBlocked) }
    }

    fun reset(appId: String) {
        val (next, nextBlocked) =
            AppPolicies.withDefault(
                SettingsRepository.settings.value,
                SettingsRepository.blockMatchAppList.value,
                appId,
            )
        SettingsRepository.updateSettings { next }
        scope.launch { SettingsRepository.saveBlockMatchAppList(nextBlocked) }
    }

    /**
     * 批量设置。
     *
     * 逐条套用同一个「上一版 settings」，而不是每条都读一次仓库：
     * 后者在几十上百个应用时会把 updateSettings 写成 N 次，每次都要通知全部订阅者。
     */
    fun applyMany(appIds: Collection<String>, policy: AppPolicy) {
        var nextSettings = SettingsRepository.settings.value
        var nextBlocked = SettingsRepository.blockMatchAppList.value
        appIds.forEach { appId ->
            val (settings, blockedList) =
                AppPolicies.withPolicy(nextSettings, nextBlocked, appId, policy)
            nextSettings = settings
            nextBlocked = blockedList
        }
        SettingsRepository.updateSettings { nextSettings }
        scope.launch { SettingsRepository.saveBlockMatchAppList(nextBlocked) }
    }

    // 当前筛选结果，全选/反选都只作用于看得见的行
    val visibleIds = remember(sections) { sections.flatMap { section -> section.rows.map { it.app.id } } }

    SjPage(
        title = "应用策略",
        onBack = mainVm.navigator::pop,
        subtitle = "每个应用单独选走哪个引擎",
        scrollable = false,
    ) {
        Column(Modifier.fillMaxSize()) {
            if (selectionMode) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        if (selected.isEmpty()) "选择要批量设置的应用" else "已选 ${selected.size} 个",
                        fontSize = 14.sp,
                        color = SjColor.TextMain,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                    )
                    val compact = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                    TextButton(
                        onClick = { selected = visibleIds.toSet() },
                        contentPadding = compact,
                    ) { Text("全选", fontSize = 13.sp) }
                    TextButton(
                        onClick = {
                            selected = visibleIds.filterNot { it in selected }.toSet()
                        },
                        contentPadding = compact,
                    ) { Text("反选", fontSize = 13.sp) }
                    TextButton(
                        enabled = selected.isNotEmpty(),
                        onClick = { batchDialog = true },
                        contentPadding = compact,
                    ) { Text("设置", fontSize = 13.sp) }
                    TextButton(
                        onClick = {
                            selectionMode = false
                            selected = emptySet()
                        },
                        contentPadding = compact,
                    ) { Text("完成", fontSize = 13.sp) }
                }
            } else {
                SjGroup(null) {
                    GlobalPolicyCard(defaultPolicy) { editingDefault = true }
                }
            }

            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    singleLine = true,
                    placeholder = {
                        Text("搜索应用名或包名", fontSize = 13.sp, color = SjColor.Foot)
                    },
                    modifier = Modifier.weight(1f),
                )
                if (!selectionMode) {
                    Spacer(Modifier.width(4.dp))
                    GkIconButton(
                        imageVector = GkIcons.Check,
                        onClick = { selectionMode = true },
                        contentDescription = "批量选择",
                    )
                }
                Spacer(Modifier.width(4.dp))
                PolicyFilterButton(
                    sort = sort,
                    groupType = groupType,
                    expanded = menuOpen,
                    onExpand = { menuOpen = true },
                    onDismiss = { menuOpen = false },
                    onSort = {
                        sort = it.value
                        SettingsRepository.updateSettings { s -> s.copy(policySort = it.value) }
                    },
                    onGroupType = {
                        groupType = it
                        SettingsRepository.updateSettings { s -> s.copy(policyGroupType = it) }
                    },
                    mode = modeFilter,
                    onMode = {
                        modeFilter = it
                        SettingsRepository.updateSettings { s -> s.copy(policyModeFilter = it.name) }
                    },
                    rule = ruleFilter,
                    ruleCounts = ruleCounts,
                    onRule = {
                        ruleFilter = it
                        SettingsRepository.updateSettings { s -> s.copy(policyRuleFilter = it.name) }
                    },
                )
            }

            Spacer(Modifier.height(2.dp))
            if (apps.isEmpty()) {
                Spacer(Modifier.height(6.dp))
                SjGroup(null) { SjRow(title = "正在读取应用列表…") }
                return@Column
            }

            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = 16.dp),
            ) {
                if (sections.isEmpty()) {
                    item(key = "empty") {
                        Spacer(Modifier.height(6.dp))
                        SjGroup(null) {
                            SjRow(
                                title = "没有匹配的应用",
                                value =
                                    when {
                                        ruleFilter == PolicyRuleFilter.BLOCKED ->
                                            "「未生效」下暂时没有应用"
                                        ruleFilter == PolicyRuleFilter.HAS ->
                                            "「有规则」下暂时没有应用"
                                        modeFilter != PolicyModeFilter.ALL ->
                                            "「${modeFilter.label}」下暂时没有应用"
                                        else -> "换个词或筛选试试"
                                    },
                            )
                        }
                    }
                }
                sections.forEach { section ->
                    item(key = "h:${section.key}", contentType = "header") {
                        Text(
                            section.title,
                            fontSize = 12.sp,
                            color = SjColor.TextSub,
                            letterSpacing = 0.6.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(start = 6.dp, top = 14.dp, bottom = 6.dp),
                        )
                    }
                    itemsIndexed(
                        items = section.rows,
                        key = { _, row -> row.app.id },
                        contentType = { _, _ -> "app" },
                    ) { index, row ->
                        PolicyRow(
                            app = row.app,
                            policy = row.policy,
                            followed = !row.explicit,
                            keywordMuted = row.keywordMuted,
                            hits = row.hits,
                            ruleStat = ruleStats[row.app.id],
                            isFirst = index == 0,
                            isLast = index == section.rows.lastIndex,
                            catalog = appIndex,
                            selectionMode = selectionMode,
                            selected = row.app.id in selected,
                        ) {
                            if (selectionMode) {
                                selected =
                                    if (row.app.id in selected) selected - row.app.id
                                    else selected + row.app.id
                            } else {
                                editingApp = row.app.id
                            }
                        }
                    }
                }
                item(key = "note") {
                    SjNote(
                        "「禁用」和「词捕引擎」会让订阅规则不参与这个应用；" +
                            "「GKD 引擎」会让词捕连扫描都不做。分不清时先留默认，真跳不过再单独调。",
                    )
                }
            }
        }
    }

    if (editingDefault) {
        PolicyDialog(
            title = "全局模式",
            current = defaultPolicy,
            allowReset = false,
            onDismiss = { editingDefault = false },
            onPick = { policy ->
                editingDefault = false
                SettingsRepository.updateSettings { AppPolicies.withDefaultPolicy(it, policy) }
            },
            onReset = {},
        )
    }

    val editing = editingApp
    if (editing != null) {
        val app = apps.firstOrNull { it.id == editing }
        val current = AppPolicies.of(store, blocked, editing)
        val explicit = AppPolicies.isExplicit(store, blocked, editing)
        AppPolicySheet(
            appId = editing,
            appName = app?.name?.ifBlank { editing } ?: editing,
            current = current,
            followed = !explicit,
            hits = hits[editing] ?: 0,
            stat = ruleStats[editing],
            catalog = appIndex,
            onDismiss = { editingApp = null },
            onPick = { policy -> apply(editing, policy) },
            onReset = { reset(editing) },
            // 两行账本拆成两个目标页：订阅规则只看订阅组，本地规则只看一指+自定义，
            // 各看各的，不再在一页里把订阅和本地堆在一起。
            onOpenSubscription = {
                editingApp = null
                mainVm.navigator.navigate(SjAppRulesRoute(editing, SjRulesFocus.SUBS))
            },
            onOpenLocalRules = {
                editingApp = null
                mainVm.navigator.navigate(SjAppRulesRoute(editing, SjRulesFocus.LOCAL))
            },
        )
    }

    if (batchDialog) {
        val count = selected.size
        PolicyDialog(
            title = "给 $count 个应用设置",
            current = null,
            allowReset = false,
            onDismiss = { batchDialog = false },
            onPick = { policy ->
                batchDialog = false
                val targets = selected
                applyMany(targets, policy)
                selectionMode = false
                selected = emptySet()
            },
            onReset = {},
        )
    }
}

/**
 * 顶部那张「全局模式」卡。
 *
 * 原来只有一行 `SjRow("全局默认", value = 策略名)`，标题看不出「没单独设置的应用都
 * 跟随它」这层意思，卡底也没说明「跳不过时该去下面改哪个应用」。现在补了副标题和
 * 一行指路小字，外层仍是 SjGroup，圆角描边跟别的卡一致。
 */
@Composable
private fun GlobalPolicyCard(policy: AppPolicy, onClick: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 14.dp, end = 14.dp, top = 13.dp, bottom = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Text(
                    "全局模式",
                    fontSize = 15.5.sp,
                    color = SjColor.TextMain,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.2.sp,
                )
                Text(
                    "没有单独设置的应用都用这个",
                    fontSize = 12.sp,
                    color = Color(0xFF6F8578),
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(top = 1.dp),
            ) {
                Text(
                    policy.label,
                    fontSize = 13.sp,
                    color = SjColor.Green,
                    fontWeight = FontWeight.Medium,
                )
                Text("›", fontSize = 16.sp, color = SjColor.Foot, modifier = Modifier.padding(start = 5.dp))
            }
        }
        Box(
            Modifier
                .padding(top = 11.dp)
                .fillMaxWidth()
                .height(1.dp)
                .background(Color(0xFFF0F4EF)),
        )
        Text(
            "跳不过的应用，请在下方应用内开启 GKD 引擎或双引擎叠加",
            fontSize = 11.5.sp,
            color = SjColor.Foot,
            lineHeight = 18.sp,
            modifier = Modifier.padding(top = 10.dp),
        )
    }
}

/**
 * 搜索框右边的漏斗：排序 / 按模式 / 显示范围 / 只看单独设置，四组都是 chip。
 *
 * 2026-12：原来是列表项 + 右侧 radio/checkbox，一个 MenuItem 固定 48dp，13 项加
 * 上去菜单有 736dp，从漏斗下方展开只剩 540dp，最后两组必须滚动才看得到。换成
 * FlowRow 药丸后整块约 310dp，一屏放完还剩三分之一。
 *
 * 单选组（排序 / 按模式）点完立即关；复选组（显示范围 / 筛选）不关，因为经常要
 * 连点两下（比如先关系统应用再勾只看单独设置）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PolicyFilterButton(
    sort: Int,
    groupType: Int,
    mode: PolicyModeFilter,
    rule: PolicyRuleFilter,
    ruleCounts: Pair<Int, Int>,
    expanded: Boolean,
    onExpand: () -> Unit,
    onDismiss: () -> Unit,
    onSort: (AppSort) -> Unit,
    onGroupType: (Int) -> Unit,
    onMode: (PolicyModeFilter) -> Unit,
    onRule: (PolicyRuleFilter) -> Unit,
) {
    Box {
        GkFilterIconButton(
            filtered =
                mode != PolicyModeFilter.ALL ||
                    rule != PolicyRuleFilter.ALL ||
                    sort != AppSort.ByAppName.value ||
                    // 默认只看用户应用，勾了系统应用才算「已筛选」
                    groupType != AppGroupFlags.User,
            onClick = onExpand,
        )
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = onDismiss,
            modifier = Modifier.width(252.dp),
        ) {
            PolicyChipGroup(title = "排序", hint = "单选") {
                AppSort.options.forEach { option ->
                    PolicyChip(
                        text = stringResource(option.labelResource),
                        selected = sort == option.value,
                        onClick = {
                            onSort(option)
                            onDismiss()
                        },
                    )
                }
            }
            PolicyChipGroup(title = "按模式", hint = "单选") {
                PolicyModeFilter.entries.forEach { option ->
                    PolicyChip(
                        text = option.label,
                        selected = mode == option,
                        onClick = {
                            onMode(option)
                            onDismiss()
                        },
                    )
                }
            }
            PolicyChipGroup(title = "规则", hint = "单选") {
                PolicyRuleFilter.entries.forEach { option ->
                    val text =
                        when (option) {
                            PolicyRuleFilter.ALL -> option.label
                            PolicyRuleFilter.HAS -> "${option.label} ${ruleCounts.first}"
                            PolicyRuleFilter.BLOCKED -> "${option.label} ${ruleCounts.second}"
                        }
                    PolicyChip(
                        text = text,
                        selected = rule == option,
                        onClick = {
                            onRule(option)
                            onDismiss()
                        },
                    )
                }
            }
            PolicyChipGroup(title = "显示范围", hint = "可多选") {
                AppGroupOption.normalObjects.forEach { option ->
                    val next = option.invert(groupType)
                    PolicyChip(
                        text = stringResource(option.labelResource),
                        selected = option.include(groupType),
                        enabled = next != 0,
                        checkable = true,
                        onClick = { onGroupType(next) },
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}

/** 菜单里的一组：标题在左、单选/可多选提示在右，下面一排会自动换行的 chip */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PolicyChipGroup(
    title: String,
    hint: String,
    content: @Composable FlowRowScope.() -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 14.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                fontSize = 11.5.sp,
                color = SjColor.Green,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.3.sp,
            )
            Spacer(Modifier.weight(1f))
            Text(text = hint, fontSize = 10.sp, color = SjColor.Foot)
        }
        FlowRow(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
            content = content,
        )
    }
}

/**
 * 单个筛选药丸。
 *
 * chip 没有 radio / checkbox 的形态提示，所以用颜色区分语义：单选用主绿实底白字
 * （一组里只亮一个），复选用浅绿底 + 勾，可以同时亮多个。
 */
@Composable
private fun PolicyChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    checkable: Boolean = false,
    enabled: Boolean = true,
) {
    val shape = RoundedCornerShape(14.dp)
    val bg =
        when {
            selected && checkable -> Color(0xFFEAF4E4)
            selected -> SjColor.Green
            else -> Color(0xFFF4F7F2)
        }
    val fg =
        when {
            !enabled -> Color(0xFFB9C4BC)
            selected && checkable -> Color(0xFF0F5D34)
            selected -> Color.White
            else -> Color(0xFF4A6154)
        }
    val lineColor =
        when {
            selected -> SjColor.Green
            else -> Color(0xFFE4EBE1)
        }
    Row(
        modifier =
            Modifier
                .height(28.dp)
                .clip(shape)
                .background(bg)
                .border(1.dp, lineColor, shape)
                .clickable(enabled = enabled, onClick = onClick)
                .padding(horizontal = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selected && checkable) {
            Icon(
                imageVector = GkIcons.Check,
                contentDescription = null,
                tint = SjColor.Green,
                modifier = Modifier.size(11.dp),
            )
            Spacer(Modifier.width(4.dp))
        }
        Text(
            text = text,
            fontSize = 12.sp,
            color = fg,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            maxLines = 1,
        )
    }
}

/** 分组卡内的一行：首行上圆角、末行下圆角，中间拼成一张连续的白卡 */
@Composable
private fun PolicyRow(
    app: AppInfo,
    policy: AppPolicy,
    followed: Boolean,
    keywordMuted: Boolean,
    hits: Int,
    ruleStat: AppRuleStat?,
    isFirst: Boolean,
    isLast: Boolean,
    catalog: Map<String, AppInfo>,
    selectionMode: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val shape =
        RoundedCornerShape(
            topStart = if (isFirst) 18.dp else 0.dp,
            topEnd = if (isFirst) 18.dp else 0.dp,
            bottomStart = if (isLast) 18.dp else 0.dp,
            bottomEnd = if (isLast) 18.dp else 0.dp,
        )
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(SjColor.Card),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clickable { onClick() }
                    .padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GkAppIcon(appId = app.id, size = 26.dp, catalog = catalog)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    app.name.ifBlank { app.id },
                    fontSize = 15.sp,
                    color = SjColor.TextMain,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    buildString {
                        append(policy.label)
                        if (followed) append("（默认）")
                        if (keywordMuted) append(" · 词捕已单关")
                        if (hits > 0) append(" · 命中 $hits 次")
                    },
                    fontSize = 11.sp,
                    color =
                        if (policy == AppPolicy.OFF) SjColor.Foot
                        else if (keywordMuted) SjColor.Warn
                        else SjColor.TextSub,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            RuleCountPill(stat = ruleStat, blocked = !policy.rulesOn)
            if (selectionMode) {
                Checkbox(
                    checked = selected,
                    onCheckedChange = null,
                    colors = CheckboxDefaults.colors(checkedColor = SjColor.Green),
                    modifier = Modifier.padding(start = 4.dp),
                )
            } else {
                Text(
                    "›",
                    fontSize = 18.sp,
                    color = SjColor.Foot,
                    modifier = Modifier.padding(start = 6.dp),
                )
            }
        }
        if (!isLast) SjDivider(startIndent = 48)
    }
}

/**
 * 行尾的规则条数胶囊。
 *
 * 只在真的有规则时画：1000 多个应用里绝大多数没有规则，全画成灰块会把列表
 * 变成噪点。模式把规则挡住时换琥珀色并加「未生效」，这是「设了却没跑」的
 * 唯一提示位，比进二级页才发现要早得多。
 */
@Composable
private fun RuleCountPill(stat: AppRuleStat?, blocked: Boolean) {
    val total = stat?.total ?: 0
    if (total <= 0) return
    Text(
        text = if (blocked) "$total 条 · 未生效" else "$total 条",
        fontSize = 10.5.sp,
        color = if (blocked) Color(0xFFA8762F) else Color(0xFF3F6B1E),
        fontWeight = if (blocked) FontWeight.Normal else FontWeight.SemiBold,
        maxLines = 1,
        modifier =
            Modifier
                .padding(start = 6.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(if (blocked) Color(0xFFFBF2E3) else Color(0xFFEDF7DC))
                .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

/**
 * 点应用后的弹层：上半是模式，下半是这个应用的规则账本。
 *
 * 这里刻意不跳页：这一页最主要的动作还是切模式，跳页会把一次点击变成两次。
 * 切完弹层不关，下面的「在跑 0 条」和琥珀提示会立刻跟着变，改没改对当场可见。
 * 规则本身仍回原来的页面改（订阅 / 一指 / 手写各归各的编辑器），这里只做汇总和入口。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppPolicySheet(
    appId: String,
    appName: String,
    current: AppPolicy,
    followed: Boolean,
    hits: Int,
    stat: AppRuleStat?,
    catalog: Map<String, AppInfo>,
    onDismiss: () -> Unit,
    onPick: (AppPolicy) -> Unit,
    onReset: () -> Unit,
    onOpenSubscription: () -> Unit,
    onOpenLocalRules: () -> Unit,
) {
    val total = stat?.total ?: 0
    val running = if (current.rulesOn) stat?.running ?: 0 else 0
    // 单应用通道开关直接读仓库：开关一拨就重组，不用把状态从外层传进来
    val store by SettingsRepository.settings.collectAsStateWithLifecycle()
    val keywordAllowed = appId !in store.keywordOffApps
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xFFFBFDFA),
        scrimColor = Color(0x570A1A12),
        dragHandle = {
            Box(
                Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .width(36.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(Color(0xFFD6E2D4)),
                )
            }
        },
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 20.dp),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GkAppIcon(appId = appId, size = 36.dp, catalog = catalog)
                Column(Modifier.weight(1f).padding(start = 11.dp)) {
                    Text(
                        appName,
                        fontSize = 17.sp,
                        color = SjColor.TextMain,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        buildString {
                            append(current.label)
                            if (followed) append(" · 跟随默认")
                            if (hits > 0) append(" · 命中 $hits 次")
                        },
                        fontSize = 11.sp,
                        color = SjColor.Foot,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                Box(
                    Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(Color(0xFFEEF3EC))
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("✕", fontSize = 13.sp, color = SjColor.TextSub)
                }
            }

            Row(
                Modifier.fillMaxWidth().padding(start = 2.dp, end = 2.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "模式",
                    fontSize = 12.sp,
                    color = SjColor.TextSub,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 0.3.sp,
                )
                Spacer(Modifier.weight(1f))
                if (!followed) {
                    Text(
                        "恢复默认",
                        fontSize = 11.5.sp,
                        color = SjColor.Green,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.clickable(onClick = onReset),
                    )
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                AppPolicy.entries.forEach { policy ->
                    SjModeChip(policy.label, policy == current) { onPick(policy) }
                }
            }
            EngineChannelBlock(
                engineOn = current.keywordOn,
                keywordAllowed = keywordAllowed,
                globalKeywordOn = store.keywordEnabled,
                onKeyword = { on ->
                    SettingsRepository.updateSettings {
                        AppPolicies.withChannel(it, appId, keywordOn = on)
                    }
                },
            )

            Box(
                Modifier
                    .padding(top = 12.dp, bottom = 10.dp)
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(Color(0xFFEDF2EA)),
            )

            Row(
                Modifier.fillMaxWidth().padding(start = 2.dp, end = 2.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "规则 · 共 $total 条",
                    fontSize = 12.sp,
                    color = SjColor.TextSub,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 0.3.sp,
                )
                Spacer(Modifier.weight(1f))
                if (total > 0) {
                    Text("在跑 $running 条", fontSize = 11.sp, color = SjColor.Foot)
                }
            }

            if (total == 0) {
                Text(
                    "这个应用还没有规则。一指采集的或手写的规则组都会记在这里。",
                    fontSize = 11.5.sp,
                    color = SjColor.TextSub,
                    lineHeight = 18.sp,
                    modifier = Modifier.padding(start = 2.dp, top = 4.dp),
                )
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onOpenLocalRules)
                        .padding(start = 2.dp, top = 8.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "去添加规则",
                        fontSize = 12.5.sp,
                        color = SjColor.Green,
                        fontWeight = FontWeight.Medium,
                    )
                    Text("›", fontSize = 16.sp, color = SjColor.Foot, modifier = Modifier.padding(start = 3.dp))
                }
            } else {
                if (stat != null && stat.subRules > 0) {
                    SheetRuleRow(
                        title = "订阅规则",
                        subtitle = stat.subNames ?: "外部订阅",
                        value = "${stat.subGroups} 组 ${stat.subRules} 条",
                        onClick = onOpenSubscription,
                    )
                }
                if (stat != null && stat.fingerRules > 0) {
                    SheetRuleRow(
                        title = "一指规则",
                        subtitle = "闪净一指采集",
                        value = "${stat.fingerRules} 条",
                        onClick = onOpenLocalRules,
                    )
                }
                if (stat != null && stat.handGroups > 0) {
                    SheetRuleRow(
                        title = "手写规则组",
                        subtitle = "本地 · ${stat.handGroups} 个组",
                        value = "${stat.handGroups} 组 ${stat.handRules} 条",
                        onClick = onOpenLocalRules,
                    )
                }
            }

            if (total > 0 && !current.rulesOn) {
                val warnShape = RoundedCornerShape(12.dp)
                Row(
                    Modifier
                        .padding(top = 10.dp)
                        .fillMaxWidth()
                        .clip(warnShape)
                        .background(Color(0xFFFDF4E6))
                        .border(1.dp, Color(0xFFF3E4CB), warnShape)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "现在是「${current.label}」，上面 $total 条一条都不会跑。",
                        fontSize = 11.5.sp,
                        color = Color(0xFF8A5F22),
                        lineHeight = 18.sp,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        "改成双引擎叠加",
                        fontSize = 11.5.sp,
                        color = SjColor.Green,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        modifier =
                            Modifier
                                .padding(start = 8.dp)
                                .clickable { onPick(AppPolicy.BOTH) },
                    )
                }
            }

            val globalCount = stat?.globalGroups ?: 0
            if (globalCount > 0) {
                Text(
                    "另有 $globalCount 个全局组作用于此应用，可在「闪净一指 › 全局手写组」里排除。",
                    fontSize = 11.sp,
                    color = SjColor.Foot,
                    lineHeight = 16.sp,
                    modifier = Modifier.padding(start = 2.dp, top = 10.dp),
                )
            }
        }
    }
}

/**
 * 单应用的词捕开关。
 *
 * 只决定「本应用允不允许」，实际是否生效还要过全局总闸，所以下面带一行状态，
 * 不靠开关假装生效。模式不含语义引擎时整块置灰，但保留用户设过的值，
 * 切回词捕引擎原样恢复。角探已在 1.4.8 移除，这里只剩词捕一项。
 */
@Composable
private fun EngineChannelBlock(
    engineOn: Boolean,
    keywordAllowed: Boolean,
    globalKeywordOn: Boolean,
    onKeyword: (Boolean) -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier
            .padding(top = 13.dp)
            .fillMaxWidth()
            .alpha(if (engineOn) 1f else 0.45f)
            .clip(shape)
            .background(Color(0xFFF4F9F0))
            .border(1.dp, Color(0xFFDFEBD5), shape)
            .padding(horizontal = 12.dp, vertical = 11.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "词捕引擎 · 本应用",
                fontSize = 12.sp,
                color = SjColor.Green,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.2.sp,
            )
            Spacer(Modifier.weight(1f))
            val tagShape = RoundedCornerShape(8.dp)
            Text(
                when {
                    !engineOn -> "当前模式不跑"
                    !keywordAllowed -> "已单独设置"
                    else -> "默认允许"
                },
                fontSize = 10.sp,
                color = if (engineOn) Color(0xFF5C7A63) else Color(0xFF8A5F22),
                modifier =
                    Modifier
                        .clip(tagShape)
                        .background(if (engineOn) Color.White else Color(0xFFFDF4E6))
                        .border(1.dp, if (engineOn) Color(0xFFDFEBD5) else Color(0xFFF3E4CB), tagShape)
                        .padding(horizontal = 7.dp, vertical = 2.dp),
            )
        }
        ChannelSwitchRow(
            title = "词捕",
            subtitle = "认字 · 倒计时确认",
            state =
                when {
                    !engineOn -> "当前模式不跑"
                    !keywordAllowed -> "本应用已关"
                    !globalKeywordOn -> "全局「词捕」未开，暂不生效"
                    else -> "生效中"
                },
            active = engineOn && keywordAllowed && globalKeywordOn,
            checked = keywordAllowed,
            enabled = engineOn,
            onChange = onKeyword,
        )
    }
}

@Composable
private fun ChannelSwitchRow(
    title: String,
    subtitle: String,
    state: String,
    active: Boolean,
    checked: Boolean,
    enabled: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 10.dp)) {
            Text(
                title,
                fontSize = 14.5.sp,
                color = SjColor.TextMain,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                subtitle,
                fontSize = 10.5.sp,
                color = Color(0xFF7C9083),
                modifier = Modifier.padding(top = 2.dp),
            )
            Text(
                state,
                fontSize = 9.5.sp,
                color =
                    when {
                        active -> SjColor.Green
                        enabled -> Color(0xFFA2693F)
                        else -> SjColor.Foot
                    },
                modifier = Modifier.padding(top = 3.dp),
            )
        }
        GkSwitch(
            checked = checked,
            onCheckedChange = if (enabled) onChange else null,
            enabled = enabled,
        )
    }
}

/** 弹层里的一行规则来源：标题 + 来源小字 + 右侧数量 */
@Composable
private fun SheetRuleRow(title: String, subtitle: String, value: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 2.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                fontSize = 14.5.sp,
                color = SjColor.TextMain,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                subtitle,
                fontSize = 11.sp,
                color = SjColor.Foot,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 1.dp),
            )
        }
        Text(
            value,
            fontSize = 12.sp,
            color = Color(0xFF3F6B1E),
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            modifier = Modifier.padding(start = 8.dp),
        )
        Text("›", fontSize = 18.sp, color = SjColor.Foot, modifier = Modifier.padding(start = 5.dp))
    }
}

/**
 * 把三份规则数据合成一张 byApp 表。
 *
 * 订阅的「总条数」从原始快照数（订阅停用也要算进去，不然会出现「0 组 0 条」
 * 却还能点进去的怪状）；「在跑」用 ruleGroupState 已解析好的 enable，
 * 它把订阅开关、应用排除、分类、组开关全算完了，这里不重复实现一遍策略。
 * 本地订阅（id=-2）既有一指也有手写：订阅口径里必须排除它，否则一条规则
 * 会被统计两次；一指和手写各自按组开关 + 单条 status 单独算。
 */
private fun buildAppRuleStats(
    snapshot: Loadable<SubscriptionSnapshot>,
    summary: RuleGroupSummary?,
    configIndex: RuleConfigIndex?,
): Map<String, AppRuleStat> {
    val snap = snapshot.value ?: return emptyMap()

    val subGroups = HashMap<String, Int>()
    val subRules = HashMap<String, Int>()
    val subNames = HashMap<String, MutableSet<String>>()
    snap.subscriptions.values.forEach { sub ->
        if (sub.isLocal) return@forEach
        sub.apps.forEach { app ->
            if (app.groups.isEmpty()) return@forEach
            subGroups[app.id] = (subGroups[app.id] ?: 0) + app.groups.size
            subRules[app.id] = (subRules[app.id] ?: 0) + app.groups.sumOf { it.rules.size }
            subNames.getOrPut(app.id) { linkedSetOf() }.add(sub.name)
        }
    }

    val subRunning = HashMap<String, Int>()
    summary?.appIdToAllGroups?.forEach { (appId, list) ->
        val running =
            list
                .filter { it.enable && it.subsItem.id != SubscriptionIds.LOCAL }
                .sumOf { it.group.rules.size }
        if (running > 0) subRunning[appId] = running
    }

    val fingersByApp = SjRuleStore.entriesOf(snap).groupBy { it.appId }
    val handsByApp =
        SjRuleStore.localGroupsOf(snap)
            .filter { it.appId != null }
            .groupBy { it.appId.orEmpty() }

    fun localGroupOn(appId: String, groupKey: Int): Boolean {
        val index = configIndex ?: return true
        if (index.subscriptionEnabled(SubscriptionIds.LOCAL) == false) return false
        if (index.appEnabled(SubscriptionIds.LOCAL, appId) == false) return false
        return index.setting(
            RuleSwitchTarget.AppGroup(SubscriptionIds.LOCAL, appId, groupKey),
        ) != RuleSetting.Disabled
    }

    val globalCounts = summary?.appIdToGlobalGroupCount.orEmpty()
    val ids =
        subGroups.keys +
            fingersByApp.keys +
            handsByApp.keys +
            globalCounts.filterValues { it > 0 }.keys

    return ids.associateWith { appId ->
        val fingers = fingersByApp[appId].orEmpty()
        val hands = handsByApp[appId].orEmpty()
        val names = subNames[appId]
        AppRuleStat(
            subGroups = subGroups[appId] ?: 0,
            subRules = subRules[appId] ?: 0,
            subRunning = subRunning[appId] ?: 0,
            subNames =
                names?.takeIf { it.isNotEmpty() }?.let {
                    if (it.size == 1) it.first() else "${it.first()} 等 ${it.size} 个订阅"
                },
            fingerRules = fingers.size,
            fingerRunning = fingers.count { it.spec.status && localGroupOn(appId, it.groupKey) },
            handGroups = hands.size,
            handRules = hands.sumOf { it.ruleCount },
            handRunning = hands.filter { localGroupOn(appId, it.groupKey) }.sumOf { it.ruleCount },
            globalGroups = globalCounts[appId] ?: 0,
        )
    }
}

@Composable
private fun PolicyDialog(
    title: String,
    current: AppPolicy?,
    allowReset: Boolean,
    onDismiss: () -> Unit,
    onPick: (AppPolicy) -> Unit,
    onReset: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) },
        text = {
            Column {
                AppPolicy.entries.forEach { policy ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onPick(policy) }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = policy == current,
                            onClick = { onPick(policy) },
                            colors =
                                RadioButtonDefaults.colors(
                                    selectedColor = SjColor.Green,
                                    unselectedColor = SjColor.Foot,
                                ),
                        )
                        Column(Modifier.padding(start = 6.dp)) {
                            Text(policy.label, fontSize = 15.sp, color = SjColor.TextMain)
                            Text(policy.description, fontSize = 11.sp, color = SjColor.TextSub)
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (allowReset) {
                TextButton(onClick = onReset) { Text("恢复默认") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
