/*
 * 闪净 —— 基于 gkd-kit/gkd 修改 (GPL-3.0-only)
 *
 * 应用详情页里的「认词」开关。
 *
 * 开关语义只有一件事：这个应用的认词通道开不开。
 * 真正的三路引擎开关（词捕 / 明鉴 / GKD，底层兼容四态）在「应用策略」页里选，
 * 这里只是它的一个快捷入口，写入走 AppPolicies，和策略页保持一致。
 */
package li.gkd.app.ui.subscription

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import li.gkd.app.settings.AppPolicies
import li.gkd.app.settings.AppPolicy
import li.gkd.app.settings.SettingsRepository
import app.shanjing.keyword.SjKeywordStore

@Composable
fun AppChannelCard(appId: String) {
    val store by SettingsRepository.settings.collectAsStateWithLifecycle()
    val blocked by SettingsRepository.blockMatchAppList.collectAsStateWithLifecycle()
    val kwEnabled by SjKeywordStore.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    if (!kwEnabled.keywordEnabled) return

    val policy = AppPolicies.of(store, blocked, appId)
    val enabled = policy.keywordOn

    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xFFEFF6F1))
                .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                "闪净一词",
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = Color(0xFF14241B),
            )
            Text(
                if (enabled) "参与 · ${policy.label}" else "不参与 · ${policy.label}",
                fontSize = 12.sp,
                color = Color(0xFF6B7C72),
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        Switch(
            checked = enabled,
            onCheckedChange = { on ->
                val (next, nextBlocked) =
                    AppPolicies.withPolicy(
                        SettingsRepository.settings.value,
                        SettingsRepository.blockMatchAppList.value,
                        appId,
                        if (on) AppPolicy.BOTH else AppPolicy.RULE,
                    )
                SettingsRepository.updateSettings { next }
                scope.launch { SettingsRepository.saveBlockMatchAppList(nextBlocked) }
            },
            colors =
                SwitchDefaults.colors(
                    checkedTrackColor = Color(0xFF1B713D),
                ),
        )
    }
}
