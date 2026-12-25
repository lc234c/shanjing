/*
 * 闪净 —— 基于 gkd-kit/gkd 修改 (GPL-3.0-only)
 *
 * 自定义规则编辑器。
 *
 * 三段式：归属 → 指纹 → 动作。
 * 顶部一个「抓取」按钮：停在目标页面上点一下，直接把当前界面的按钮列出来，
 * 选中哪个就用它的类名/文字/id/描述/位置把表单填满 —— 这是叮小跳最省事的地方，
 * 也是必须保留的。
 *
 * 字段故意全部可见，不做"高级选项"折叠：这套规则的可控性就是它的卖点，
 * 藏在二级菜单里反而让人不敢用。
 */
package li.gkd.app.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.shanjing.finger.SjFingerRuleGroup
import app.shanjing.vision.SjPixelMatch
import app.shanjing.vision.SjVisionPicker
import app.shanjing.vision.launchSjVisionPicker
import kotlinx.coroutines.launch
import li.gkd.app.sjrule.SjQuality
import li.gkd.app.sjrule.SjRuleCodec
import li.gkd.app.sjrule.SjRuleSpec
import app.shanjing.finger.SjFingerStore
import li.gkd.app.sjrule.advice
import li.gkd.app.sjrule.explain
import li.gkd.app.sjrule.quality
import li.gkd.app.sjrule.shortTitle
import li.gkd.app.sjrule.startFingerRuleReplace
import li.gkd.app.ui.MainViewModel
import li.gkd.app.ui.navigation.SjRuleEditorRoute
import app.shanjing.runtime.ShanjingToast

