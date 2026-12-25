/*
 * 闪净 —— 基于 gkd-kit/gkd 修改 (GPL-3.0-only)
 *
 * 规则编写助手：给手写 GKD 规则减负的四件工具。
 *   ① 节点树   抓当前界面层级，点节点复制它的选择器
 *   ② 拼装     属性 + 关系 + 值点着填，实时拼出选择器并校验
 *   ③ 试运行   把选择器在真机当前界面跑一次，看命中了谁
 *   ④ 模板     选场景填空，直接生成一串选择器
 *
 * 全部离线、不截图、不 OCR。产物都是选择器文本，可复制到手写规则组里粘贴。
 */
package li.gkd.app.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import li.gkd.app.sjrule.BuilderClause
import li.gkd.app.sjrule.PickedNode
import li.gkd.app.sjrule.SelectorCheck
import li.gkd.app.sjrule.SelectorTestResult
import li.gkd.app.sjrule.buildSelector
import li.gkd.app.sjrule.buildTemplateText
import li.gkd.app.sjrule.ToolBubbleAction
import li.gkd.app.sjrule.checkSelector
import li.gkd.app.sjrule.selectorForNode
import li.gkd.app.sjrule.SelectorToolBridge
import li.gkd.app.sjrule.startSelectorToolBubble
import li.gkd.app.sjrule.selectorTemplates
import li.gkd.app.settings.SettingsRepository
import li.gkd.app.ui.MainViewModel
import li.gkd.app.util.ToastUtils

private enum class ToolTab(val label: String) {
    TREE("节点树"),
    BUILD("拼装"),
    TEST("试运行"),
    TEMPLATE("模板"),
}

@Composable
fun SelectorToolboxPage() {
    val mainVm = MainViewModel.requireCurrent()
    val store by SettingsRepository.settings.collectAsStateWithLifecycle()
    var tab by remember(store.selectorToolTab) {
        mutableStateOf(
            runCatching { ToolTab.valueOf(store.selectorToolTab) }.getOrDefault(ToolTab.TREE)
        )
    }

    fun persistTab(next: ToolTab) {
        tab = next
        SettingsRepository.updateSettings { s -> s.copy(selectorToolTab = next.name) }
    }

    // 悬浮球在目标界面抓完/试运行后，把结果对应的 Tab 自动切到前台，
    // 用户一切回闪净就能看到结果，不必自己找在哪个 Tab。
    val toolResult by SelectorToolBridge.result.collectAsState()
    var uiSeenSeq by remember { mutableStateOf(SelectorToolBridge.currentSeq) }
    LaunchedEffect(toolResult) {
        val r = toolResult ?: return@LaunchedEffect
        if (r.seq == uiSeenSeq) return@LaunchedEffect
        uiSeenSeq = r.seq
        persistTab(
            when (r.action) {
                ToolBubbleAction.CAPTURE_TREE -> ToolTab.TREE
                ToolBubbleAction.TEST_SELECTOR -> ToolTab.TEST
            }
        )
    }

    SjPage(
        title = "规则编写助手",
        onBack = mainVm.navigator::pop,
        subtitle = "不用背语法 · 产物可复制到自定义规则",
        scrollable = false,
    ) {
        Column(Modifier.fillMaxSize()) {
            // 顶部四个工具切换
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFFE7EEE5))
                    .padding(3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ToolTab.entries.forEach { item ->
                    val selected = item == tab
                    Box(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(9.dp))
                            .background(if (selected) SjColor.Card else Color.Transparent)
                            .clickable { persistTab(item) }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            item.label,
                            fontSize = 12.5.sp,
                            color = if (selected) SjColor.Green else SjColor.TextSub,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            when (tab) {
                ToolTab.TREE -> NodeTreeTab()
                ToolTab.BUILD -> BuilderTab()
                ToolTab.TEST -> TestTab()
                ToolTab.TEMPLATE -> TemplateTab()
            }
        }
    }
}

