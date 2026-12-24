/*
 * 闪净 —— 自有功能「闪净一指」· 任务组编辑器
 *
 * 把一个流程拆成有序的几步，每步是一条一指规则。执行时按步骤顺序命中→点击→下一步。
 * 字段分三组：组信息 / 触发与衔接 / 步骤列表。
 * 步骤可「抓取」（复用悬浮球框选，回调回填，不落单条列表）、手动改字段、上下移、删除。
 *
 * 1.8.0d：外壳与表单统一改用 Sj 系列组件（与一词/一指页同款），
 * 目标应用从「手填包名」改为应用选择器（图标+名称+包名，弹出应用列表搜索选中）。
 * 数据模型 packageName、触发逻辑、SjMatcher 一律不动。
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.shanjing.finger.SjFingerGroup
import app.shanjing.finger.SjFingerStore
import app.shanjing.finger.SjGroupOnTimeout
import app.shanjing.finger.SjGroupTrigger
import app.shanjing.runtime.ShanjingToast
import app.shanjing.ui.SjAppIcon
import app.shanjing.ui.SjIcons
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import li.gkd.app.app.AppInfoRepository
import li.gkd.app.model.AppInfo
import li.gkd.app.sjrule.SjRuleSpec
import li.gkd.app.sjrule.SjStrength
import li.gkd.app.sjrule.startFingerRuleCapture
import li.gkd.app.subscription.SubscriptionJson
import li.gkd.app.ui.MainViewModel
import li.gkd.app.ui.navigation.SjGroupEditorRoute

private object GroupCodec {
    fun encode(group: SjFingerGroup): String =
        runCatching { SubscriptionJson.json.encodeToString(SjFingerGroup.serializer(), group) }
            .getOrDefault("")

    fun decode(text: String): SjFingerGroup? {
        if (text.isBlank()) return null
        return runCatching { SubscriptionJson.json.decodeFromString<SjFingerGroup>(text) }.getOrNull()
    }
}

@Composable
fun SjGroupEditorPage(route: SjGroupEditorRoute) {
    val mainVm = MainViewModel.requireCurrent()
    val original = remember(route) { GroupCodec.decode(route.payload) }
    var group by remember(route) {
        mutableStateOf(original ?: SjFingerGroup(id = SjFingerStore.newGroupId()))
    }
    var errors by remember { mutableStateOf<List<String>>(emptyList()) }
    var note by remember { mutableStateOf<String?>(null) }
    // 展开编辑的步骤序号；null 表示都收起
    var expanded by remember { mutableStateOf<Int?>(null) }
    // 应用选择器弹层
    var showAppPicker by remember { mutableStateOf(false) }
    val catalogState by AppInfoRepository.state.collectAsStateWithLifecycle()
    val catalog = remember(catalogState) { catalogState.snapshot?.apps.orEmpty() }
    val scope = rememberCoroutineScope()

    fun update(block: (SjFingerGroup) -> SjFingerGroup) {
        group = block(group)
    }

    SjPage(
        title = if (original == null) "新建任务组" else "编辑任务组",
        onBack = mainVm.navigator::pop,
        subtitle = "明鉴引擎 · 指法与任务组",
    ) {
        SjGroup("组信息") {
            SjFormTextField(
                label = "组名",
                value = group.name,
                placeholder = "例如：签到任务",
            ) { update { g -> g.copy(name = it) } }
            SjAppPickRow(
                packageName = group.packageName,
                catalog = catalog,
                onClick = { showAppPicker = true },
            )
            SjNote("组内每一步都会自动落在同一个应用；离开这个应用任务立即中止复位。")
        }

        Spacer(Modifier.height(10.dp))
        SjGroup("触发方式") {
            SjFormCheckRow(
                options =
                    listOf(
                        SjGroupTrigger.ON_ENTER to "进入应用自动跑",
                        SjGroupTrigger.INTERVAL to "定时跑",
                    ),
                mask = group.trigger,
            ) { flag, on ->
                update { g ->
                    val next = if (on) g.trigger or flag else g.trigger and flag.inv()
                    g.copy(trigger = next)
                }
            }
            if (group.trigger and SjGroupTrigger.INTERVAL != 0) {
                SjDivider()
                SjFormNumberField(
                    label = "每隔多少分钟跑一次",
                    value = (group.intervalMs / 60000).toInt().takeIf { it > 0 },
                    placeholder = "15",
                ) { v -> update { g -> g.copy(intervalMs = (v ?: 15).toLong() * 60000L) } }
            }
            SjNote("两种方式可同时开：进入应用跑一次，停留期间按间隔再跑。都不额外耗电，跟着无障碍事件走。")
            if (group.trigger and SjGroupTrigger.ON_ENTER != 0) {
                SjNote("「进入应用自动跑」要退出后重新进入目标应用才触发；停在应用里或停在本页不会触发。")
            }
        }

        Spacer(Modifier.height(10.dp))
        SjGroup("步骤衔接") {
            SjFormNumberField(
                label = "启动延迟（毫秒）· 进应用后先等开屏跳完",
                value = group.startDelayMs.toInt().takeIf { it > 0 },
                placeholder = "2000",
            ) { v -> update { g -> g.copy(startDelayMs = (v ?: 0).toLong()) } }
            SjNote("进入应用后先等这么久再找第 1 步，让词捕 / GKD 先把开屏广告跳完。填 0 表示不等。")
            SjDivider()
            SjFormNumberField(
                label = "步骤间隔（毫秒）",
                value = group.stepDelayMs.toInt().takeIf { it > 0 },
                placeholder = "600",
            ) { v -> update { g -> g.copy(stepDelayMs = (v ?: 600).toLong()) } }
            SjDivider()
            SjFormNumberField(
                label = "等待页面/匹配超时（毫秒）",
                value = group.pageWaitTimeoutMs.toInt().takeIf { it > 0 },
                placeholder = "10000",
            ) { v -> update { g -> g.copy(pageWaitTimeoutMs = (v ?: 10000).toLong()) } }
            SjNote("每一步先核对目标 Activity，到了那一页再用指纹找节点；等不到就按下面的失败处理。")
        }

        Spacer(Modifier.height(10.dp))
        SjGroup("失败处理") {
            SjFormChoiceRow(
                options =
                    listOf(
                        SjGroupOnTimeout.STOP to "超时停止",
                        SjGroupOnTimeout.RETRY to "重试",
                        SjGroupOnTimeout.SKIP to "跳过继续",
                    ),
                selected = group.onTimeout,
            ) { update { g -> g.copy(onTimeout = it) } }
            if (group.onTimeout == SjGroupOnTimeout.RETRY) {
                SjFormNumberField(
                    label = "重试次数",
                    value = group.retryCount.takeIf { it > 0 },
                    placeholder = "1",
                ) { v -> update { g -> g.copy(retryCount = v ?: 1) } }
            }
        }

        Spacer(Modifier.height(10.dp))
        SjGroup("执行步骤 · ${group.steps.size}") {
            if (group.steps.isEmpty()) {
                SjNote("还没有步骤。点下面「＋ 添加步骤」抓取或手填第一个按钮。")
            } else {
                group.steps.forEachIndexed { index, step ->
                    StepBlock(
                        index = index,
                        total = group.steps.size,
                        step = step,
                        expanded = expanded == index,
                        onExpand = { expanded = if (expanded == index) null else index },
                        onChange = { s ->
                            update { g ->
                                g.copy(steps = g.steps.toMutableList().also { it[index] = s })
                            }
                        },
                        onMoveUp = {
                            if (index > 0) update { g -> g.copy(steps = swap(g.steps, index, index - 1)) }
                        },
                        onMoveDown = {
                            if (index < group.steps.lastIndex) update { g -> g.copy(steps = swap(g.steps, index, index + 1)) }
                        },
                        onRemove = {
                            update { g ->
                                g.copy(steps = g.steps.filterIndexed { i, _ -> i != index })
                            }
                        },
                        defaultPackage = group.packageName,
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(SjColor.IconBg)
                    .clickable {
                        val add = { s: SjRuleSpec ->
                            update { g -> g.copy(steps = g.steps + s) }
                            note = "已回填步骤${gStepCount(group)}：可展开微调"
                        }
                        val reason = startFingerRuleCapture(add)
                        if (reason != null) ShanjingToast.show(reason)
                    }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("⊕  抓取一个步骤", fontSize = 13.sp, color = SjColor.Green, fontWeight = FontWeight.Medium)
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 4.dp)
                    .clickable {
                        val blank =
                            SjRuleSpec(
                                packageName = group.packageName,
                                activityName = null,
                                text = "按钮文字",
                            )
                        update { g -> g.copy(steps = g.steps + blank) }
                        expanded = group.steps.size
                    }
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("＋  手动添加一个空步骤", fontSize = 12.5.sp, color = SjColor.TextSub)
            }
        }

        if (errors.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            SjGroup(null) {
                Column(Modifier.padding(16.dp)) {
                    errors.forEach { Text("· $it", fontSize = 12.sp, color = SjColor.Warn) }
                }
            }
        }
        note?.let {
            Spacer(Modifier.height(10.dp))
            SjNote(it)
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
                        val result = SjFingerStore.upsertGroup(group)
                        if (result.isEmpty()) mainVm.navigator.pop()
                        else errors = result
                    }
                }
                .padding(vertical = 14.dp),
            horizontalArrangement = Arrangement.Center,
        ) {
            Text("保存任务组", fontSize = 15.sp, color = androidx.compose.ui.graphics.Color.White, fontWeight = FontWeight.Medium)
        }
        Spacer(Modifier.height(10.dp))
    }

    if (showAppPicker) {
        SjAppPickerDialog(
            catalog = catalog,
            current = group.packageName,
            onPick = { id -> update { g -> g.copy(packageName = id) } },
            onDismiss = { showAppPicker = false },
        )
    }
}

/** 抓取回调里拿不到最新的 group，这里仅用于提示文案（当前步数+1）。 */
private fun gStepCount(group: SjFingerGroup): Int = group.steps.size + 1