@Composable
fun SjRuleEditorPage(route: SjRuleEditorRoute) {
    val mainVm = MainViewModel.requireCurrent()
    val original = remember(route) { SjRuleCodec.decode(route.payload) }
    var spec by remember(route) {
        mutableStateOf(
            // 「不限次数」档里 0 和 1 都表示不限，统一归零，
            // 免得输入框显示 1 而实际从不限次
            (original ?: SjRuleSpec()).let { s ->
                if (s.mechanismType == SjRuleSpec.MECHANISM_ALWAYS && s.frequency <= 1) {
                    s.copy(frequency = 0)
                } else {
                    s
                }
            }
        )
    }
    var errors by remember { mutableStateOf<List<String>>(emptyList()) }
    var note by remember { mutableStateOf<String?>(null) }
    var showGroupPicker by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    // 1.8.0j 应用内指法分组：只列当前指法归属应用下的分组，供「所属分组」选择
    val fingerData by SjFingerStore.state.collectAsStateWithLifecycle()
    val appGroups =
        remember(fingerData.ruleGroups, spec.packageName) {
            fingerData.ruleGroups.filter { it.packageName == spec.packageName }
        }
    val groupNameOf: (String) -> String = { id ->
        if (id.isEmpty()) "不分组（平铺）" else appGroups.firstOrNull { it.id == id }?.name ?: "不分组（平铺）"
    }

    fun update(block: (SjRuleSpec) -> SjRuleSpec) {
        spec = block(spec)
    }

    // 1.8.2a M1：采集器返回后回到本页时消费结果，原位填入视觉证据字段
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        val picked = SjVisionPicker.consume() ?: return@LifecycleEventEffect
        when (picked.mode) {
            SjVisionPicker.MODE_TEMPLATE -> {
                val name = picked.templateName
                if (name != null) {
                    update { s ->
                        s.copy(
                            pixelEnabled = true,
                            pixelMode = SjPixelMatch.PIXEL_IMAGE,
                            pixelTemplate = name,
                        )
                    }
                    ShanjingToast.show("已抓取模板小块：$name")
                } else {
                    ShanjingToast.show("模板抓取失败，请重试")
                }
            }
            SjVisionPicker.MODE_COLOR -> {
                val color = picked.color
                if (color != null) {
                    update { s ->
                        s.copy(
                            pixelEnabled = true,
                            pixelMode = SjPixelMatch.PIXEL_COLOR,
                            pixelColor = color,
                        )
                    }
                    ShanjingToast.show("已取色 #%06X".format(color and 0xFFFFFF))
                }
            }
            SjVisionPicker.MODE_AREA -> {
                val region = picked.region
                if (region != null) {
                    update { s -> s.copy(pixelRegion = region) }
                    ShanjingToast.show("限定区域 $region")
                }
            }
        }
    }

    SjPage(title = if (original == null) "新建指法" else "编辑指法", onBack = mainVm.navigator::pop) {
        SjGroup("识别强度") {
            val quality = spec.quality
            Row(
                Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    quality.shortTitle,
                    fontSize = 12.sp,
                    color = androidx.compose.ui.graphics.Color.White,
                    modifier =
                        Modifier
                            .clip(RoundedCornerShape(9.dp))
                            .background(
                                when (quality) {
                                    SjQuality.Strong -> SjColor.Green
                                    SjQuality.Medium -> SjColor.Amber
                                    SjQuality.Weak -> SjColor.Warn
                                }
                            )
                            .padding(horizontal = 9.dp, vertical = 3.dp),
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(quality.explain, fontSize = 12.sp, color = SjColor.TextMain)
                    if (quality.advice.isNotEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        Text(quality.advice, fontSize = 11.sp, color = SjColor.Foot)
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        SjGroup(null) {
            SjNote(
                if (original == null) {
                    "改完点保存，立刻就生效。"
                } else {
                    "改完点保存，立刻就生效。\n" +
                        "按钮换了位置或应用改版失效了？不用删了重建，直接重新点选覆盖这一条。"
                }
            )
            // 失效修复（S17）：只在编辑已有规则时出现，采到的新按钮原位覆盖，不产生重复规则
            if (original != null) {
                Spacer(Modifier.height(4.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(SjColor.IconBg)
                        .clickable {
                            val reason = startFingerRuleReplace(original)
                            if (reason != null) {
                                ShanjingToast.show(reason)
                            } else {
                                mainVm.navigator.pop()
                                ShanjingToast.show("切到目标应用，点小圆钮重新框选按钮")
                            }
                        }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "重新点选替换",
                        fontSize = 13.sp,
                        color = SjColor.Green,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                    )
                    Text("›", fontSize = 18.sp, color = SjColor.Foot)
                }
            }
        }
        Spacer(Modifier.height(10.dp))

        // ---------------------------------------------------------------- 归属
        SjGroup("归属（哪个应用、哪个界面）") {
            SjTextField(
                label = "应用包名",
                value = spec.packageName,
                placeholder = "com.example.app",
                onChange = { update { s -> s.copy(packageName = it.trim()) } },
            )
            SjTextField(
                label = "界面 Activity（可空，空=整个应用）",
                value = spec.activityName.orEmpty(),
                placeholder = "com.example.app.SplashActivity",
                onChange = { update { s -> s.copy(activityName = it.trim().ifBlank { null }) } },
            )
            SjNote("填了就只在这个 Activity 生效，按完整类名精确匹配；留空则整个应用都参与。")
            // 1.8.0j 所属分组：按应用归类，只列本应用的分组
            if (spec.packageName.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(SjColor.IconBg)
                        .clickable { showGroupPicker = true }
                        .padding(horizontal = 12.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("所属分组", fontSize = 12.sp, color = SjColor.TextSub)
                        Text(groupNameOf(spec.groupId), fontSize = 14.sp, color = SjColor.TextMain)
                    }
                    Text("更换 ▾", fontSize = 12.sp, color = SjColor.Green, fontWeight = FontWeight.Medium)
                }
            }
        }

        // ---------------------------------------------------------------- 指纹
        Spacer(Modifier.height(10.dp))
        SjGroup("指纹（长什么样）") {
            SjTextField(
                label = "文字 text",
                value = spec.text.orEmpty(),
                placeholder = "跳过",
                onChange = { update { s -> s.copy(text = it.ifBlank { null }) } },
            )
            SjChoiceRow(
                options =
                    listOf(
                        SjRuleSpec.TEXT_EXACT to "完全相同",
                        SjRuleSpec.TEXT_CONTAINS to "包含",
                        SjRuleSpec.TEXT_REGEX to "正则",
                    ),
                selected = spec.textType,
                onSelect = { update { s -> s.copy(textType = it) } },
            )
            SjDivider()
            SjTextField(
                label = "资源 id",
                value = spec.resId.orEmpty(),
                placeholder = "com.example.app:id/skip",
                onChange = { update { s -> s.copy(resId = it.trim().ifBlank { null }) } },
            )
            SjTextField(
                label = "类名 className",
                value = spec.className.orEmpty(),
                placeholder = "android.widget.TextView",
                onChange = { update { s -> s.copy(className = it.trim().ifBlank { null }) } },
            )
            SjTextField(
                label = "内容描述 contentDescription",
                value = spec.contentDescription.orEmpty(),
                placeholder = "关闭广告",
                onChange = { update { s -> s.copy(contentDescription = it.ifBlank { null }) } },
            )
            SjDivider()
            SjTriChoice(
                label = "clickable（只加分，不否决）",
                value = spec.clickable,
                onChange = { update { s -> s.copy(clickable = it) } },
            )
            SjTriChoice(
                label = "longClickable",
                value = spec.longClickable,
                onChange = { update { s -> s.copy(longClickable = it) } },
            )
        }

        // ---------------------------------------------------------------- 视觉证据（1.8.2a M1）
        Spacer(Modifier.height(10.dp))
        SjGroup("视觉证据（选填，默认关闭）") {
            SjSwitchRow(
                title = "启用视觉证据",
                checked = spec.pixelEnabled,
                subtitle = "节点树没命中时才抓帧；需先在设置里打开视觉识别总开关",
                onChange = { on ->
                    update { s ->
                        s.copy(
                            pixelEnabled = on,
                            pixelMode = if (on && s.pixelMode == SjPixelMatch.PIXEL_OFF) SjPixelMatch.PIXEL_IMAGE else s.pixelMode,
                        )
                    }
                },
            )
            if (spec.pixelEnabled) {
                SjDivider()
                SjNote("点下方「模板小块 / 目标颜色 / 识别区域」会放出悬浮球：请先切到目标 App 停好要采集的画面，再点球展开框选；整屏只在内存处理，只保存你框选的小块。")
                SjChoiceRow(
                    options = listOf(
                        SjPixelMatch.PIXEL_IMAGE to "找图",
                        SjPixelMatch.PIXEL_COLOR to "找色",
                        SjPixelMatch.PIXEL_OCR to "OCR文字",
                    ),
                    selected = spec.pixelMode,
                    onSelect = { update { s -> s.copy(pixelMode = it) } },
                )
                when (spec.pixelMode) {
                    SjPixelMatch.PIXEL_OCR -> {
                        SjTextField(
                            label = "要识别的文字",
                            value = spec.pixelOcrText.orEmpty(),
                            placeholder = "例如：跳过 / =关闭（= 开头为精确匹配）",
                            onChange = { update { s -> s.copy(pixelOcrText = it.trim().ifBlank { null }) } },
                        )
                        SjNote("需在设置 → 视觉识别里导入中/英文 .nb 模型并选定模型；默认包含匹配。")
                    }
                    SjPixelMatch.PIXEL_COLOR -> {
                        val color = spec.pixelColor
                        SjRow(
                            "目标颜色",
                            if (color == null) "未拾取" else "#%06X".format(color and 0xFFFFFF),
                            chevron = true,
                        ) { launchSjVisionPicker(SjVisionPicker.MODE_COLOR) }
                        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                            SjNumberField(
                                label = "容差 0..100",
                                value = spec.pixelTolerance,
                                modifier = Modifier.weight(1f),
                                onChange = { update { s -> s.copy(pixelTolerance = it ?: 24) } },
                            )
                        }
                    }
                    else -> {
                        SjRow(
                            "模板小块",
                            spec.pixelTemplate ?: "未抓取",
                            chevron = true,
                        ) { launchSjVisionPicker(SjVisionPicker.MODE_TEMPLATE) }
                        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                            SjNumberField(
                                label = "强身份门槛 %",
                                value = (spec.pixelSimilarity * 100f).toInt(),
                                modifier = Modifier.weight(1f),
                                onChange = { v ->
                                    update { s ->
                                        s.copy(pixelSimilarity = ((v ?: 85).coerceIn(30, 100)) / 100f)
                                    }
                                },
                            )
                        }
                        SjSwitchRow(
                            title = "边缘模式",
                            checked = spec.pixelEdgeMode,
                            subtitle = "按轮廓匹配，抗换肤与亮度变化",
                            onChange = { update { s -> s.copy(pixelEdgeMode = it) } },
                        )
                        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                            SjNumberField(
                                label = "取第几个命中 1..20",
                                value = spec.pixelMatchIndex + 1,
                                modifier = Modifier.weight(1f),
                                onChange = { v ->
                                    val next = ((v ?: 1) - 1).coerceIn(0, SjPixelMatch.MAX_MATCH_RESULTS - 1)
                                    update { s ->
                                        s.copy(
                                            pixelMatchIndex = next,
                                            pixelMinMatches = maxOf(s.pixelMinMatches, next + 1),
                                        )
                                    }
                                },
                            )
                            Spacer(Modifier.width(8.dp))
                            SjNumberField(
                                label = "最少命中数 1..20",
                                value = spec.pixelMinMatches,
                                modifier = Modifier.weight(1f),
                                onChange = { v ->
                                    val next = (v ?: 1).coerceIn(1, SjPixelMatch.MAX_MATCH_RESULTS)
                                    update { s ->
                                        s.copy(
                                            pixelMinMatches = next,
                                            pixelMatchIndex = minOf(s.pixelMatchIndex, next - 1),
                                        )
                                    }
                                },
                            )
                        }
                        SjChoiceRow(
                            options = listOf(
                                SjPixelMatch.ORDER_SCORE to "按相似度排序",
                                SjPixelMatch.ORDER_READING to "按屏幕顺序排序",
                            ),
                            selected = spec.pixelMatchOrder,
                            onSelect = { update { s -> s.copy(pixelMatchOrder = it) } },
                        )
                        SjNote("同一次扫描最多 20 个候选；按选定口径取第 N 个，一帧仍只点一个目标。")
                    }
                }
                SjDivider()
                SjRow(
                    "限定区域",
                    spec.pixelRegion ?: "全屏",
                    chevron = true,
                ) { launchSjVisionPicker(SjVisionPicker.MODE_AREA) }
                val anchors =
                    listOf(
                        SjPixelMatch.ANCHOR_TOP_LEFT, SjPixelMatch.ANCHOR_TOP, SjPixelMatch.ANCHOR_TOP_RIGHT,
                        SjPixelMatch.ANCHOR_LEFT, SjPixelMatch.ANCHOR_CENTER, SjPixelMatch.ANCHOR_RIGHT,
                        SjPixelMatch.ANCHOR_BOTTOM_LEFT, SjPixelMatch.ANCHOR_BOTTOM, SjPixelMatch.ANCHOR_BOTTOM_RIGHT,
                    )
                SjRow(
                    "命中锚点",
                    spec.pixelAnchor,
                    chevron = true,
                ) {
                    val next = anchors[(anchors.indexOf(spec.pixelAnchor) + 1) % anchors.size]
                    update { s -> s.copy(pixelAnchor = next) }
                }
                SjNote(
                    "整屏截图只在内存匹配，不落盘、不上传；仅保存你主动框选的小块。" +
                        "任务组步骤暂不支持视觉证据。"
                )
            }
        }

        // ---------------------------------------------------------------- 负向证据
        Spacer(Modifier.height(10.dp))
        SjGroup("排除条件（命中这些就不点，用来避开误触）") {
            SjTextField(
                label = "排除文字（含此串则不命中）",
                value = spec.excludeText.orEmpty(),
                placeholder = "例如：广告",
                onChange = { update { s -> s.copy(excludeText = it.ifBlank { null }) } },
            )
            SjTextField(
                label = "排除 id（含此串则不命中）",
                value = spec.excludeId.orEmpty(),
                placeholder = "例如：close_btn",
                onChange = { update { s -> s.copy(excludeId = it.trim().ifBlank { null }) } },
            )
            SjTextField(
                label = "排除描述（含此串则不命中）",
                value = spec.excludeDesc.orEmpty(),
                placeholder = "例如：关闭广告",
                onChange = { update { s -> s.copy(excludeDesc = it.ifBlank { null }) } },
            )
            SjNote("留空不启用。至少保留一个正向指纹字段，排除条件才有意义。")
        }

        // ---------------------------------------------------------------- 高级匹配
        Spacer(Modifier.height(10.dp))
        SjGroup("高级匹配（可调，不懂就留空）") {
            SjNumberField(
                label = "分数门槛",
                value = spec.minScore?.takeIf { it > 0 },
                placeholder = "默认",
                onChange = { update { s -> s.copy(minScore = it?.takeIf { v -> v > 0 }) } },
            )
            SjNote(
                "门槛越高越不容易误点，但也可能漏掉。留空 = 用默认判定（推荐）。"
            )
            SjDivider()
            Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                SjNumberField(
                    label = "id权重",
                    value = spec.weightId,
                    modifier = Modifier.weight(1f),
                    onChange = { update { s -> s.copy(weightId = it) } },
                )
                SjNumberField(
                    label = "文字权重",
                    value = spec.weightText,
                    modifier = Modifier.weight(1f),
                    onChange = { update { s -> s.copy(weightText = it) } },
                )
            }
            Row(Modifier.padding(horizontal = 12.dp)) {
                SjNumberField(
                    label = "类名权重",
                    value = spec.weightClass,
                    modifier = Modifier.weight(1f),
                    onChange = { update { s -> s.copy(weightClass = it) } },
                )
                SjNumberField(
                    label = "描述权重",
                    value = spec.weightDesc,
                    modifier = Modifier.weight(1f),
                    onChange = { update { s -> s.copy(weightDesc = it) } },
                )
            }
            SjNote(
                "默认：id=4 文字=4 类名=2 描述=3 几何=2。权重只影响多条候选谁优先，一般不用动。"
            )
        }

        // ---------------------------------------------------------------- 几何
        Spacer(Modifier.height(10.dp))
        SjGroup("几何（在哪、多大，按屏幕百分比）") {
            Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                SjNumberField(
                    label = "中心X%",
                    value = spec.centerX,
                    modifier = Modifier.weight(1f),
                    onChange = { update { s -> s.copy(centerX = it) } },
                )
                SjNumberField(
                    label = "中心Y%",
                    value = spec.centerY,
                    modifier = Modifier.weight(1f),
                    onChange = { update { s -> s.copy(centerY = it) } },
                )
            }
            Row(Modifier.padding(horizontal = 12.dp)) {
                SjNumberField(
                    label = "宽%",
                    value = spec.width,
                    modifier = Modifier.weight(1f),
                    onChange = { update { s -> s.copy(width = it) } },
                )
                SjNumberField(
                    label = "高%",
                    value = spec.height,
                    modifier = Modifier.weight(1f),
                    onChange = { update { s -> s.copy(height = it) } },
                )
            }
            SjNote(
                "不填就不校验。容差：X ±15%、Y ±5%、宽高 ±5%。" +
                    "强指纹（id/精确文字）命中时，几何只作警告不会否决。"
            )
        }

        // ---------------------------------------------------------------- 行为
        Spacer(Modifier.height(10.dp))
        SjGroup("动作") {
            SjChoiceRow(
                options =
                    listOf(
                        SjRuleSpec.DO_CLICK to "点击",
                        SjRuleSpec.DO_BACK to "返回键",
                        SjRuleSpec.DO_LONG_CLICK to "长按",
                        SjRuleSpec.DO_CLICK_POSITION to "坐标点击",
                    ),
                selected = spec.doType,
                onSelect = { update { s -> s.copy(doType = it) } },
            )
        }

        Spacer(Modifier.height(10.dp))
        SjGroup("生效机制") {
            SjChoiceFlow(
                options =
                    listOf(
                        SjRuleSpec.MECHANISM_PAGE to "每个界面",
                        SjRuleSpec.MECHANISM_APP to "本应用累计",
                        SjRuleSpec.MECHANISM_ALWAYS to "不限次数",
                        SjRuleSpec.MECHANISM_PROPERTY to "只匹配不点",
                    ),
                selected = spec.mechanismType,
                onSelect = { picked ->
                    update { s ->
                        when {
                            // 进「不限次数」：次数归零，输入框显示“不限”
                            picked == SjRuleSpec.MECHANISM_ALWAYS -> s.copy(
                                mechanismType = picked,
                                frequency = if (s.mechanismType == picked) s.frequency else 0,
                            )
                            // 从「不限次数」退回来：恢复默认一次
                            s.frequency <= 0 -> s.copy(mechanismType = picked, frequency = 1)
                            else -> s.copy(mechanismType = picked)
                        }
                    }
                },
            )
            SjDivider()
            Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                SjNumberField(
                    label = "延迟(ms)",
                    value = spec.delayTime.toInt(),
                    modifier = Modifier.weight(1f),
                    onChange = { update { s -> s.copy(delayTime = (it ?: 0).toLong()) } },
                )
                SjNumberField(
                    label = "次数上限",
                    value = spec.frequency.takeIf { it > 0 },
                    placeholder =
                        if (spec.mechanismType == SjRuleSpec.MECHANISM_ALWAYS) "不限" else "1",
                    enabled = spec.frequencyEditable,
                    modifier = Modifier.weight(1f),
                    onChange = { update { s -> s.copy(frequency = it ?: 0) } },
                )
            }
            Row(Modifier.padding(horizontal = 12.dp)) {
                SjNumberField(
                    label = "两次间隔(ms)",
                    value = spec.actionCdTime.toInt().takeIf { it > 0 },
                    placeholder = "不限制",
                    modifier = Modifier.weight(1f),
                    onChange = { update { s -> s.copy(actionCdTime = (it ?: 0).toLong()) } },
                )
                Column(Modifier.weight(1f).padding(top = 20.dp)) {
                    Text(
                        cdSummary(spec),
                        fontSize = 11.sp,
                        color = SjColor.Foot,
                        lineHeight = 15.sp,
                    )
                }
            }
            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                Text(
                    spec.mechanismHint,
                    fontSize = 11.5.sp,
                    color = SjColor.TextSub,
                    lineHeight = 17.sp,
                )
            }
        }

        // ---------------------------------------------------------------- 其它
        Spacer(Modifier.height(10.dp))
        SjGroup(null) {
            SjTextField(
                label = "备注（会显示在指法列表里）",
                value = spec.remark.orEmpty(),
                placeholder = "例如：开屏 5 秒跳过",
                onChange = { update { s -> s.copy(remark = it.ifBlank { null }) } },
            )
            SjDivider()
            SjSwitchRow(
                title = "启用这条指法",
                checked = spec.status,
                onText = "启用",
                offText = "停用",
            ) { on -> update { s -> s.copy(status = on) } }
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
                    val localErrors = spec.validate()
                    if (localErrors.isNotEmpty()) {
                        errors = localErrors
                        return@clickable
                    }
                    scope.launch {
                        val result = SjFingerStore.upsert(spec, original)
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
            Text("保存", fontSize = 15.sp, color = androidx.compose.ui.graphics.Color.White, fontWeight = FontWeight.Medium)
        }
        Spacer(Modifier.height(10.dp))

        // 1.8.0j 所属分组选择弹层：不分组（平铺）+ 本应用下的全部分组
        if (showGroupPicker) {
            AlertDialog(
                onDismissRequest = { showGroupPicker = false },
                title = { Text("选择所属分组", fontSize = 16.sp) },
                text = {
                    LazyColumn(Modifier.height(280.dp)) {
                        item {
                            GroupPickItem(
                                text = "不分组（平铺显示）",
                                selected = spec.groupId.isEmpty(),
                            ) {
                                update { s -> s.copy(groupId = "") }
                                showGroupPicker = false
                            }
                        }
                        items(appGroups.size) { i ->
                            val g = appGroups[i]
                            GroupPickItem(
                                text = g.name + if (g.enabled) "" else "（已关闭）",
                                selected = spec.groupId == g.id,
                            ) {
                                update { s -> s.copy(groupId = g.id) }
                                showGroupPicker = false
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { showGroupPicker = false }) { Text("关闭") } },
            )
        }
    }
}

// ---------------------------------------------------------------------------- 小组件

@Composable
private fun GroupPickItem(text: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, fontSize = 14.sp, color = SjColor.TextMain, modifier = Modifier.weight(1f))
        if (selected) Text("✓", fontSize = 15.sp, color = SjColor.Green)
    }
}

