package li.gkd.app.ui.settings

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.map
import li.gkd.app.app.AppInfoRepository
import li.gkd.app.settings.AppPolicy
import li.gkd.app.settings.SettingsAppIds
import li.gkd.app.settings.SettingsRepository
import li.gkd.app.ui.page.EditorActionsState
import li.gkd.app.ui.state.BaseViewModel

class AppWhitelistViewModel : BaseViewModel() {
    val editorActions = EditorActionsState(scope)

    val initialIds = SettingsRepository.blockMatchAppList.value
    private val editor =
        AppIdListEditor(
            currentIds = { SettingsRepository.blockMatchAppList.value },
            persist = ::persist,
        )
    val text: StateFlow<String>
        field =
            MutableStateFlow(
                SettingsAppIds.format(initialIds, AppInfoRepository.snapshot?.apps.orEmpty()),
            )

    val indicatorSize =
        text
            .debounce(500)
            .map { SettingsAppIds.decode(it).size }
            .stateInit(SettingsAppIds.decode(text.value).size)

    fun setText(value: String) {
        text.value = value
    }

    fun hasChanges(text: String) = editor.hasChanges(text)

    suspend fun saveChanges(text: String): Boolean = editor.save(text)

    /**
     * 写屏蔽名单时同步 [AppPolicy]。
     *
     * 这个页面还能从应用列表页的编辑模式进来。只写 blockMatchAppList 会让两份数据脱钩：
     * 策略页读 appPolicy 显示「禁用」，引擎却按 blocked 决定跑不跑规则，界面和实际对不上。
     *
     * 进名单 = 只有规则被跳过 → 仅认词；出名单 = 撤掉显式记录，回到全局默认。
     */
    private suspend fun persist(ids: Set<String>) {
        val before = SettingsRepository.blockMatchAppList.value
        val added = ids - before
        val removed = before - ids
        if (added.isNotEmpty() || removed.isNotEmpty()) {
            val policy = SettingsRepository.settings.value.appPolicy.toMutableMap()
            added.forEach { policy[it] = AppPolicy.KEYWORD.value }
            removed.forEach { id ->
                // 只撤「仅认词」和「禁用」两种：它们必然经由名单表达，移出名单就该复位。
                // 「仅规则」不碰 —— 它本来不该出现在名单里，真出现了按默认推导即可，别丢用户的选择。
                if (AppPolicy.of(policy[id]) == AppPolicy.KEYWORD || AppPolicy.of(policy[id]) == AppPolicy.OFF) {
                    policy.remove(id)
                }
            }
            val mode = SettingsRepository.settings.value.keywordAppMode.toMutableMap()
            removed.forEach { if (mode[it] == "off") mode.remove(it) }
            SettingsRepository.updateSettings { it.copy(appPolicy = policy, keywordAppMode = mode) }
        }
        SettingsRepository.saveBlockMatchAppList(ids)
    }
}
