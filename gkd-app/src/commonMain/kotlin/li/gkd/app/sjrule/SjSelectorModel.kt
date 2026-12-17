/*
 * 闪净 —— 基于 gkd-kit/gkd 修改 (GPL-3.0-only)
 *
 * 「规则编写助手」的纯逻辑层：节点快照模型、节点→选择器生成、语法校验、场景模板。
 * 这里只依赖 gkd-selector 的公开 API（Selector.compile / tokenize），不碰平台代码，
 * 因此 commonMain / androidMain / jvmMain 全部共用同一套生成与校验规则。
 */
package li.gkd.app.sjrule

import li.gkd.selector.Selector
import li.gkd.selector.SelectorCompileResult
import li.gkd.selector.SelectorTypeResult
import li.gkd.selector.createDefaultSelectorTypeModel

/** 界面上一个节点的属性快照（与平台无关）。children 保留层级，供树形 UI 展开。 */
data class PickedNode(
    val depth: Int,
    val className: String?,
    val text: String?,
    val resId: String?,
    val desc: String?,
    val clickable: Boolean,
    val longClickable: Boolean,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val children: List<PickedNode> = emptyList(),
) {
    val label: String
        get() =
            when {
                !text.isNullOrBlank() -> text
                !desc.isNullOrBlank() -> desc
                !resId.isNullOrBlank() -> resId.substringAfterLast('/')
                else -> className?.substringAfterLast('.') ?: "节点"
            }

    val geometryLabel: String
        get() = "$left,$top · ${right - left}×${bottom - top}"
}

/** 选择器校验结果。OK 也可能带类型告警（语法对但属性写错）。 */
sealed interface SelectorCheck {
    data class Ok(
        val warning: String? = null,
    ) : SelectorCheck

    data class Error(
        val message: String,
        val index: Int?,
    ) : SelectorCheck
}

/** 用引擎自身的解析器做严格校验；语法合法性 + 属性/类型合法性两层都过才算干净。 */
fun checkSelector(source: String): SelectorCheck {
    if (source.isBlank()) return SelectorCheck.Error("选择器是空的", 0)
    val compiled =
        when (val result = Selector.compile(source)) {
            is SelectorCompileResult.Success -> result.value
            is SelectorCompileResult.Failure ->
                return SelectorCheck.Error(
                    result.error.message ?: "语法错误",
                    result.error.index,
                )
        }
    return when (val typed = compiled.validateType(createDefaultSelectorTypeModel())) {
        is SelectorTypeResult.Success -> SelectorCheck.Ok()
        is SelectorTypeResult.Failure ->
            // 类型错也能编译，但运行时认不出，按告警处理而不是判死。
            SelectorCheck.Ok(warning = typed.error.message ?: "属性可能有误")
    }
}

/** 选择器字符串字面量转义：GKD 用双引号包裹，内部引号与反斜杠要转义。 */
private fun quote(value: String): String =
    buildString {
        append('"')
        for (ch in value) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(ch)
            }
        }
        append('"')
    }

/**
 * 节点 → 选择器。策略：优先强标识，逐个降级，最后用几何兜底。
 * 生成的串力求"能唯一定位这个按钮"，而不是"能匹配一类按钮"——
 * 助手的产物是给人改的起点，宁可精确后再放宽。
 */
