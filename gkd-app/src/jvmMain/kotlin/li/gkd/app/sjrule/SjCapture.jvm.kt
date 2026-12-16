/*
 * 闪净 —— 基于 gkd-kit/gkd 修改 (GPL-3.0-only)
 *
 * 桌面端没有无障碍树，抓取恒为空；编辑页会提示"该功能仅在手机端可用"。
 */
package li.gkd.app.sjrule

actual suspend fun captureFingerCandidates(): List<SjCandidate> = emptyList()

actual fun currentFingerForeground(): SjForeground? = null