@Composable
private fun SjTextField(
    label: String,
    value: String,
    placeholder: String = "",
    onChange: (String) -> Unit,
) {
    Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
        Text(label, fontSize = 11.sp, color = SjColor.TextSub)
        OutlinedTextField(
            value = value,
            onValueChange = onChange,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            textStyle = androidx.compose.material3.LocalTextStyle.current.copy(fontSize = 14.sp),
            placeholder = { Text(placeholder, fontSize = 13.sp, color = SjColor.Foot) },
        )
    }
}

@Composable
fun SjNumberField(
    label: String,
    value: Int?,
    modifier: Modifier = Modifier,
    placeholder: String = "不校验",
    enabled: Boolean = true,
    onChange: (Int?) -> Unit,
) {
    Column(modifier.padding(horizontal = 4.dp, vertical = 6.dp)) {
        Text(
            label,
            fontSize = 11.sp,
            color = if (enabled) SjColor.TextSub else SjColor.Foot,
        )
        OutlinedTextField(
            value = value?.toString().orEmpty(),
            onValueChange = { text ->
                val digits = text.filter { it.isDigit() }
                onChange(digits.toIntOrNull())
            },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            enabled = enabled,
            textStyle = androidx.compose.material3.LocalTextStyle.current.copy(fontSize = 14.sp),
            placeholder = { Text(placeholder, fontSize = 12.sp, color = SjColor.Foot) },
        )
    }
}

