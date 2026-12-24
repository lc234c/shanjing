/*
 * 闪净 —— GKD 继承功能聚合页
 *
 * 把从上游 GKD 继承来的功能集中在一处，与闪净自有的「一词 / 一指」明确分开。
 * 这里只做入口聚合，不改动 GKD 的订阅引擎、存储与规则助手实现。
 */
package li.gkd.app.ui.home

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.shanjing.ui.SjIcons
import li.gkd.app.rule.ruleGroupState
import li.gkd.app.settings.SettingsRepository
import li.gkd.app.ui.MainViewModel
import li.gkd.app.ui.navigation.GkdHandRulesRoute
import li.gkd.app.ui.navigation.SelectorToolboxRoute
import li.gkd.app.ui.navigation.SubsManageRoute
import li.gkd.db.Db
import li.gkd.db.SubscriptionIds

@Composable
fun GkdPage() {
    val mainVm = MainViewModel.requireCurrent()
    val store by SettingsRepository.settings.collectAsStateWithLifecycle()
    val rules by ruleGroupState.collectAsStateWithLifecycle()
    val subItems by Db.subsItemDao.query().collectAsStateWithLifecycle(emptyList())
    val remoteSubs = subItems.filterNot { SubscriptionIds.isLocal(it.id) }
    val enabledSubs = remoteSubs.count { it.enable }
    val ruleGroupCount =
        (rules.value?.groups?.globalGroups?.size ?: 0) +
            (rules.value?.groups?.appGroupSize ?: 0)

    SjPage(title = "GKD", onBack = mainVm.navigator::pop, subtitle = "继承自 GKD 的订阅、手写规则与规则工具") {
        // 与「闪净一词」「闪净一指」同款主开关：整行可点 + 绿色 Switch + 状态副标题
        SjGroup(null) {
            SjSwitchRow(
                title = "GKD 规则匹配",
                checked = store.enableMatch,
                icon = SjIcons.FlashOn,
                subtitle =
                    if (store.enableMatch) {
                        "规则匹配已开启 · ${enabledSubs} 个订阅 / ${ruleGroupCount} 组规则生效中"
                    } else {
                        "规则匹配已关闭 · 不会自动点任何东西"
                    },
            ) { on ->
                SettingsRepository.updateSettings { it.copy(enableMatch = on) }
            }
        }

        Spacer(Modifier.height(6.dp))
        SjGroup(null) {
            SjRow(
                title = "订阅规则",
                value =
                    when {
                        remoteSubs.isEmpty() -> "未添加"
                        enabledSubs < remoteSubs.size -> "${remoteSubs.size} 个 · 仅 $enabledSubs 启用"
                        else -> "${remoteSubs.size} 个"
                    },
                icon = SjIcons.StackedDocuments,
                accent = enabledSubs > 0,
                chevron = true,
                subtitle = "GKD 订阅 · 导入链接后自动更新",
            ) { mainVm.navigator.navigate(SubsManageRoute) }
        }

        Spacer(Modifier.height(6.dp))
        SjGroup("规则") {
            SjRow(
                title = "手写规则",
                value = "本地规则组",
                icon = SjIcons.Rule,
                chevron = true,
                subtitle = "GKD 规则组 · 编辑与匹配走 GKD",
            ) { mainVm.navigator.navigate(GkdHandRulesRoute) }
            SjDivider(startIndent = 50)
            SjRow(
                title = "规则编写助手",
                icon = SjIcons.Rule,
                chevron = true,
                subtitle = "节点树复制 · 拼装 · 试运行 · 模板",
            ) { mainVm.navigator.navigate(SelectorToolboxRoute) }
            SjDivider(startIndent = 50)
            SjNote(
                "订阅规则、手写规则、规则编写助手均来自上游 GKD，供会写规则的高级用户使用。" +
                    "闪净自有的识别方式（一词 / 一指）在首页「识别方式」里，与这里互不干扰。"
            )
        }
    }
}
