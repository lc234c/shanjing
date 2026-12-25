/*
 * 闪净 —— 基于 gkd-kit/gkd 修改 (GPL-3.0-only)
 *
 * 叮小跳式自定义规则：数据模型。
 *
 * 这套规则不是 selector 表达式，而是「归属 + 指纹 + 几何 + 行为」四组字段，
 * 字段与叮小跳（com.microfield.dingskip）的 Rule 实体一一对应：
 *
 *   归属   packageName / activityName        —— 强绑定，先于一切指纹判定
 *   指纹   className / text / resId /
 *          contentDescription /
 *          clickable / longClickable         —— 任意组合，空字段不参与
 *   几何   centerX / centerY / width / height —— 屏幕百分比（0..100）
 *   行为   doType / mechanismType /
 *          delayTime / actionCdTime /
 *          frequency / status                —— 点/返回/长按/坐标 + 完成机制
 *
 * 几何值统一用「整数百分比」，与叮小跳数据库存的值同量纲，导入时不用换算；
 * 判定时按屏幕尺寸还原成像素，容差见 [SjMatcher]。
 *
 * 之所以不编译成 selector：selector 是「精确表达式」，一个属性变化整条规则就
 * 失效；这套规则的价值恰恰在于「强身份命中即可、其余字段只做参考」的降级匹配。
 */
package li.gkd.app.sjrule

import app.shanjing.vision.SjPixelMatch
import kotlinx.serialization.Serializable