/** 三态布尔：不校验 / 是 / 否 */
@Composable
private fun SjTriChoice(
    label: String,
    value: Boolean?,
    onChange: (Boolean?) -> Unit,
) {
    Column(Modifier.padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 10.dp)) {
        Text(label, fontSize = 13.sp, color = SjColor.TextMain)
        Spacer(Modifier.height(6.dp))
        Row {
            SjChip("不校验", value == null) { onChange(null) }
            SjChip("是", value == true) { onChange(true) }
            SjChip("否", value == false) { onChange(false) }
        }
    }
}

@Composable
private fun SjChoiceRow(
    options: List<Pair<Int, String>>,
    selected: Int,
    onSelect: (Int) -> Unit,
) {
    Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
        options.forEach { (value, text) ->
            SjChip(text, value == selected) { onSelect(value) }
        }
    }
}

/** 四档文案变长后一行放不下，这里允许换行 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun SjChoiceFlow(
    options: List<Pair<Int, String>>,
    selected: Int,
    onSelect: (Int) -> Unit,
) {
    FlowRow(
        Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        options.forEach { (value, text) ->
            SjChip(text, value == selected) { onSelect(value) }
        }
    }
}

/** 两次间隔旁边的一句话：填了次数时顺手估个耗时，免得 5 次在半秒里点完 */
private fun cdSummary(spec: SjRuleSpec): String {
    val cd = spec.actionCdTime
    if (cd <= 0) return "留空 = 命中就点，\n中间不等待"
    val times = spec.frequency
    if (times <= 1) return "两次之间\n至少隔 ${cd}ms"
    val seconds = ((times - 1).toLong() * cd + 999) / 1000
    return "约 $seconds 秒\n点完 $times 次"
}

@Composable
private fun SjChip(text: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        text,
        fontSize = 12.sp,
        color = if (selected) androidx.compose.ui.graphics.Color.White else SjColor.TextSub,
        modifier =
            Modifier
                .padding(end = 6.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(if (selected) SjColor.Green else SjColor.Line)
                .clickable { onClick() }
                .padding(horizontal = 10.dp, vertical = 6.dp),
    )
}