private fun swap(list: List<SjRuleSpec>, a: Int, b: Int): List<SjRuleSpec> =
    list.toMutableList().also {
        val tmp = it[a]
        it[a] = it[b]
        it[b] = tmp
    }

@Composable
private fun StepBlock(
    index: Int,
    total: Int,
    step: SjRuleSpec,
    expanded: Boolean,
    defaultPackage: String,
    onExpand: () -> Unit,
    onChange: (SjRuleSpec) -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onRemove: () -> Unit,
) {
    val title = step.remark?.takeIf { it.isNotBlank() } ?: step.summary()
    val strengthHint =
        when (step.fingerprintStrength) {
            SjStrength.WEAK -> "弱指纹 · 建议补 id 或精确文字"
            SjStrength.NONE -> "仅坐标"
            else -> null
        }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 5.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(SjColor.Card)
            .clickable { onExpand() }
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "${index + 1}",
                fontSize = 12.sp,
                color = androidx.compose.ui.graphics.Color.White,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .clip(RoundedCornerShape(9.dp))
                    .background(SjColor.Green)
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                if (title.isBlank()) "未设置（点开填写）" else title,
                fontSize = 13.sp,
                color = SjColor.TextMain,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (strengthHint != null) {
                Spacer(Modifier.width(6.dp))
                Text(strengthHint, fontSize = 10.sp, color = SjColor.Warn, maxLines = 1)
            }
            Spacer(Modifier.width(6.dp))
            Text(if (expanded) "收起" else "展开", fontSize = 11.sp, color = SjColor.Foot)
        }
        if (expanded) {
            Spacer(Modifier.height(8.dp))
            SjFormTextField(
                label = "步骤名 / 备注",
                value = step.remark.orEmpty(),
                placeholder = "例如：点签到入口",
            ) { onChange(step.copy(remark = it.ifBlank { null })) }
            SjFormTextField(
                label = "Activity（可空；填了就限定这一页才匹配）",
                value = step.activityName.orEmpty(),
                placeholder = "com.example.app.MainActivity",
            ) { onChange(step.copy(activityName = it.trim().ifBlank { null })) }
            SjFormTextField(
                label = "文字 text",
                value = step.text.orEmpty(),
                placeholder = "签到",
            ) { onChange(step.copy(text = it.ifBlank { null })) }
            if (index > 0) {
                SjNote("可填 {prevText} / {prevDesc} 引用上一步命中的文字/描述（如先点标题再点同名按钮）。")
            }
            SjFormTextField(
                label = "资源 id",
                value = step.resId.orEmpty(),
                placeholder = "com.example.app:id/sign",
            ) { onChange(step.copy(resId = it.trim().ifBlank { null })) }
            SjFormTextField(
                label = "内容描述",
                value = step.contentDescription.orEmpty(),
                placeholder = "签到",
            ) { onChange(step.copy(contentDescription = it.trim().ifBlank { null })) }
            SjFormTextField(
                label = "类名 className",
                value = step.className.orEmpty(),
                placeholder = "android.widget.Button",
            ) { onChange(step.copy(className = it.trim().ifBlank { null })) }
            SjFormChoiceRow(
                options =
                    listOf(
                        SjRuleSpec.DO_CLICK to "点击",
                        SjRuleSpec.DO_BACK to "返回键",
                        SjRuleSpec.DO_LONG_CLICK to "长按",
                        SjRuleSpec.DO_CLICK_POSITION to "坐标点击",
                    ),
                selected = step.doType,
            ) { onChange(step.copy(doType = it)) }
            Row(
                Modifier.fillMaxWidth().padding(top = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                Text("↑ 上移", fontSize = 11.5.sp, color = if (index > 0) SjColor.Green else SjColor.Foot,
                    modifier = Modifier.clickable { onMoveUp() })
                Text("↓ 下移", fontSize = 11.5.sp, color = if (index < total - 1) SjColor.Green else SjColor.Foot,
                    modifier = Modifier.clickable { onMoveDown() })
                Text("✕ 删除", fontSize = 11.5.sp, color = SjColor.Warn,
                    modifier = Modifier.clickable { onRemove() })
            }
            SjNote(
                "包名默认同组（$defaultPackage）；几何字段由抓取自动带入，手填步骤可不填几何。" +
                    (strengthHint?.let { "\n$it：应用发版后容易误匹配或找不到按钮，建议重抓时补 id 或精确文字。" }
                        ?: ""),
            )
        }
    }
}

