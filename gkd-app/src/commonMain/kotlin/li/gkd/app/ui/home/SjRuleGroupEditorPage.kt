/*
 * 闪净 —— 自有功能「闪净一指」· 应用内指法分组编辑器
 *
 * 1.8.0j 新增：把单条指法按应用内分组管理，对齐 GKD「应用 → 规则组 ⊃ 规则」的层级。
 * 分组只做「归类 + 批量开关」：组名 + 归属应用，不碰指法本身、不碰引擎。
 *
 * 归属应用从路由 [SjRuleGroupEditorRoute.appId] 带入（从某应用详情页进入），
 * 编辑已有分组时以分组自身的 packageName 为准，均只读展示，避免把组搬到别的应用下
 * 造成指法归属错乱。要改归属应用就删组重建。
 *
 * 全部用 Sj 系列组件，副标题统一「明鉴引擎 · 指法与任务组」。
 */
package li.gkd.app.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.shanjing.finger.SjFingerRuleGroup
import app.shanjing.finger.SjFingerStore
import app.shanjing.ui.SjAppIcon
import kotlinx.coroutines.launch
import li.gkd.app.app.AppInfoRepository
import li.gkd.app.subscription.SubscriptionJson
import li.gkd.app.ui.MainViewModel
import li.gkd.app.ui.navigation.SjRuleGroupEditorRoute

private object RuleGroupCodec {
    fun encode(group: SjFingerRuleGroup): String =
        runCatching { SubscriptionJson.json.encodeToString(SjFingerRuleGroup.serializer(), group) }
            .getOrDefault("")

    fun decode(text: String): SjFingerRuleGroup? {
        if (text.isBlank()) return null
        return runCatching { SubscriptionJson.json.decodeFromString<SjFingerRuleGroup>(text) }.getOrNull()
    }
}

@Composable
fun SjRuleGroupEditorPage(route: SjRuleGroupEditorRoute) {
    val mainVm = MainViewModel.requireCurrent()
    val scope = rememberCoroutineScope()
    val original = remember(route) { RuleGroupCodec.decode(route.payload) }
    var group by remember(route) {
        mutableStateOf(
            original ?: SjFingerRuleGroup(
                id = SjFingerStore.newRuleGroupId(),
                packageName = route.appId,
            )
        )
    }
    var errors by remember { mutableStateOf<List<String>>(emptyList()) }

    val catalogState by AppInfoRepository.state.collectAsStateWithLifecycle()
    val catalog = remember(catalogState) { catalogState.snapshot?.apps.orEmpty() }
    val appName =
        group.packageName
            .takeIf { it.isNotBlank() }
            ?.let { catalog[it]?.name?.takeIf { n -> n.isNotBlank() } ?: it }
            ?: "未指定应用"

    fun update(block: (SjFingerRuleGroup) -> SjFingerRuleGroup) {
        group = block(group)
    }

    SjPage(
        title = if (original == null) "新建指法分组" else "编辑指法分组",
        onBack = mainVm.navigator::pop,
        subtitle = "明鉴引擎 · 指法与任务组",
    ) {
        SjGroup("分组信息") {
            SjFormTextField(
                label = "分组名",
                value = group.name,
                placeholder = "例如：开屏与广告",
            ) { update { g -> g.copy(name = it) } }
            // 归属应用只读展示：从应用详情页进入时已定，编辑时不允许搬到别的应用
            Column(Modifier.padding(horizontal = 12.dp, vertical = 5.dp)) {
                Text("归属应用", fontSize = 11.sp, color = SjColor.TextSub)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(SjColor.IconBg)
                        .padding(horizontal = 10.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (group.packageName.isNotBlank()) {
                        SjAppIcon(appId = group.packageName, size = 30.dp, catalog = catalog)
                    } else {
                        Box(
                            Modifier
                                .size(30.dp)
                                .clip(RoundedCornerShape(9.dp))
                                .background(SjColor.Line),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("⊕", fontSize = 15.sp, color = SjColor.Foot)
                        }
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            appName,
                            fontSize = 14.sp,
                            color = SjColor.TextMain,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (group.packageName.isNotBlank()) {
                            Text(group.packageName, fontSize = 10.5.sp, color = SjColor.Foot, maxLines = 1)
                        }
                    }
                }
            }
            SjNote("分组只归类这个应用下的指法；关闭分组会让组内指法暂时不参与匹配，指法本身不会删除。")
        }

        if (errors.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            SjGroup(null) {
                Column(Modifier.padding(16.dp)) {
                    errors.forEach { error ->
                        Text("· $error", fontSize = 12.sp, color = SjColor.Warn)
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(SjColor.Green)
                .clickable {
                    val localErrors = group.validate()
                    if (localErrors.isNotEmpty()) {
                        errors = localErrors
                        return@clickable
                    }
                    scope.launch {
                        val result = SjFingerStore.upsertRuleGroup(group)
                        if (result.isEmpty()) {
                            mainVm.navigator.pop()
                        } else {
                            errors = result
                        }
                    }
                }
                .padding(vertical = 14.dp),
            horizontalArrangement = Arrangement.Center,
        ) {
            Text("保存", fontSize = 15.sp, color = Color.White, fontWeight = FontWeight.Medium)
        }
        Spacer(Modifier.height(10.dp))
    }
}
