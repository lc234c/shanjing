/*
 * 闪净 —— 基于 gkd-kit/gkd 修改 (GPL-3.0-only)
 *
 * 叮小跳式匹配器。
 *
 * 和 selector 的根本区别：这里没有「表达式必须整体成立」这回事。
 * 一条规则里的指纹字段是**并列的证据**，命中得越多越可信，但只要有
 * 「强身份证据」就成立 —— 因为开屏广告每次发版都可能换掉 id、换掉
 * clickable、挪几个像素，唯独那两个字（跳过 / 关闭）和它所在的Activity
 * 是稳定的。
 *
 * 证据分级：
 *   强身份  resId 相等 / 文字精确相等 / (className 相等 且 描述相等)
 *   弱身份  文字包含、文字正则、className 相等、描述相等
 *   参考    clickable / longClickable 相等 —— 只加分，从不否决
 *   几何    中心点与宽高的屏幕百分比，容差 X±15% Y±5% 尺寸±5%
 *
 * 判定：
 *   · 没有任何身份字段（纯坐标规则）→ 几何必须合格
 *   · 有身份字段 → 至少要命中一个身份字段
 *   · 弱身份 + 几何超差 → 否决（className 太泛，几何是唯一约束）
 *   · 强身份 + 几何超差 → 通过，但 trace 里记一笔 warning
 *
 * 这套判定的每一条分支都会写进 [SjMatch.trace]，出问题时能直接看出
 * "是没找到节点"还是"找到了但被几何否决"。
 */
package li.gkd.app.sjrule

import li.gkd.selector.NodeAdapter

/** 屏幕尺寸（像素）。几何字段都是相对它换算的。 */
data class SjScreen(val width: Int, val height: Int)

data class SjBounds(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int
        get() = (right - left).coerceAtLeast(0)

    val height: Int
        get() = (bottom - top).coerceAtLeast(0)

    val centerX: Int
        get() = (left + right) / 2

    val centerY: Int
        get() = (top + bottom) / 2

    val area: Long
        get() = width.toLong() * height.toLong()

    val isEmpty: Boolean
        get() = width <= 0 || height <= 0
}

enum class SjStrength {
    /** 只有几何证据 */
    NONE,

    /** 文字包含 / className / 描述一类，单独不足以定位 */
    WEAK,

    /** resId 相等、文字精确相等、类名+描述同时相等 */
    STRONG,
}

/**
 * 命中结果。
 *
 * [node] 是**用于点击**的节点（可能已升级为可点击祖先），
 * [anchor] 是**真正匹配上**的那个节点（几何校验用它）。
 */
data class SjMatch<N : Any>(
    val node: N,
    val anchor: N,
    val strength: SjStrength,
    val score: Int,
    val trace: String,
)

object SjMatcher {
    /** 一次匹配最多看多少个节点。开屏页通常几十个节点，600 足够，且能兜住异常巨大的页面 */
    const val NODE_BUDGET = 600

    /** 中心点 X 的容差（屏幕宽度百分比）。横向布局差异大，给得宽 */
    const val TOLERANCE_X = 15

    /** 中心点 Y 的容差（屏幕高度百分比）。状态栏/导航栏会让整页上下平移，不能太紧 */
    const val TOLERANCE_Y = 5

    /** 宽高的容差（屏幕对应边百分比） */
    const val TOLERANCE_SIZE = 5

    /** 点击目标最多向上找几层可点击祖先 */
    private const val MAX_ANCESTOR_UPGRADE = 3

    // ------------------------------------------------------------------ 属性读取

    private fun NodeAdapter<*>.str(node: Any, name: String): String? =
        (getAttr(node, name) as? CharSequence)?.toString()?.takeIf { it.isNotEmpty() }

    private fun NodeAdapter<*>.bool(node: Any, name: String): Boolean? =
        getAttr(node, name) as? Boolean

    private fun NodeAdapter<*>.int(node: Any, name: String): Int? = getAttr(node, name) as? Int

    private fun NodeAdapter<*>.bounds(node: Any): SjBounds? {
        val left = int(node, "left") ?: return null
        val top = int(node, "top") ?: return null
        val right = int(node, "right") ?: return null
        val bottom = int(node, "bottom") ?: return null
        return SjBounds(left, top, right, bottom)
    }