/** 目标应用行：图标 + 应用名/包名，点击弹出选择器；未选时给占位提示。 */
@Composable
private fun SjAppPickRow(
    packageName: String,
    catalog: Map<String, AppInfo>,
    onClick: () -> Unit,
) {
    val name =
        packageName
            .takeIf { it.isNotBlank() }
            ?.let { catalog[it]?.name?.takeIf { n -> n.isNotBlank() } ?: it }
    Column(Modifier.padding(horizontal = 12.dp, vertical = 5.dp)) {
        Text("目标应用（组内所有步骤都在这个应用内）", fontSize = 11.sp, color = SjColor.TextSub)
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(SjColor.IconBg)
                .clickable { onClick() }
                .padding(horizontal = 10.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (packageName.isNotBlank()) {
                SjAppIcon(appId = packageName, size = 30.dp, catalog = catalog)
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
                    name ?: "点此选择应用",
                    fontSize = 14.sp,
                    color = if (name == null) SjColor.Foot else SjColor.TextMain,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (packageName.isNotBlank()) {
                    Text(packageName, fontSize = 10.5.sp, color = SjColor.Foot, maxLines = 1)
                }
            }
            Text("更换 ▾", fontSize = 12.sp, color = SjColor.Green, fontWeight = FontWeight.Medium)
        }
    }
}

