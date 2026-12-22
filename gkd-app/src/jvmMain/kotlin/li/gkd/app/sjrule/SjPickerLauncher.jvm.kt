/*
 * 闪净 —— 基于 gkd-kit/gkd 修改 (GPL-3.0-only)
 *
 * 桌面端没有无障碍树，也没有悬浮窗，选控件不可用。
 */
package li.gkd.app.sjrule

actual fun startFingerRulePicker(): String? = "选控件只在手机端可用"

actual fun startFingerRuleReplace(spec: SjRuleSpec): String? = "选控件只在手机端可用"

actual fun startFingerRuleCapture(onSpec: (SjRuleSpec) -> Unit): String? = "选控件只在手机端可用"