/** 通用：深色代码展示条 + 复制按钮 */
@Composable
private fun CodeBlock(
    text: String,
    modifier: Modifier = Modifier,
    onCopy: () -> Unit,
) {
    Column(modifier.fillMaxWidth()) {
        Box(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(SjColor.Deep)
                .padding(12.dp),
        ) {
            Text(
                text.ifEmpty { "（还没有内容）" },
                color = Color(0xFFD9FB92),
                fontFamily = FontFamily.Monospace,
                fontSize = 11.5.sp,
                lineHeight = 17.sp,
            )
        }
        Spacer(Modifier.height(8.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(SjColor.Green)
                .clickable(onClick = onCopy)
                .padding(vertical = 11.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text("复制选择器", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

/** 校验结果小条 */
@Composable
private fun CheckBadge(check: SelectorCheck) {
    when (check) {
        is SelectorCheck.Ok -> {
            val label = if (check.warning == null) "✓ 语法正确，可以用" else "⚠ ${check.warning}"
            Text(
                label,
                fontSize = 11.5.sp,
                color = if (check.warning == null) SjColor.Green else SjColor.Amber,
                modifier = Modifier.padding(horizontal = 2.dp, vertical = 4.dp),
            )
        }
        is SelectorCheck.Error ->
            Text(
                "✗ ${check.message}",
                fontSize = 11.5.sp,
                color = SjColor.Warn,
                modifier = Modifier.padding(horizontal = 2.dp, vertical = 4.dp),
            )
    }
}

// —————————————————— ① 节点树 ——————————————————

/** 节点的通俗类型，用于树/卡片上的小色块，避免满屏 FrameLayout 看不懂。 */
private enum class PickKind(val badge: String, val color: Color) {
    BUTTON("钮", Color(0xFF2E9E5B)),
    IMAGE("图", Color(0xFF5B8DB8)),
    TEXT("文", Color(0xFF8A76B5)),
    BOX("框", Color(0xFF9AA9A0)),
}

private fun kindOf(node: PickedNode): PickKind =
    when {
        node.clickable -> PickKind.BUTTON
        node.className?.contains("Image", ignoreCase = true) == true -> PickKind.IMAGE
        node.className?.contains("Text", ignoreCase = true) == true -> PickKind.TEXT
        else -> PickKind.BOX
    }

/** 递归扁平化：抓出所有可点节点，供「只看可点」列表用。 */
private fun clickableNodes(nodes: List<PickedNode>): List<PickedNode> =
    buildList {
        fun walk(list: List<PickedNode>) {
            list.forEach {
                if (it.clickable) add(it)
                walk(it.children)
            }
        }
        walk(nodes)
    }

/** 递归计数：完整树的节点总数。 */
private fun countNodes(nodes: List<PickedNode>): Int =
    nodes.sumOf { 1 + countNodes(it.children) }

/** 小色块：类型徽标（钮/图/文/框）。 */
@Composable
private fun KindBadge(kind: PickKind) {
    Box(
        Modifier
            .size(16.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(kind.color),
        contentAlignment = Alignment.Center,
    ) {
        Text(kind.badge, color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun NodeTreeTab() {
    val clipboard = LocalClipboardManager.current
    var tree by remember { mutableStateOf<List<PickedNode>>(emptyList()) }
    var selected by remember { mutableStateOf<PickedNode?>(null) }
    var onlyClickable by remember { mutableStateOf(true) }
    var hint by remember { mutableStateOf("点下面按钮放置小圆钮，切到目标应用后点它抓取界面") }
    val bubbleResult by SelectorToolBridge.result.collectAsState()
    var seenSeq by remember { mutableStateOf(SelectorToolBridge.currentSeq) }

    // 悬浮球在目标界面抓完树后回填。只处理新 seq，避免重组时重复消费。
    LaunchedEffect(bubbleResult) {
        val r = bubbleResult ?: return@LaunchedEffect
        if (r.seq == seenSeq || r.action != ToolBubbleAction.CAPTURE_TREE) return@LaunchedEffect
        seenSeq = r.seq
        tree = r.tree.orEmpty()
        selected = null
        onlyClickable = true
        hint =
            if (tree.isEmpty()) "没读到节点，请确认无障碍已开启、点球时停在目标应用界面"
            else "抓取成功，默认只看能点的目标；想查层级切「全部」"
    }

    val clickables = remember(tree) { clickableNodes(tree) }
    val total = remember(tree) { countNodes(tree) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        SjGroup {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable {
                        val reason = startSelectorToolBubble(
                            "已放好小圆钮：切到目标应用、停在广告页，点它抓取；不想要了长按圆钮关闭",
                            ToolBubbleAction.CAPTURE_TREE,
                        )
                        hint = reason ?: "小圆钮已就绪：切到目标应用点它抓控件，抓完球不消失、可继续点抓下一页；长按圆钮关闭"
                    }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("◎ 贴到目标界面抓取", fontSize = 14.sp, color = SjColor.Green, fontWeight = FontWeight.Medium)
                Spacer(Modifier.weight(1f))
                Text("放小圆钮", fontSize = 11.sp, color = SjColor.Foot)
            }
            SjDivider()
            Text(hint, fontSize = 11.5.sp, color = SjColor.TextSub, lineHeight = 16.sp, modifier = Modifier.padding(14.dp))
        }

        if (tree.isNotEmpty()) {
            // 乙方案：默认「只看可点」，可切「全部」看完整层级。
            Row(Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 4.dp)) {
                TreeFilterChip("只看可点 (${clickables.size})", onlyClickable) { onlyClickable = true }
                Spacer(Modifier.width(7.dp))
                TreeFilterChip("全部 ($total)", !onlyClickable) { onlyClickable = false }
            }
            SjGroup(if (onlyClickable) "能点的目标" else "界面层级") {
                Column(Modifier.padding(horizontal = 11.dp, vertical = 6.dp)) {
                    if (onlyClickable) {
                        if (clickables.isEmpty()) {
                            Text(
                                "这一屏没读到可点的控件。切「全部」看层级，或到目标应用重抓一次。",
                                fontSize = 11.5.sp, color = SjColor.TextSub, lineHeight = 16.sp, modifier = Modifier.padding(8.dp),
                            )
                        } else {
                            clickables.forEach { node ->
                                ClickableNodeCard(node, node === selected) { selected = it }
                            }
                        }
                    } else {
                        tree.forEach { node -> TreeNodeView(node, selected) { selected = it } }
                    }
                }
            }
        }

        selected?.let { node ->
            val selector = remember(node) { selectorForNode(node) }
            SjGroup("选中节点") {
                Column(Modifier.padding(12.dp)) {
                    Text("${node.label}  ·  ${node.geometryLabel}", fontSize = 12.5.sp, color = SjColor.TextMain, fontWeight = FontWeight.Medium)
                    val bits = mutableListOf<String>()
                    node.resId?.let { bits += "id: $it" }
                    node.text?.let { bits += "text: $it" }
                    node.desc?.let { bits += "desc: $it" }
                    node.className?.let { bits += "name: ${it.substringAfterLast('.')}" }
                    if (bits.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        Text(bits.joinToString("\n"), fontSize = 11.sp, color = SjColor.TextSub, lineHeight = 16.sp)
                    }
                }
            }
            SjGroup("生成的选择器") {
                Column(Modifier.padding(12.dp)) {
                    CodeBlock(selector) {
                        clipboard.setText(AnnotatedString(selector))
                        ToastUtils.show("已复制选择器")
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun TreeFilterChip(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (active) SjColor.Green else SjColor.IconBg)
            .border(1.dp, if (active) SjColor.Green else SjColor.Line, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
    ) {
        Text(
            label,
            fontSize = 11.sp,
            color = if (active) Color.White else SjColor.TextSub,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}

/** 「只看可点」里的节点卡片：类型徽标 + 名称 + 位置尺寸 + 选择器预览。 */
@Composable
private fun ClickableNodeCard(
    node: PickedNode,
    isSelected: Boolean,
    onPick: (PickedNode) -> Unit,
) {
    val selector = remember(node) { selectorForNode(node) }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (isSelected) Color(0xFFE4F3D3) else SjColor.IconBg)
            .border(1.dp, if (isSelected) SjColor.LimeInk else SjColor.Line, RoundedCornerShape(10.dp))
            .clickable { onPick(node) }
            .padding(horizontal = 10.dp, vertical = 9.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            KindBadge(kindOf(node))
            Spacer(Modifier.width(7.dp))
            Text(
                node.label,
                fontSize = 12.5.sp,
                color = if (isSelected) SjColor.Green else SjColor.TextMain,
                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
            Text("L${node.depth}", fontSize = 9.sp, color = SjColor.Foot, fontFamily = FontFamily.Monospace)
        }
        Spacer(Modifier.height(5.dp))
        Text(node.geometryLabel, fontSize = 10.sp, color = SjColor.TextSub)
        Spacer(Modifier.height(5.dp))
        Text(selector, fontSize = 10.5.sp, color = SjColor.LimeInk, fontFamily = FontFamily.Monospace)
    }
}

/** 「全部」里的树节点：缩进 + 连接线感 + 类型徽标 + 层级号（甲方案叠加）。 */
@Composable
private fun TreeNodeView(
    node: PickedNode,
    selected: PickedNode?,
    onPick: (PickedNode) -> Unit,
) {
    val isSelected = node === selected
    val lead =
        if (node.depth == 0) "" else buildString {
            repeat(node.depth - 1) { append("│ ") }
            append("├ ")
        }
    Row(
        Modifier
            .fillMaxWidth()
            .background(if (isSelected) Color(0xFFE4F3D3) else Color.Transparent)
            .clickable { onPick(node) }
            .padding(vertical = 5.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(lead, fontSize = 10.sp, color = SjColor.Foot, fontFamily = FontFamily.Monospace)
        KindBadge(kindOf(node))
        Spacer(Modifier.width(6.dp))
        Text(
            node.label,
            fontSize = 12.sp,
            color = if (isSelected) SjColor.Green else SjColor.TextMain,
            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            modifier = Modifier.weight(1f),
        )
        Text("L${node.depth}", fontSize = 9.sp, color = SjColor.Foot, fontFamily = FontFamily.Monospace)
        if (node.clickable) {
            Spacer(Modifier.width(5.dp))
            Text("可点", fontSize = 9.sp, color = SjColor.LimeInk)
        }
    }
    node.children.forEach { child -> TreeNodeView(child, selected, onPick) }
}

// —————————————————— ② 拼装器 ——————————————————

private val propOptions =
    listOf("text" to "文字", "id" to "ID", "desc" to "描述", "name" to "类名", "clickable" to "可点击", "childCount" to "子节点数", "index" to "序号")
private val opOptions =
    listOf("=" to "等于", "^=" to "开头是", "*=" to "包含", "$=" to "结尾是", "!=" to "不等于")

@Composable
private fun BuilderTab() {
    val clipboard = LocalClipboardManager.current
    var clauses by remember {
        mutableStateOf(listOf(BuilderClause(property = "text", operator = "^=", value = "跳过")))
    }
    val selector = buildSelector(clauses)
    val check = remember(selector) { checkSelector(selector) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        SjGroup("匹配条件", subtitle = "一条一行，同一节点同时满足") {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                clauses.forEachIndexed { index, clause ->
                    ClauseRow(
                        clause = clause,
                        onEdit = { updated -> clauses = clauses.toMutableList().also { it[index] = updated } },
                        onRemove = { if (clauses.size > 1) clauses = clauses.filterIndexed { i, _ -> i != index } },
                    )
                    if (index < clauses.size - 1) {
                        Text("并且 AND", fontSize = 10.sp, color = SjColor.Foot, modifier = Modifier.padding(vertical = 4.dp))
                    }
                }
                Spacer(Modifier.height(4.dp))
                Box(
                    Modifier
                        .clip(RoundedCornerShape(9.dp))
                        .background(Color(0xFFF2F6F1))
                        .border(1.dp, Color(0xFFDDE6D9), RoundedCornerShape(9.dp))
                        .clickable { clauses = clauses + BuilderClause() }
                        .padding(vertical = 9.dp)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("+ 添加一条条件", fontSize = 12.sp, color = SjColor.Green)
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        SjGroup("生成的选择器") {
            Column(Modifier.padding(12.dp)) {
                CodeBlock(selector) {
                    clipboard.setText(AnnotatedString(selector))
                    ToastUtils.show("已复制选择器")
                }
                Spacer(Modifier.height(6.dp))
                CheckBadge(check)
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun ClauseRow(
    clause: BuilderClause,
    onEdit: (BuilderClause) -> Unit,
    onRemove: () -> Unit,
) {
    val isBool = clause.property in setOf("clickable", "longClickable", "focusable", "checkable", "checked", "editable", "visibleToUser")
    val isInt = clause.property in setOf("childCount", "index", "depth", "width", "height", "left", "top", "right", "bottom")
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFFF8FAF7))
            .border(1.dp, Color(0xFFE2E9E1), RoundedCornerShape(10.dp))
            .padding(9.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            DropdownField(
                label = propOptions.firstOrNull { it.first == clause.property }?.second ?: clause.property,
                options = propOptions,
                modifier = Modifier.weight(1f),
            ) { onEdit(clause.copy(property = it)) }
            Spacer(Modifier.width(6.dp))
            if (!isBool && !isInt) {
                DropdownField(
                    label = opOptions.firstOrNull { it.first == clause.operator }?.second ?: clause.operator,
                    options = opOptions,
                    modifier = Modifier.width(88.dp),
                ) { onEdit(clause.copy(operator = it)) }
            } else {
                Text("=", fontSize = 12.sp, color = SjColor.Foot, modifier = Modifier.width(88.dp).padding(start = 8.dp))
            }
            Spacer(Modifier.width(6.dp))
            Text("✕", fontSize = 14.sp, color = SjColor.Foot, modifier = Modifier.clickable(onClick = onRemove).padding(4.dp))
        }
        Spacer(Modifier.height(7.dp))
        if (isBool) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                listOf("true" to "是", "false" to "否").forEach { (v, label) ->
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (clause.value == v) SjColor.Green else Color(0xFFF2F6F1))
                            .clickable { onEdit(clause.copy(value = v)) }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text(label, fontSize = 11.5.sp, color = if (clause.value == v) Color.White else SjColor.TextSub)
                    }
                    Spacer(Modifier.width(6.dp))
                }
            }
        } else {
            OutlinedTextField(
                value = clause.value,
                onValueChange = { onEdit(clause.copy(value = it)) },
                singleLine = true,
                placeholder = { Text(if (isInt) "数字" else "值，例如 跳过", fontSize = 12.sp, color = SjColor.Foot) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                modifier = Modifier.fillMaxWidth(),
                textStyle = androidx.compose.ui.text.TextStyle(fontSize = 13.sp),
            )
        }
    }
}

@Composable
private fun DropdownField(
    label: String,
    options: List<Pair<String, String>>,
    modifier: Modifier = Modifier,
    onPick: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(Color.White)
                .border(1.dp, Color(0xFFDDE6D9), RoundedCornerShape(8.dp))
                .clickable { expanded = true }
                .padding(horizontal = 9.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, fontSize = 12.sp, color = SjColor.TextMain, maxLines = 1)
            Spacer(Modifier.weight(1f))
            Text("▾", fontSize = 10.sp, color = SjColor.Foot)
        }
        androidx.compose.material3.DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            options.forEach { (value, text) ->
                androidx.compose.material3.DropdownMenuItem(
                    text = { Text(text, fontSize = 13.sp) },
                    onClick = {
                        onPick(value)
                        expanded = false
                    },
                )
            }
        }
    }
}

// —————————————————— ③ 试运行 ——————————————————

@Composable
private fun TestTab() {
    val clipboard = LocalClipboardManager.current
    var source by remember { mutableStateOf("[text^=\"跳过\"][clickable=true]") }
    var result by remember { mutableStateOf<SelectorTestResult?>(null) }
    var hint by remember { mutableStateOf("写好选择器后点下方按钮放小圆钮，到目标界面点它试运行") }
    val check = remember(source) { checkSelector(source) }
    val bubbleResult by SelectorToolBridge.result.collectAsState()
    var seenSeq by remember { mutableStateOf(SelectorToolBridge.currentSeq) }

    LaunchedEffect(bubbleResult) {
        val r = bubbleResult ?: return@LaunchedEffect
        if (r.seq == seenSeq || r.action != ToolBubbleAction.TEST_SELECTOR) return@LaunchedEffect
        seenSeq = r.seq
        result = r.test
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        SjGroup("选择器", subtitle = "可粘贴手写规则里的一条 matches") {
            Column(Modifier.padding(12.dp)) {
                OutlinedTextField(
                    value = source,
                    onValueChange = { source = it; result = null },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("选择器", fontSize = 12.sp) },
                    textStyle = androidx.compose.ui.text.TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.5.sp),
                    maxLines = 3,
                )
                Spacer(Modifier.height(6.dp))
                CheckBadge(check)
            }
        }

        Spacer(Modifier.height(6.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(SjColor.Green)
                .clickable {
                    // 放球前把选择器文本写入桥，平台层点球那一刻读取。
                    SelectorToolBridge.testSource = source
                    result = null
                    val reason = startSelectorToolBubble(
                        "已放好小圆钮：切到目标应用、停在广告页，点它试运行；不想要了长按圆钮关闭",
                        ToolBubbleAction.TEST_SELECTOR,
                    )
                    hint = reason ?: "小圆钮已就绪：切到目标应用点它试运行，球不消失、可换页再点；长按圆钮关闭"
                }
                .padding(vertical = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text("◎ 贴到目标界面试运行", color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
        }
        Text(
            hint,
            fontSize = 10.5.sp, color = SjColor.Foot, lineHeight = 15.sp, modifier = Modifier.padding(horizontal = 2.dp, vertical = 8.dp),
        )

        result?.let { res ->
            val diag =
                when (res) {
                    is SelectorTestResult.Hit -> res.diag
                    is SelectorTestResult.Miss -> res.diag
                    else -> emptyList()
                }
            Spacer(Modifier.height(6.dp))
            SjGroup("结果") {
                Column(Modifier.padding(14.dp)) {
                    when (res) {
                        is SelectorTestResult.Hit -> {
                            Text("✓ 命中 ${res.total} 个节点", fontSize = 14.sp, color = SjColor.Green, fontWeight = FontWeight.SemiBold)
                            res.matched.take(3).forEach { node ->
                                Spacer(Modifier.height(6.dp))
                                Text("• ${node.label}  (${node.geometryLabel})", fontSize = 11.5.sp, color = SjColor.TextSub)
                            }
                        }
                        is SelectorTestResult.Miss ->
                            Text("✗ 没找到匹配的节点。展开下面的诊断看是哪一步没过。", fontSize = 12.5.sp, color = SjColor.Amber)
                        is SelectorTestResult.Error ->
                            Text("✗ ${res.message}", fontSize = 12.5.sp, color = SjColor.Warn)
                        is SelectorTestResult.NoService ->
                            Text("无障碍服务没开启，去首页「连接 → 连接与授权」打开再来。", fontSize = 12.5.sp, color = SjColor.Warn)
                    }
                }
            }
            if (diag.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                SjGroup("匹配诊断", subtitle = "每一步条件的命中情况，点开看细节") {
                    Column(Modifier.padding(14.dp)) {
                        diag.forEach { d ->
                            Text(
                                d.oneLiner,
                                fontSize = 10.5.sp,
                                color = if (d.matched == true) SjColor.Green else if (d.matched == false) SjColor.Amber else SjColor.Foot,
                                lineHeight = 15.sp,
                                modifier = Modifier.padding(vertical = 2.dp),
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        val diagText = diag.joinToString("\n") { it.oneLiner }
                        Box(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp))
                                .background(SjColor.IconBg)
                                .clickable { clipboard.setText(AnnotatedString(diagText)) }
                                .padding(vertical = 9.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("复制诊断", fontSize = 12.sp, color = SjColor.Green, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

// —————————————————— ④ 模板 ——————————————————

@Composable
private fun TemplateTab() {
    val clipboard = LocalClipboardManager.current
    var currentId by remember { mutableStateOf(selectorTemplates.first().id) }
    var customWords by remember { mutableStateOf("") }
    var customExclude by remember { mutableStateOf("") }
    val template = selectorTemplates.first { it.id == currentId }
    val text = buildTemplateText(template, customWords, customExclude)

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        SjGroup("选个场景") {
            Column {
                selectorTemplates.forEach { tpl ->
                    val selected = tpl.id == currentId
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .background(if (selected) Color(0xFFF1F8EA) else Color.Transparent)
                            .clickable { currentId = tpl.id }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier.size(30.dp).clip(RoundedCornerShape(9.dp)).background(Color(0xFFE4F3D3)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(tpl.icon, fontSize = 15.sp)
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(tpl.title, fontSize = 13.5.sp, color = SjColor.TextMain, fontWeight = FontWeight.Medium)
                            Text(tpl.subtitle, fontSize = 10.5.sp, color = SjColor.Foot)
                        }
                        if (selected) Text("✓", fontSize = 15.sp, color = SjColor.Green)
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        SjGroup("填空（可选）") {
            Column(Modifier.padding(12.dp)) {
                OutlinedTextField(
                    value = customWords,
                    onValueChange = { customWords = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("补充按钮文字，逗号分隔", fontSize = 12.sp) },
                    placeholder = { Text("例如：知道啦,确认", fontSize = 12.sp, color = SjColor.Foot) },
                    singleLine = true,
                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = 13.sp),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = customExclude,
                    onValueChange = { customExclude = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("排除词，逗号分隔", fontSize = 12.sp) },
                    singleLine = true,
                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = 13.sp),
                )
            }
        }

        Spacer(Modifier.height(12.dp))
        SjGroup("生成结果") {
            Column(Modifier.padding(12.dp)) {
                CodeBlock(text) {
                    clipboard.setText(AnnotatedString(text))
                    ToastUtils.show("已复制，去手写规则里粘贴")
                }
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}
