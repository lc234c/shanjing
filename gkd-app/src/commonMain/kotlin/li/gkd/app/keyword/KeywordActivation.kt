/*
 * 闪净 —— 基于 gkd-kit/gkd 修改 (GPL-3.0-only)
 *
 * 激活码校验 —— 已移除。
 *
 * 原实现是一道本地开关：填对 4 位码才启用内置词表。现在直接放行，
 * 保留 `activated()` 这个入口只是为了不改动调用点（设置页、订阅卡片、
 * 关键词引擎各有一处判断），行为统一为「始终已激活」。
 *
 * 输入框里残留的历史值不再参与判断，也不会被清除，避免老用户升级后
 * 设置被悄悄改写。
 */
package li.gkd.app.keyword

object KeywordActivation {
    /** 始终返回 true：激活码机制已移除，功能开箱可用。 */
    fun activated(text: String?): Boolean = true
}