    /**
     * 在当前窗口树里找最合适的目标。
     *
     * [onMiss] 在没找到时回调一次，内容是"最接近的候选为什么被否决"，
     * 用于规则调试；不传就不产生任何字符串开销。
     */
    fun <N : Any> find(
        spec: SjRuleSpec,
        root: N,
        adapter: NodeAdapter<N>,
        screen: SjScreen,
        onMiss: ((String) -> Unit)? = null,
    ): SjMatch<N>? {
        val regex =
            if (spec.textType == SjRuleSpec.TEXT_REGEX && !spec.text.isNullOrEmpty()) {
                runCatching { Regex(spec.text) }.getOrNull()
            } else null
        if (spec.textType == SjRuleSpec.TEXT_REGEX && regex == null) {
            onMiss?.invoke("正则无法编译：${spec.text}")
            return null
        }

        var best: SjMatch<N>? = null
        var bestScore = Int.MIN_VALUE
        var bestRejected: Pair<Int, String>? = null
        var visited = 0

        fun consider(node: N) {
            if (visited >= NODE_BUDGET) return
            visited++
            val evaluated = evaluate(spec, node, adapter, screen, regex)
            if (evaluated.passed) {
                val score = evaluated.score
                val current = best
                // 同分取面积更小的：跳过按钮通常很小，大容器点中心会落到主体上
                if (score > bestScore ||
                    (score == bestScore && current != null && areaOf(adapter, node) < areaOf(adapter, current.anchor))
                ) {
                    bestScore = score
                    best =
                        SjMatch(
                            node = upgradeToClickable(node, adapter) ?: node,
                            anchor = node,
                            strength = evaluated.strength,
                            score = score,
                            trace = evaluated.trace,
                        )
                }
            } else {
                val rejected = bestRejected
                if (rejected == null || evaluated.score > rejected.first) {
                    bestRejected = evaluated.score to evaluated.trace
                }
            }
        }

        consider(root)
        for (node in adapter.getDescendants(root)) {
            if (visited >= NODE_BUDGET) break
            consider(node)
        }

        if (best == null) {
            onMiss?.invoke(
                "扫描 $visited 个节点，无合格目标" +
                    (bestRejected?.let { "；最接近：${it.second}" } ?: "")
            )
        }
        return best
    }

    private fun <N : Any> areaOf(adapter: NodeAdapter<N>, node: N): Long =
        adapter.bounds(node)?.area ?: Long.MAX_VALUE

    // ------------------------------------------------------------------ 单节点评分

    private class Evaluation(
        val passed: Boolean,
        val score: Int,
        val strength: SjStrength,
        val trace: String,
    )

