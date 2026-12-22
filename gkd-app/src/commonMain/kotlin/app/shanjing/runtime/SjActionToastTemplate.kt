/*
 * 闪净 —— 自有动作提示模板（脱离上游 li.gkd.app.ui.util.ActionToastTemplate）
 *
 * 纯字符串替换工具，无上游依赖。上游 AndroidToastUtils 仍使用原版，
 * 闪净自有的词捕引擎（KeywordSkipEngine）切到此处，两者并存互不冲突。
 */
package app.shanjing.runtime

object SjActionToastTemplate {
    fun render(template: String, ruleName: String, groupName: String, count: Long): String =
        template
            .replace($$"${1}", ruleName)
            .replace($$"${2}", groupName)
            .replace($$"${3}", count.toString())
}
