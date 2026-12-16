/*
 * 闪净 —— 基于 gkd-kit/gkd 修改 (GPL-3.0-only)
 *
 * 「从当前界面抓取」的数据形状与平台入口。
 *
 * 叮小跳最省事的一点就是不用用户自己敲类名和坐标：打开目标应用、停在广告页，
 * 点一下「抓取」，工具把当前窗口里像按钮的节点列出来，用户挑一个就行。
 *
 * 这里只定义形状，真正读无障碍树在 androidMain 的 actual 里；
 * 桌面端返回空列表（没有无障碍树可读）。
 */
package li.gkd.app.sjrule

/** 候选按钮。几何值已经是屏幕百分比，直接能填进 [SjRuleSpec]。 */
data class SjCandidate(
    val className: String?,
    val text: String?,
    val resId: String?,
    val desc: String?,
    val clickable: Boolean,
    val longClickable: Boolean,
    val centerX: Int,
    val centerY: Int,
    val width: Int,
    val height: Int,
    val depth: Int,
) {
    /** 列表里显示的文字 */
    val label: String
        get() =
            when {
                !text.isNullOrBlank() -> text
                !desc.isNullOrBlank() -> desc
                !resId.isNullOrBlank() -> resId.substringAfterLast('/')
                else -> className?.substringAfterLast('.') ?: "节点"
            }

    /** 点选后回填的规则骨架：指纹取全，几何取实际值 */
    fun toSpec(packageName: String, activityName: String?): SjRuleSpec =
        SjRuleSpec(
            packageName = packageName,
            activityName = activityName,
            className = className,
            text = text,
            resId = resId,
            contentDescription = desc,
            clickable = if (clickable) true else null,
            longClickable = if (longClickable) true else null,
            centerX = centerX,
            centerY = centerY,
            width = width,
            height = height,
        )
}

/**
 * 读取当前前台窗口里的候选节点。
 *
 * 实现约定：按「像按钮」排序（小面积 + 有文字优先），最多 60 条；
 * 没有无障碍服务时返回空列表，由页面提示用户先开启服务。
 */
expect suspend fun captureFingerCandidates(): List<SjCandidate>

/** 当前前台的应用信息，抓取后自动填归属 */
data class SjForeground(val appId: String, val activityId: String?)

expect fun currentFingerForeground(): SjForeground?