@Serializable
data class SjRuleSpec(
    /** 归属：应用包名，必填 */
    val packageName: String = "",
    /** 归属：Activity 全名；null/空表示整个应用内生效 */
    val activityName: String? = null,
    // ---------------------------------------------------------------- 指纹
    val className: String? = null,
    val text: String? = null,
    val resId: String? = null,
    val contentDescription: String? = null,
    val clickable: Boolean? = null,
    val longClickable: Boolean? = null,
    // ---------------------------------------------------------------- 几何
    /** 中心点 X，屏幕宽度百分比 0..100 */
    val centerX: Int? = null,
    /** 中心点 Y，屏幕高度百分比 0..100 */
    val centerY: Int? = null,
    /** 宽度，屏幕宽度百分比 0..100 */
    val width: Int? = null,
    /** 高度，屏幕高度百分比 0..100 */
    val height: Int? = null,
    // ---------------------------------------------------------------- 行为
    val doType: Int = DO_CLICK,
    val mechanismType: Int = MECHANISM_PAGE,
    /** 命中后延迟多久动作（毫秒） */
    val delayTime: Long = 0L,
    /** 两次动作之间的间隔（毫秒）；0 表示不限制 */
    val actionCdTime: Long = 0L,
    /** 生效次数上限；0 表示不限制（只在「不限次数」档用得着） */
    val frequency: Int = 1,
    /** 规则开关 */
    val status: Boolean = true,
    /** text 的比对方式，见 TEXT_* */
    val textType: Int = TEXT_EXACT,
    /** 用户备注，只用于展示 */
    val remark: String? = null,
    /**
     * 1.8.0j 应用内指法分组 id：归属 SjFingerRuleGroup.id；空表示不归属分组（平铺显示）。
     * 分组只做归类与批量开关，匹配行为不变；旧规则缺字段自动取空串，行为不变。
     */
    val groupId: String = "",
    // ---------------------------------------------------------- 1.8.0 高级匹配参数
    // 以下字段全部带默认值：旧规则缺字段时自动取默认，匹配行为与 1.7.9 完全一致。
    /** 负向证据：节点文字含此串则否决（用来排除“关闭广告”之外的“关闭”按钮等） */
    val excludeText: String? = null,
    /** 负向证据：节点 id 含此串则否决 */
    val excludeId: String? = null,
    /** 负向证据：节点描述含此串则否决 */
    val excludeDesc: String? = null,
    /** 命中分数门槛，0/空=沿用默认判定；>0 时得分必须达到才命中（提高精度、减少误触） */
    val minScore: Int? = null,
    /** 各维度权重覆盖；留空=用默认值。默认值与 1.7.9 的硬编码分值完全一致。 */
    val weightId: Int? = null,
    val weightText: Int? = null,
    val weightClass: Int? = null,
    val weightDesc: Int? = null,
    val weightGeometry: Int? = null,
    // ------------------------------------------------- 1.8.2a 视觉证据（全默认，旧规则零迁移）
    /** 视觉证据开关；默认关，且需视觉识别总开关同时打开才生效 */
    val pixelEnabled: Boolean = false,
    /** 1=找图模板，2=找色，3=OCR 文字（1.8.2b M2） */
    val pixelMode: Int = SjPixelMatch.PIXEL_OFF,
    /** 找图模板文件名（应用私有 vision_templates 目录下的小块，非整屏截图） */
    val pixelTemplate: String? = null,
    /** 找色目标 ARGB 色值 */
    val pixelColor: Int? = null,
    /** 找色容差 0..100；颜色距离用 HSV 环绕度量 */
    val pixelTolerance: Int = 24,
    /** 找图 ZNCC 强身份门槛（低于它但高于弱门槛算弱身份） */
    val pixelSimilarity: Float = 0.85f,
    /** 限定区域，格式 "x,y,w,h" 屏幕百分比；留空为全屏 */
    val pixelRegion: String? = null,
    /** 边缘模式：用 Sobel 梯度幅值匹配，抗换肤 */
    val pixelEdgeMode: Boolean = false,
    /** 命中框的九宫格锚点，决定点击落点 */
    val pixelAnchor: String = SjPixelMatch.ANCHOR_CENTER,
    /** OCR 文字条件：默认包含匹配，前缀 "=" 表示精确匹配（1.8.2b M2） */
    val pixelOcrText: String? = null,
    /** 1.8.2c：找图第几个命中（0=第一个，1=第二个…）；仅找图模式生效 */
    val pixelMatchIndex: Int = 0,
    /** 1.8.2c：找图最少命中数（至少出现这么多个同模板目标才算命中） */
    val pixelMinMatches: Int = 1,
    /** 1.8.2c：多目标排序口径，SjPixelMatch.ORDER_SCORE / ORDER_READING */
    val pixelMatchOrder: Int = SjPixelMatch.ORDER_SCORE,
) {
    // ------------------------------------------------------------------ 计算属性
    val hasIdentity: Boolean
        get() = !className.isNullOrEmpty() ||
            !text.isNullOrEmpty() ||
            !resId.isNullOrEmpty() ||
            !contentDescription.isNullOrEmpty()

    val hasGeometry: Boolean
        get() = centerX != null || centerY != null || width != null || height != null

    /** 只有坐标、没有任何指纹：只能靠几何定位，命中率低但必须允许（用户手画的点） */
    val isGeometryOnly: Boolean
        get() = !hasIdentity && hasGeometry

    val doTypeText: String
        get() =
            when (doType) {
                DO_CLICK -> "点击"
                DO_BACK -> "返回键"
                DO_LONG_CLICK -> "长按"
                DO_CLICK_POSITION -> "坐标点击"
                else -> "点击"
            }

    val mechanismText: String
        get() =
            when (mechanismType) {
                MECHANISM_PROPERTY -> "只匹配不点"
                MECHANISM_PAGE -> "每个界面"
                MECHANISM_APP -> "本应用累计"
                MECHANISM_ALWAYS -> "不限次数"
                else -> "每个界面"
            }

    /** 档位的一句话解释，编辑器里显示在输入框下面 */
    val mechanismHint: String
        get() =
            when (mechanismType) {
                MECHANISM_PROPERTY -> "只算命中、记进触发记录，不动屏幕。用来验证指纹准不准。"
                MECHANISM_PAGE -> "换一个界面就重新计数，每个界面各点 N 次。"
                MECHANISM_APP -> "整个应用累计 N 次，翻页不清零；切到别的应用再回来才重置。"
                MECHANISM_ALWAYS -> "在这个应用里一直点，直到界面没了；次数留空就是真的不限制。"
                else -> ""
            }

    /** 次数上限是否可填：「只匹配不点」不执行动作，填了也没意义 */
    val frequencyEditable: Boolean
        get() = mechanismType != MECHANISM_PROPERTY

    /** 次数上限的显示值：0 表示不限 */
    val frequencyText: String
        get() = if (frequency <= 0) "不限" else frequency.toString()

    // ---- 生效权重：字段为空时取默认，保证旧规则行为不变 ----
    val effWeightId: Int get() = weightId ?: DEFAULT_WEIGHT_ID
    val effWeightText: Int get() = weightText ?: DEFAULT_WEIGHT_TEXT
    val effWeightClass: Int get() = weightClass ?: DEFAULT_WEIGHT_CLASS
    val effWeightDesc: Int get() = weightDesc ?: DEFAULT_WEIGHT_DESC
    val effWeightGeometry: Int get() = weightGeometry ?: DEFAULT_WEIGHT_GEOMETRY
    val effMinScore: Int get() = minScore ?: 0

    val hasNegativeEvidence: Boolean
        get() = !excludeText.isNullOrEmpty() || !excludeId.isNullOrEmpty() || !excludeDesc.isNullOrEmpty()

    /** 是否启用了视觉证据（旧规则恒为 false）。 */
    val hasPixel: Boolean
        get() = pixelEnabled && pixelMode in SjPixelMatch.PIXEL_IMAGE..SjPixelMatch.PIXEL_OCR

    /**
     * 1.8.0p：按规则自身字段预告身份强度，与 SjMatcher 的强/弱身份口径一致。
     * 不跑节点树，供任务组步骤编辑器与诊断页提示「弱指纹」，不改变匹配判定。
     */
    val fingerprintStrength: SjStrength
        get() =
            when {
                !resId.isNullOrEmpty() ||
                    (textType == TEXT_EXACT && !text.isNullOrEmpty()) ||
                    (!contentDescription.isNullOrEmpty() && !className.isNullOrEmpty()) -> SjStrength.STRONG
                !text.isNullOrEmpty() || !className.isNullOrEmpty() || !contentDescription.isNullOrEmpty() ->
                    SjStrength.WEAK
                else -> SjStrength.NONE
            }

    /** 一行摘要，列表里显示 */
    fun summary(): String {
        val parts = mutableListOf<String>()
        if (!text.isNullOrEmpty()) parts += if (textType == TEXT_CONTAINS) "文字包含「$text」" else "文字「$text」"
        if (!resId.isNullOrEmpty()) parts += "id=$resId"
        if (!className.isNullOrEmpty()) parts += className.substringAfterLast('.')
        if (!contentDescription.isNullOrEmpty()) parts += "描述「$contentDescription」"
        if (parts.isEmpty() && hasGeometry) parts += "位置 ${centerX ?: "-"}%,${centerY ?: "-"}%"
        if (hasPixel) {
            parts += when (pixelMode) {
                SjPixelMatch.PIXEL_IMAGE -> {
                    val b = StringBuilder("找图${pixelTemplate?.let { "「$it」" }.orEmpty()}")
                    if (pixelMatchIndex > 0) b.append(" · 第 ${pixelMatchIndex + 1} 个")
                    if (pixelMinMatches > 1) b.append(" · 至少 $pixelMinMatches 个")
                    if (pixelMatchOrder == SjPixelMatch.ORDER_READING) b.append(" · 屏幕顺序")
                    b.toString()
                }
                SjPixelMatch.PIXEL_COLOR -> "找色 #%06X".format(pixelColor ?: 0)
                SjPixelMatch.PIXEL_OCR -> "OCR「$pixelOcrText」"
                else -> "视觉证据"
            }
        }
        if (parts.isEmpty()) return "空规则"
        return parts.joinToString(" · ")
    }

    /**
     * 保存前的自检。返回空表示可以落库。
     *
     * 规则引擎要求「至少一个身份字段」或「至少一个几何字段」，两者都没有的规则
     * 会匹配整棵树的第一个节点，那一定是误触，所以直接拒绝。
     */
    fun validate(): List<String> {
        val errors = mutableListOf<String>()
        if (packageName.isBlank()) errors += "缺少应用包名"
        if (!hasIdentity && !hasGeometry && !hasPixel) {
            errors += "至少要填一个指纹字段、几何字段或视觉证据"
        }
        if (hasGeometry) {
            for ((name, value) in
                listOf(
                    "中心X" to centerX,
                    "中心Y" to centerY,
                    "宽度" to width,
                    "高度" to height,
                )) {
                if (value != null && (value < 0 || value > 100)) {
                    errors += "$name 必须在 0..100 之间"
                }
            }
        }
        if (doType !in DO_CLICK..DO_CLICK_POSITION) errors += "未知的动作类型 $doType"
        if (mechanismType !in MECHANISM_PROPERTY..MECHANISM_ALWAYS) errors += "未知的生效机制 $mechanismType"
        if (textType !in TEXT_EXACT..TEXT_REGEX) errors += "未知的文字比对方式 $textType"
        val textValue = text
        if (textType == TEXT_REGEX && !textValue.isNullOrEmpty()) {
            val ok = runCatching { Regex(textValue) }.isSuccess
            if (!ok) errors += "正则表达式写法有误"
        }
        if (delayTime < 0) errors += "延迟不能为负"
        if (actionCdTime < 0) errors += "两次间隔不能为负"
        if (frequency < 0) errors += "次数不能为负"
        if (doType == DO_CLICK_POSITION && (centerX == null || centerY == null)) {
            errors += "坐标点击需要同时填中心 X 与中心 Y"
        }
        // 1.8.0 高级参数校验
        listOf(
            "分数门槛" to minScore,
            "id权重" to weightId,
            "文字权重" to weightText,
            "类名权重" to weightClass,
            "描述权重" to weightDesc,
            "几何权重" to weightGeometry,
        ).forEach { (name, value) ->
            if (value != null && value < 0) errors += "$name 不能为负"
        }
        // 负向证据至少要有一个正向身份字段才有意义
        if (hasNegativeEvidence && !hasIdentity) {
            errors += "排除条件要配合至少一个正向指纹字段"
        }
        // 1.8.2a 视觉证据校验
        if (pixelEnabled) {
            when (pixelMode) {
                SjPixelMatch.PIXEL_IMAGE -> {
                    if (pixelTemplate.isNullOrBlank()) errors += "找图需要先用采集器抓取模板小块"
                    if (pixelMatchIndex !in 0 until SjPixelMatch.MAX_MATCH_RESULTS) {
                        errors += "第几个命中须在 1..${SjPixelMatch.MAX_MATCH_RESULTS} 之间"
                    }
                    if (pixelMinMatches !in 1..SjPixelMatch.MAX_MATCH_RESULTS) {
                        errors += "最少命中数须在 1..${SjPixelMatch.MAX_MATCH_RESULTS} 之间"
                    }
                    if (pixelMatchIndex in 0 until SjPixelMatch.MAX_MATCH_RESULTS &&
                        pixelMinMatches in 1..SjPixelMatch.MAX_MATCH_RESULTS &&
                        pixelMatchIndex >= pixelMinMatches
                    ) {
                        errors += "第几个命中须不大于最少命中数，否则不会命中"
                    }
                    if (pixelMatchOrder !in SjPixelMatch.ORDER_SCORE..SjPixelMatch.ORDER_READING) {
                        errors += "请选择多目标排序口径"
                    }
                }
                SjPixelMatch.PIXEL_COLOR -> {
                    if (pixelColor == null) errors += "找色需要先用采集器拾取颜色"
                }
                SjPixelMatch.PIXEL_OCR -> {
                    if (pixelOcrText.isNullOrBlank()) errors += "OCR 模式需要填写要匹配的文字（前缀 = 表示精确匹配）"
                }
                else -> errors += "请选择找图或找色模式"
            }
            if (pixelSimilarity < 0.3f || pixelSimilarity > 1f) errors += "相似度门槛须在 0.3..1.0 之间"
            if (pixelTolerance < 0 || pixelTolerance > 100) errors += "找色容差须在 0..100 之间"
            if (!pixelRegion.isNullOrBlank()) {
                val p = pixelRegion.split(',').map { it.toFloatOrNull() }
                if (p.size != 4 || p.any { it == null || it < 0f || it > 100f }) {
                    errors += "限定区域格式应为 x,y,w,h（0..100 百分比）"
                }
            }
        }
        return errors
    }

    /** 复制一份并清掉几何字段（用户从「抓取」切到「手填」时用） */
    fun withoutGeometry(): SjRuleSpec = copy(centerX = null, centerY = null, width = null, height = null)

    companion object {
        const val DO_CLICK = 0
        const val DO_BACK = 1
        const val DO_LONG_CLICK = 2
        const val DO_CLICK_POSITION = 3

        const val MECHANISM_PROPERTY = 0
        const val MECHANISM_PAGE = 1
        const val MECHANISM_APP = 2
        const val MECHANISM_ALWAYS = 3

        const val TEXT_EXACT = 0
        const val TEXT_CONTAINS = 1
        const val TEXT_REGEX = 2

        // 1.8.0 默认权重：与 1.7.9 evaluate() 里的硬编码分值逐项对齐
        const val DEFAULT_WEIGHT_ID = 4
        const val DEFAULT_WEIGHT_TEXT = 4
        const val DEFAULT_WEIGHT_CLASS = 2
        const val DEFAULT_WEIGHT_DESC = 3
        const val DEFAULT_WEIGHT_GEOMETRY = 2
    }
}
