/*
 * 闪净 —— 基于 gkd-kit/gkd 修改 (GPL-3.0-only)
 *
 * 规则的「识别强度」评级。
 *
 * 自定义规则的本质是「靠什么认出那个按钮」。认出它的证据越独特，规则越耐用：
 *
 *   文字「跳过」 / id tv_skip   → 强：App 改版、换分辨率都还在
 *   内容描述 / 可点标记          → 中：能认，但容易和邻居混淆，要靠位置兜底
 *   只剩类名 + 坐标              → 弱：换台手机就可能失效
 *
 * 采集、列表、编辑三处都显示同一个评级，用户第一次能看懂"为什么这条规则会失效"。
 * 放在 commonMain，androidMain 的采集层和 Compose 页面共用一套判定，不会两边说法不一。
 */
package li.gkd.app.sjrule

enum class SjQuality {
    Strong,
    Medium,
    Weak,
}

val SjQuality.shortTitle: String
    get() =
        when (this) {
            SjQuality.Strong -> "稳"
            SjQuality.Medium -> "一般"
            SjQuality.Weak -> "弱"
        }

/** 一句话解释：这个评级意味着什么 */
val SjQuality.explain: String
    get() =
        when (this) {
            SjQuality.Strong -> "有文字或 id 当身份，App 改版后大概率还能认出来。"
            SjQuality.Medium -> "只有描述或可点标记，主要靠位置辅助，改版可能要重选。"
            SjQuality.Weak -> "只有类名和位置，换手机或 App 改版就会失效。"
        }

/** 给用户的处置建议，弱规则时用 */
val SjQuality.advice: String
    get() =
        when (this) {
            SjQuality.Strong -> ""
            SjQuality.Medium -> "能用。如果以后发现不生效了，回来重新选一次即可。"
            SjQuality.Weak -> "建议点「换成外层」，看看包住它的那层有没有文字或 id；都没有就换个按钮重选。"
        }

/**
 * 按证据算强度。
 *
 * [text] 超过 16 字不当作身份 —— 那多半是一段正文，不是按钮上的字。
 * 传 null 的 [clickable] 表示"不关心"，只有明确 true 才加一档。
 */
fun qualityOf(
    text: String?,
    desc: String?,
    resId: String?,
    clickable: Boolean?,
): SjQuality {
    val hasText = !text.isNullOrBlank() && text.length <= 16
    val hasDesc = !desc.isNullOrBlank() && desc.length <= 16
    val hasId = !resId.isNullOrBlank()
    return when {
        hasText || hasId -> SjQuality.Strong
        hasDesc || clickable == true -> SjQuality.Medium
        else -> SjQuality.Weak
    }
}

/** 已保存规则的强度 */
val SjRuleSpec.quality: SjQuality
    get() = qualityOf(text, contentDescription, resId, clickable)