fun selectorForNode(node: PickedNode): String {
    val resId = node.resId?.takeIf { it.isNotBlank() }
    val text = node.text?.takeIf { it.isNotBlank() }?.trim()
    val desc = node.desc?.takeIf { it.isNotBlank() }?.trim()
    val name = node.className?.takeIf { it.isNotBlank() }

    // 1) 稳定 id 最强，单独用通常就够。
    if (!resId.isNullOrBlank()) return "[id=${quote(resId)}]"

    // 2) 按钮文字次之；带数字（倒计时）时用 ^= 只认前缀，避免数字变化就失配。
    if (!text.isNullOrBlank()) {
        val digitIndex = text.indexOfFirst { it.isDigit() }
        val prefix = if (digitIndex > 0) text.substring(0, digitIndex).trim() else text
        return if (prefix.length >= 2 && prefix.length < text.length) {
            "[text^=${quote(prefix)}][clickable=true]"
        } else {
            "[text=${quote(text)}]"
        }
    }

    // 3) 描述。
    if (!desc.isNullOrBlank()) return "[desc=${quote(desc)}]"

    // 4) 类名 + 可点，最后用尺寸/深度收窄，避免一把抓一片。
    val parts = mutableListOf<String>()
    if (!name.isNullOrBlank()) parts += "[name=${quote(name)}]"
    if (node.clickable) parts += "[clickable=true]"
    val width = node.right - node.left
    val height = node.bottom - node.top
    if (width in 1..240) parts += "[width<=$width]"
    if (height in 1..160) parts += "[height<=$height]"
    if (parts.isEmpty()) parts += "[index=0]"
    return parts.joinToString("")
}

private val BOOL_PROPS =
    setOf("clickable", "longClickable", "focusable", "checkable", "checked", "editable", "visibleToUser")
private val INT_PROPS =
    setOf("left", "top", "right", "bottom", "width", "height", "childCount", "index", "depth")

/** 拼装器的一条条件：属性 + 运算符 + 值。 */
data class BuilderClause(
    val property: String = "text",
    val operator: String = "=",
    val value: String = "",
    val enabled: Boolean = true,
) {
    /** 值是否足以渲染成一条有效条件（布尔/整数有默认合法值，字符串必须填）。 */
    val isRenderable: Boolean
        get() = enabled && (property in BOOL_PROPS || property in INT_PROPS || value.isNotBlank())

    fun render(): String =
        when (property) {
            in BOOL_PROPS -> "[$property=${if (value == "false") "false" else "true"}]"
            in INT_PROPS -> "[$property=${value.toIntOrNull() ?: 0}]"
            else -> "[$property$operator${quote(value)}]"
        }
}

/** 拼装器把多条条件按顺序拼成一个 unit selector（同一节点上的条件串联）。 */
fun buildSelector(clauses: List<BuilderClause>): String =
    clauses.filter { it.isRenderable }.joinToString("") { it.render() }

// —— 场景模板 ——

data class SelectorTemplate(
    val id: String,
    val icon: String,
    val title: String,
    val subtitle: String,
    val words: String,
    val exclude: String = "广告设置,隐私,权限",
)

val selectorTemplates =
    listOf(
        SelectorTemplate("splash", "⏱", "开屏跳过", "进应用头几秒 · 最常见", "跳过,跳過,略過,关闭广告,skip"),
        SelectorTemplate("popup", "⊠", "弹窗关闭", "更新 / 活动弹窗", "关闭,知道了,稍后,取消,×"),
        SelectorTemplate("update", "⬆", "更新提示", "跳过版本更新引导", "暂不更新,稍后,下次再说,取消"),
        SelectorTemplate("teen", "🔞", "青少年守护", "关闭时长提醒", "我知道了,关闭,继续浏览"),
        SelectorTemplate("vip", "👑", "会员引导", "跳过开通会员页", "关闭,暂不开通,以后再说"),
    )

/** 模板填空 → 一段可直接阅读/复制的选择器清单（matches + excludeMatches 的语义）。 */
fun buildTemplateText(
    template: SelectorTemplate,
    customWords: String,
    customExclude: String,
): String {
    val words =
        (template.words.split(",") + customWords.split(","))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
    val excludes =
        customExclude.split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
    val sb = StringBuilder()
    sb.appendLine("# ${template.title} · 由规则编写助手生成")
    sb.appendLine("# 匹配（命中任一即可）")
    words.forEach { word ->
        sb.appendLine("[text^=${quote(word)}][clickable=true]")
    }
    if (excludes.isNotEmpty()) {
        sb.appendLine("# 排除（命中则跳过）")
        excludes.forEach { word ->
            sb.appendLine("[text*=${quote(word)}]")
        }
    }
    return sb.toString().trimEnd()
}
