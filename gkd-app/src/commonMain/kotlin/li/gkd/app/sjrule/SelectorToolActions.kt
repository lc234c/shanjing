/*
 * 闪净 —— 基于 gkd-kit/gkd 修改 (GPL-3.0-only)
 *
 * 「规则编写助手」的平台能力入口。
 * 抓树与试运行都要读无障碍节点，只有 Android 有；桌面端返回不可用，由 UI 提示。
 */
package li.gkd.app.sjrule

/**
 * 一次选择器求值中「某一步条件」的诊断记录。
 *
 * 来自选择器引擎的 SelectorObserver，只记录真正求值过的条件：
 * 属性名 / 比较表达式、命中与否、实际值与目标值、以及归并后的中文原因。
 * 用于试运行时回答「为什么命中 / 为什么没命中 / 被哪个条件挡住」。
 */
data class MatchDiag(
    val expression: String,
    val matched: Boolean?,
    val left: String?,
    val right: String?,
    val operator: String?,
    /** kind 的中文说明，如「属性比较」「没有候选节点」「关系遍历耗尽」 */
    val kindLabel: String,
) {
    val oneLiner: String
        get() =
            buildString {
                append(if (matched == true) "✓ " else if (matched == false) "✗ " else "· ")
                if (expression.isNotBlank()) append(expression)
                if (!left.isNullOrBlank() || !right.isNullOrBlank()) {
                    append("（")
                    append(left ?: "")
                    if (!operator.isNullOrBlank()) append(" $operator ") else append(" ")
                    append(right ?: "")
                    append("）")
                }
                append(" · $kindLabel")
            }
}

/** 试运行的结果。命中数量 + 前几个命中节点 + 诊断明细。 */
sealed interface SelectorTestResult {
    data class Hit(
        val matched: List<PickedNode>,
        val total: Int,
        val diag: List<MatchDiag> = emptyList(),
    ) : SelectorTestResult

    data class Miss(
        val diag: List<MatchDiag> = emptyList(),
    ) : SelectorTestResult

    data class Error(
        val message: String,
    ) : SelectorTestResult

    data object NoService : SelectorTestResult
}

/** 抓取当前前台窗口的完整节点树（带层级）。无障碍服务不可用时返回空。 */
expect suspend fun captureNodeTree(): List<PickedNode>

/** 在当前界面跑一次选择器，返回命中情况。 */
expect suspend fun testSelectorOnScreen(source: String): SelectorTestResult
