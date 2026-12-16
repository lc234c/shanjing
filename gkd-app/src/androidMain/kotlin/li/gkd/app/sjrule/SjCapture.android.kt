/*
 * 闪净 —— 基于 gkd-kit/gkd 修改 (GPL-3.0-only)
 *
 * 抓取当前界面的候选按钮（Android 实现）。
 *
 * 读的是无障碍服务当前窗口根节点，不经过规则引擎 —— 抓取是"编辑工具"，
 * 不该被规则状态（已触发/冷却）影响。
 */
package li.gkd.app.sjrule

import android.graphics.Rect
import li.gkd.app.META
import li.gkd.app.matching.input.currentTopActivity
import li.gkd.app.service.A11yService

private const val MAX_CANDIDATES = 60

/** 太小的节点（1~2px 的分隔线）没有意义 */
private const val MIN_SIDE_PX = 8

/** 超过屏幕面积这个比例的，多半是整页容器，不是按钮 */
private const val MAX_AREA_RATIO = 40

actual suspend fun captureFingerCandidates(): List<SjCandidate> {
    val service = A11yService.instance ?: return emptyList()
    val root = runCatching { service.windowNodeInfo }.getOrNull() ?: return emptyList()
    val metrics = service.resources.displayMetrics
    val screenWidth = metrics.widthPixels.coerceAtLeast(1)
    val screenHeight = metrics.heightPixels.coerceAtLeast(1)
    val screenArea = screenWidth.toLong() * screenHeight
    val selfPackage = META.appId

    data class Entry(val candidate: SjCandidate, val area: Long)

    val found = mutableListOf<Entry>()
    val queue = ArrayDeque<Pair<android.view.accessibility.AccessibilityNodeInfo, Int>>()
    queue.addLast(root to 0)
    var visited = 0
    while (queue.isNotEmpty() && visited < SjMatcher.NODE_BUDGET) {
        val (node, depth) = queue.removeFirst()
        visited++
        runCatching {
            if (node.packageName?.toString() != selfPackage && node.isVisibleToUser) {
                val rect = Rect()
                node.getBoundsInScreen(rect)
                val area = rect.width().toLong() * rect.height()
                val text = node.text?.toString()?.trim()
                val desc = node.contentDescription?.toString()?.trim()
                val clickable = node.isClickable
                val meaningful =
                    rect.width() >= MIN_SIDE_PX &&
                        rect.height() >= MIN_SIDE_PX &&
                        area in 1..(screenArea * MAX_AREA_RATIO / 100) &&
                        (!text.isNullOrEmpty() || !desc.isNullOrEmpty() || clickable)
                if (meaningful) {
                    found +=
                        Entry(
                            SjCandidate(
                                className = node.className?.toString(),
                                text = text?.takeIf { it.isNotEmpty() },
                                resId = node.viewIdResourceName,
                                desc = desc?.takeIf { it.isNotEmpty() },
                                clickable = clickable,
                                longClickable = node.isLongClickable,
                                centerX = (rect.centerX() * 100 / screenWidth).coerceIn(0, 100),
                                centerY = (rect.centerY() * 100 / screenHeight).coerceIn(0, 100),
                                width = (rect.width() * 100 / screenWidth).coerceIn(0, 100),
                                height = (rect.height() * 100 / screenHeight).coerceIn(0, 100),
                                depth = depth,
                            ),
                            area,
                        )
                }
            }
            val count = node.childCount
            for (index in 0 until minOf(count, 32)) {
                runCatching { node.getChild(index) }?.getOrNull()?.let { queue.addLast(it to depth + 1) }
            }
        }
    }

    // 有文字的排前面（用户更容易认出来），其次面积小的（更像按钮）
    return found
        .sortedWith(
            compareByDescending<Entry> { it.candidate.text != null }
                .thenByDescending { it.candidate.clickable }
                .thenBy { it.area }
        )
        .map { it.candidate }
        .distinctBy { "${it.className}|${it.text}|${it.resId}|${it.centerX},${it.centerY}" }
        .take(MAX_CANDIDATES)
}

actual fun currentFingerForeground(): SjForeground? {
    val top = currentTopActivity
    if (top.appId.isEmpty()) return null
    return SjForeground(appId = top.appId, activityId = top.activityId)
}
