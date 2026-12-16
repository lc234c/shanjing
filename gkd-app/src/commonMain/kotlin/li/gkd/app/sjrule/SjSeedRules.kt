/*
 * 闪净 —— 基于 gkd-kit/gkd 修改 (GPL-3.0-only)
 *
 * 示例规则（模板）。
 *
 * 三条覆盖了这套规则最常见的三种写法。故意用 com.example.app 这种不存在的
 * 包名、并且默认停用：它们只是"填空的骨架"，不改包名永远不会命中任何页面，
 * 不会给用户制造莫名其妙的误触。
 *
 * 真正的规则从两条路来：抓取当前界面的按钮，或者从旧版叮小跳导出的
 * JSON 直接导入（字段一一对应，见 SjRuleStore.parseJson）。
 */
package li.gkd.app.sjrule

object SjSeedRules {
    /** 占位包名：不会命中任何已安装应用 */
    const val PLACEHOLDER_PACKAGE = "com.example.app"

    val templates: List<Pair<String, SjRuleSpec>> =
        listOf(
            "按文字找按钮" to
                SjRuleSpec(
                    packageName = PLACEHOLDER_PACKAGE,
                    text = "跳过",
                    textType = SjRuleSpec.TEXT_EXACT,
                    doType = SjRuleSpec.DO_CLICK,
                    mechanismType = SjRuleSpec.MECHANISM_PAGE,
                    status = false,
                    remark = "示例：文字完全等于「跳过」就点",
                ),
            "按 id 找按钮" to
                SjRuleSpec(
                    packageName = PLACEHOLDER_PACKAGE,
                    resId = "com.example.app:id/skip",
                    doType = SjRuleSpec.DO_CLICK,
                    mechanismType = SjRuleSpec.MECHANISM_APP,
                    status = false,
                    remark = "示例：id 命中即点，整个应用只点一次",
                ),
            "按坐标点一下" to
                SjRuleSpec(
                    packageName = PLACEHOLDER_PACKAGE,
                    centerX = 88,
                    centerY = 6,
                    doType = SjRuleSpec.DO_CLICK_POSITION,
                    mechanismType = SjRuleSpec.MECHANISM_ALWAYS,
                    status = false,
                    remark = "示例：右上角固定位置，每次进页面都点",
                ),
        )
}