/** 应用选择器：搜索 + 应用列表（图标+名称+包名），选中写回包名。 */
@Composable
private fun SjAppPickerDialog(
    catalog: Map<String, AppInfo>,
    current: String,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val q = query.trim()
    val apps =
        remember(catalog, q) {
            catalog.values
                .filter { it.name.isNotBlank() }
                .filter { q.isEmpty() || it.name.contains(q, true) || it.id.contains(q, true) }
                .sortedWith(compareBy<AppInfo> { it.id != current }.thenBy { it.name })
        }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("选择应用", fontSize = 16.sp) },
        text = {
            Column {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("搜索应用名或包名", fontSize = 13.sp, color = SjColor.Foot) },
                )
                Spacer(Modifier.height(8.dp))
                LazyColumn(Modifier.height(320.dp)) {
                    items(
                        count = apps.size,
                        key = { apps[it].id },
                    ) { index ->
                        val app = apps[index]
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onPick(app.id)
                                    onDismiss()
                                }
                                .padding(horizontal = 4.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            SjAppIcon(appId = app.id, size = 30.dp, catalog = catalog)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    app.name,
                                    fontSize = 14.sp,
                                    color = SjColor.TextMain,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(app.id, fontSize = 10.5.sp, color = SjColor.Foot, maxLines = 1)
                            }
                            if (app.id == current) {
                                Text("✓", fontSize = 15.sp, color = SjColor.Green)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}