    private fun <N : Any> evaluate(
        spec: SjRuleSpec,
        node: N,
        adapter: NodeAdapter<N>,
        screen: SjScreen,
        regex: Regex?,
    ): Evaluation {
        if (adapter.bool(node, "visibleToUser") == false) {
            return Evaluation(false, -1, SjStrength.NONE, "不可见")
        }
        val evidence = StringBuilder()
        var score = 0
        var identityHits = 0
        var strongHits = 0

        // ---- resId：布局里最稳的标识，权重最高
        if (!spec.resId.isNullOrEmpty()) {
            val id = adapter.str(node, "id")
            if (id != null && id == spec.resId) {
                score += 4
                identityHits++
                strongHits++
                evidence.append("id✓ ")
            }
        }
        // ---- text：按 textType 三种比法
        if (!spec.text.isNullOrEmpty()) {
            val text = adapter.str(node, "text")
            val hit =
                when (spec.textType) {
                    SjRuleSpec.TEXT_CONTAINS -> text?.contains(spec.text) == true
                    SjRuleSpec.TEXT_REGEX -> text != null && regex?.containsMatchIn(text) == true
                    else -> text == spec.text
                }
            if (hit) {
                val exact = spec.textType == SjRuleSpec.TEXT_EXACT
                score += if (exact) 4 else 3
                identityHits++
                if (exact) strongHits++
                evidence.append(if (exact) "text✓ " else "text~✓ ")
            }
        }
        // ---- className：泛化程度高，只算弱证据
        if (!spec.className.isNullOrEmpty()) {
            if (adapter.getName(node) == spec.className) {
                score += 2
                identityHits++
                evidence.append("class✓ ")
            }
        }
        // ---- contentDescription：异步广告的按钮常常只有描述没有文字
        if (!spec.contentDescription.isNullOrEmpty()) {
            val desc = adapter.str(node, "desc")
            when {
                desc == spec.contentDescription -> {
                    score += 3
                    identityHits++
                    evidence.append("desc✓ ")
                    // 类名 + 描述同时相等，视为强身份
                    if (!spec.className.isNullOrEmpty() && adapter.getName(node) == spec.className) {
                        strongHits++
                    }
                }
                desc?.contains(spec.contentDescription) == true -> {
                    score += 2
                    identityHits++
                    evidence.append("desc~✓ ")
                }
            }
        }
        // ---- clickable / longClickable：只加分。广告 SDK 常把可点性挂在父节点上，
        //      用它们否决会把一大半本来能跳的规则判死
        if (spec.clickable != null && adapter.bool(node, "clickable") == spec.clickable) {
            score += 1
            evidence.append("clickable= ")
        }
        if (spec.longClickable != null && adapter.bool(node, "longClickable") == spec.longClickable) {
            score += 1
            evidence.append("long= ")
        }

        // ---- 几何
        val bounds = adapter.bounds(node)
        var geometryOk = true
        var geometryNote = ""
        if (spec.hasGeometry) {
            if (bounds == null || bounds.isEmpty) {
                geometryOk = false
                geometryNote = "无边界"
            } else {
                val problems = mutableListOf<String>()
                if (spec.centerX != null) {
                    val expected = screen.width * spec.centerX / 100
                    val tolerance = screen.width * TOLERANCE_X / 100
                    if (kotlin.math.abs(bounds.centerX - expected) > tolerance) {
                        problems += "X ${pct(bounds.centerX, screen.width)}%≠${spec.centerX}%"
                    }
                }
                if (spec.centerY != null) {
                    val expected = screen.height * spec.centerY / 100
                    val tolerance = screen.height * TOLERANCE_Y / 100
                    if (kotlin.math.abs(bounds.centerY - expected) > tolerance) {
                        problems += "Y ${pct(bounds.centerY, screen.height)}%≠${spec.centerY}%"
                    }
                }
                if (spec.width != null) {
                    val expected = screen.width * spec.width / 100
                    val tolerance = screen.width * TOLERANCE_SIZE / 100
                    if (kotlin.math.abs(bounds.width - expected) > tolerance) {
                        problems += "宽 ${pct(bounds.width, screen.width)}%≠${spec.width}%"
                    }
                }
                if (spec.height != null) {
                    val expected = screen.height * spec.height / 100
                    val tolerance = screen.height * TOLERANCE_SIZE / 100
                    if (kotlin.math.abs(bounds.height - expected) > tolerance) {
                        problems += "高 ${pct(bounds.height, screen.height)}%≠${spec.height}%"
                    }
                }
                if (problems.isNotEmpty()) {
                    geometryOk = false
                    geometryNote = problems.joinToString(",")
                }
            }
            if (geometryOk) {
                score += 2
                evidence.append("geo✓ ")
            }
        }

        val strength =
            when {
                strongHits > 0 -> SjStrength.STRONG
                identityHits > 0 -> SjStrength.WEAK
                else -> SjStrength.NONE
            }
        val label = "score=$score ${strength.name.lowercase()} [$evidence]"
        val geometryText = if (spec.hasGeometry) (if (geometryOk) "geo=ok" else "geo=$geometryNote") else "geo=-"

        // ---- 判定
        if (spec.isGeometryOnly) {
            return if (geometryOk) {
                Evaluation(true, score, SjStrength.NONE, "$label $geometryText")
            } else {
                Evaluation(false, score, SjStrength.NONE, "纯坐标规则几何不符：$geometryNote")
            }
        }
        if (identityHits == 0) {
            return Evaluation(false, -2, SjStrength.NONE, "无身份证据")
        }
        if (!geometryOk) {
            return if (strength == SjStrength.STRONG) {
                // 强身份兜底：几何只作警告。发版改布局是常态，文字/id 才是硬证据
                Evaluation(true, score, strength, "$label $geometryText(warn)")
            } else {
                Evaluation(false, score, strength, "$label $geometryText(reject)")
            }
        }
        return Evaluation(true, score, strength, "$label $geometryText")
    }

    private fun pct(value: Int, total: Int): Int =
        if (total <= 0) 0 else (value * 100f / total).toInt()

    // ------------------------------------------------------------------ 点击目标升级

    /**
     * 命中节点不可点击时，向上找一个可点击祖先。
     *
     * 开屏广告的「跳过」十有八九是 TextView，真正挂点击事件的是外层 FrameLayout；
     * 直接对 TextView 调 ACTION_CLICK 是无效的。这里最多向上 3 层，并且要求祖先
     * 的边界包含命中节点 —— 避免爬到一个整屏的根容器上。
     */
    private fun <N : Any> upgradeToClickable(node: N, adapter: NodeAdapter<N>): N? {
        if (adapter.bool(node, "clickable") == true) return node
        val anchorBounds = adapter.bounds(node) ?: return null
        var current = node
        repeat(MAX_ANCESTOR_UPGRADE) {
            val parent = adapter.getParent(current) ?: return null
            val parentBounds = adapter.bounds(parent)
            val contains =
                parentBounds != null &&
                    !parentBounds.isEmpty &&
                    parentBounds.left <= anchorBounds.left &&
                    parentBounds.top <= anchorBounds.top &&
                    parentBounds.right >= anchorBounds.right &&
                    parentBounds.bottom >= anchorBounds.bottom
            if (adapter.bool(parent, "clickable") == true && contains) return parent
            current = parent
        }
        return null
    }
}
