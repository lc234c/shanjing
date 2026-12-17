/*
 * 闪净 —— 基于 gkd-kit/gkd 修改 (GPL-3.0-only)
 *
 * 桌面端没有无障碍树，规则编写助手的抓树与试运行在此返回不可用。
 */
package li.gkd.app.sjrule

actual suspend fun captureNodeTree(): List<PickedNode> = emptyList()

actual suspend fun testSelectorOnScreen(source: String): SelectorTestResult =
    SelectorTestResult.Error("桌面端没有无障碍界面，请在手机上使用试运行")

actual fun startSelectorToolBubble(readyHint: String, action: ToolBubbleAction): String? =
    "悬浮球抓取只在手机端可用"
