/*
 * 闪净 —— 基于 gkd-kit/gkd 修改 (GPL-3.0-only)
 *
 * 「点一下要跳过的按钮」这种创建方式的跨平台入口。
 *
 * 手机端会先挂一个可拖动的小圆钮，用户切到目标应用、停在广告页，
 * 点小圆钮进入全屏框选，点中按钮就自动生成规则 —— 全程不用填任何字段。
 * 桌面端没有无障碍树，直接返回不可用原因。
 *
 * 返回值：null 表示已启动；否则是给用户看的原因（无障碍没开、读不到界面等）。
 */
package li.gkd.app.sjrule

expect fun startFingerRulePicker(): String?

/** 失效规则重选修复：采到的新规则覆盖 [spec]，而不是新建一条。 */
expect fun startFingerRuleReplace(spec: SjRuleSpec): String?

/**
 * 任务组步骤抓取：采到的规则不落库到单条列表，而是通过 [onSpec] 回调交给调用方
 * （组编辑器）填进一个步骤。无组编辑器在等时返回原因串。
 */
expect fun startFingerRuleCapture(onSpec: (SjRuleSpec) -> Unit): String?
