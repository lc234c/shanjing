/*
 * 闪净 —— 基于 gkd-kit/gkd 修改 (GPL-3.0-only)
 *
 * 明鉴引擎（Mingjian）—— 闪净一指的匹配内核。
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

// 一指匹配只依赖自有节点读取接口，不再 import gkd-selector 的任何符号。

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

/** 单个维度的评分明细（可观测性：调试面板逐条展示）。 */
data class SjEvidenceLine(
    val label: String,
    val score: Int,
    val hit: Boolean,
)

/**
 * 一次匹配的完整明细（1.8.0 可观测性）。
 *
 * 每次调用 [SjMatcher.find] 都可产出一条，运行时收进环形缓冲供调试面板展示：
 * 命中与否、得分、门槛、各维度证据、否决原因、扫描节点数一目了然。
 */
data class SjMatchDetail(
    val ruleSummary: String,
    val packageName: String,
    val activityName: String?,
    val hit: Boolean,
    val score: Int,
    val threshold: Int,
    val strength: SjStrength,
    val scanned: Int,
    val evidence: List<SjEvidenceLine>,
    val reason: String,
    /** 1.8.0p：匹配来源通道，rule=单条指法，group=任务组步骤。 */
    val channel: String = "rule",
    /** 1.8.0p：任务组步骤序号（1 起）；单条指法为 0。 */
    val stepNo: Int = 0,
)

/** 单节点评估：在旧字段基础上补结构化明细，供可观测性使用。 */
private data class SjEval(
    val passed: Boolean,
    val score: Int,
    val strength: SjStrength,
    val trace: String,
    val evidence: List<SjEvidenceLine> = emptyList(),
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

    private fun SjNodeAdapter<*>.str(node: Any, name: String): String? =
        (getAttr(node, name) as? CharSequence)?.toString()?.takeIf { it.isNotEmpty() }

    private fun SjNodeAdapter<*>.bool(node: Any, name: String): Boolean? =
        getAttr(node, name) as? Boolean

    private fun SjNodeAdapter<*>.int(node: Any, name: String): Int? = getAttr(node, name) as? Int

    private fun SjNodeAdapter<*>.bounds(node: Any): SjBounds? {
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
    /**
     * 在当前窗口树里找最合适的目标。
     *
     * [onMiss] 在没找到时回调一次，内容是"最接近的候选为什么被否决"，
     * 用于规则调试；不传就不产生任何字符串开销。
     *
     * [onDetail] 1.8.0 可观测性：每次匹配都回调一条结构化明细（命中/否决、得分、
     * 门槛、各维度证据、扫描节点数），运行时收进环形缓冲供调试面板展示。
     * 不传则零开销（不构建 evidence 明细）。
     *
     * [appId]/[activityName] 仅用于填充 [SjMatchDetail] 的归属字段，不影响匹配。
     */
    fun <N : Any> find(
        spec: SjRuleSpec,
        root: N,
        adapter: SjNodeAdapter<N>,
        screen: SjScreen,
        onMiss: ((String) -> Unit)? = null,
        onDetail: ((SjMatchDetail) -> Unit)? = null,
        appId: String = "",
        activityName: String? = null,
    ): SjMatch<N>? =
        findIn(
            spec = spec,
            nodes = collectNodes(root, adapter),
            adapter = adapter,
            screen = screen,
            onMiss = onMiss,
            onDetail = onDetail,
            appId = appId,
            activityName = activityName,
        )

    /**
     * 一次取树，供同一帧的多条规则共享，避免每条规则各做一次 600 节点的跨进程遍历。
     * 取树顺序（root + 深度优先后代）与预算 [NODE_BUDGET] 和原 [find] 完全一致。
     */
    fun <N : Any> collectNodes(root: N, adapter: SjNodeAdapter<N>): List<N> {
        val nodes = ArrayList<N>(NODE_BUDGET)
        nodes.add(root)
        for (node in adapter.getDescendants(root)) {
            if (nodes.size >= NODE_BUDGET) break
            nodes.add(node)
        }
        return nodes
    }

    /**
     * 在已取好的节点表里匹配，语义与 [find] 逐项等价。
     * 命中时取面积最小的同分节点；[onDetail] / [onMiss] 的触发条件也不变。
     */
    fun <N : Any> findIn(
        spec: SjRuleSpec,
        nodes: List<N>,
        adapter: SjNodeAdapter<N>,
        screen: SjScreen,
        onMiss: ((String) -> Unit)? = null,
        onDetail: ((SjMatchDetail) -> Unit)? = null,
        appId: String = "",
        activityName: String? = null,
    ): SjMatch<N>? {
        val regex =
            if (spec.textType == SjRuleSpec.TEXT_REGEX && !spec.text.isNullOrEmpty()) {
                runCatching { Regex(spec.text) }.getOrNull()
            } else null
        if (spec.textType == SjRuleSpec.TEXT_REGEX && regex == null) {
            val reason = "正则无法编译：${spec.text}"
            onMiss?.invoke(reason)
            onDetail?.invoke(
                SjMatchDetail(
                    spec.summary(), appId, activityName, false, 0, spec.effMinScore,
                    SjStrength.NONE, 0, emptyList(), reason,
                )
            )
            return null
        }

        var best: SjMatch<N>? = null
        var bestScore = Int.MIN_VALUE
        var bestRejected: Pair<Int, String>? = null
        var bestEvidence: List<SjEvidenceLine> = emptyList()
        var bestStrength = SjStrength.NONE
        var visited = 0
        var candidateHits = 0

        fun consider(node: N) {
            if (visited >= NODE_BUDGET) return
            // 候选剪枝：不可见节点直接跳过，不进入逐维度评分（省开销，语义不变）
            if (adapter.bool(node, "visibleToUser") == false) return
            visited++
            val evaluated = evaluate(spec, node, adapter, screen, regex)
            if (evaluated.passed) {
                candidateHits++
                val score = evaluated.score
                val current = best
                // 同分取面积更小的：跳过按钮通常很小，大容器点中心会落到主体上
                if (score > bestScore ||
                    (score == bestScore && current != null && areaOf(adapter, node) < areaOf(adapter, current.anchor))
                ) {
                    bestScore = score
                    bestStrength = evaluated.strength
                    bestEvidence = evaluated.evidence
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
                    bestEvidence = evaluated.evidence
                    bestStrength = evaluated.strength
                }
            }
        }

        for (node in nodes) {
            if (visited >= NODE_BUDGET) break
            consider(node)
        }

        val hit = best != null
        val reason =
            if (hit) {
                "命中 score=$bestScore ${bestStrength.name.lowercase()}"
            } else {
                "扫描 $visited 个节点，无合格目标" +
                    (bestRejected?.let { "；最接近：${it.second}" } ?: "")
            }
        if (!hit) onMiss?.invoke(reason)
        onDetail?.invoke(
            SjMatchDetail(
                spec.summary(), appId, activityName, hit,
                if (hit) bestScore else (bestRejected?.first ?: 0),
                spec.effMinScore, bestStrength, visited, bestEvidence, reason,
            )
        )
        return best
    }

    private fun <N : Any> areaOf(adapter: SjNodeAdapter<N>, node: N): Long =
        adapter.bounds(node)?.area ?: Long.MAX_VALUE

    // ------------------------------------------------------------------ 单节点评分

    private fun <N : Any> evaluate(
        spec: SjRuleSpec,
        node: N,
        adapter: SjNodeAdapter<N>,
        screen: SjScreen,
        regex: Regex?,
    ): SjEval {
        if (adapter.bool(node, "visibleToUser") == false) {
            return SjEval(false, -1, SjStrength.NONE, "不可见")
        }
        val evidence = StringBuilder()
        val lines = mutableListOf<SjEvidenceLine>()
        var score = 0
        var identityHits = 0
        var strongHits = 0

        fun add(label: String, points: Int, hit: Boolean = true) {
            if (hit) {
                score += points
                evidence.append("$label✓ ")
            }
            lines += SjEvidenceLine(label, if (hit) points else 0, hit)
        }

        // ---- 负向证据：命中任一排除项直接否决（1.8.0 P0-3）
        //      用「包含」比法，只要排除词出现在文字/id/描述里就否决。
        val nodeText = adapter.str(node, "text")
        val nodeId = adapter.str(node, "id")
        val nodeDesc = adapter.str(node, "desc")
        val negativeHit = buildString {
            if (!spec.excludeText.isNullOrEmpty() && nodeText?.contains(spec.excludeText) == true) {
                append("排除文字「${spec.excludeText}」 ")
            }
            if (!spec.excludeId.isNullOrEmpty() && nodeId?.contains(spec.excludeId, ignoreCase = true) == true) {
                append("排除id「${spec.excludeId}」 ")
            }
            if (!spec.excludeDesc.isNullOrEmpty() && nodeDesc?.contains(spec.excludeDesc) == true) {
                append("排除描述「${spec.excludeDesc}」 ")
            }
        }
        if (negativeHit.isNotEmpty()) {
            lines += SjEvidenceLine("负向证据", -99, true)
            return SjEval(false, -99, SjStrength.NONE, "负向否决：$negativeHit", lines)
        }

        // ---- resId：布局里最稳的标识，权重最高
        if (!spec.resId.isNullOrEmpty()) {
            val id = nodeId
            if (id != null && id == spec.resId) {
                add("id", spec.effWeightId)
                identityHits++
                strongHits++
            }
        }
        // ---- text：按 textType 三种比法
        if (!spec.text.isNullOrEmpty()) {
            val hit =
                when (spec.textType) {
                    SjRuleSpec.TEXT_CONTAINS -> nodeText?.contains(spec.text) == true
                    SjRuleSpec.TEXT_REGEX -> nodeText != null && regex?.containsMatchIn(nodeText) == true
                    else -> nodeText == spec.text
                }
            if (hit) {
                val exact = spec.textType == SjRuleSpec.TEXT_EXACT
                // 默认精确=4、包含=3；权重覆盖时统一按「精确=权重，包含=权重-1」
                val points = if (exact) spec.effWeightText else (spec.effWeightText - 1).coerceAtLeast(0)
                add(if (exact) "text" else "text~", points)
                identityHits++
                if (exact) strongHits++
            }
        }
        // ---- className：泛化程度高，只算弱证据
        if (!spec.className.isNullOrEmpty()) {
            if (adapter.getName(node) == spec.className) {
                add("class", spec.effWeightClass)
                identityHits++
            }
        }
        // ---- contentDescription：异步广告的按钮常常只有描述没有文字
        if (!spec.contentDescription.isNullOrEmpty()) {
            val desc = nodeDesc
            when {
                desc == spec.contentDescription -> {
                    add("desc", spec.effWeightDesc)
                    identityHits++
                    // 类名 + 描述同时相等，视为强身份
                    if (!spec.className.isNullOrEmpty() && adapter.getName(node) == spec.className) {
                        strongHits++
                    }
                }
                desc?.contains(spec.contentDescription) == true -> {
                    add("desc~", (spec.effWeightDesc - 1).coerceAtLeast(0))
                    identityHits++
                }
            }
        }
        // ---- clickable / longClickable：只加分。广告 SDK 常把可点性挂在父节点上，
        //      用它们否决会把一大半本来能跳的规则判死
        if (spec.clickable != null && adapter.bool(node, "clickable") == spec.clickable) {
            add("clickable", 1)
        }
        if (spec.longClickable != null && adapter.bool(node, "longClickable") == spec.longClickable) {
            add("long", 1)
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
                add("geo", spec.effWeightGeometry)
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
        fun decide(passed: Boolean, trace: String): SjEval =
            // 分数门槛（1.8.0 P1-5）：默认 0 不改变旧判定；>0 时得分必须达标
            if (passed && spec.effMinScore > 0 && score < spec.effMinScore) {
                SjEval(false, score, strength, "$trace score未达门槛${spec.effMinScore}", lines)
            } else {
                SjEval(passed, score, strength, trace, lines)
            }

        if (spec.isGeometryOnly) {
            return if (geometryOk) {
                decide(true, "$label $geometryText")
            } else {
                decide(false, "纯坐标规则几何不符：$geometryNote")
            }
        }
        if (identityHits == 0) {
            return SjEval(false, -2, SjStrength.NONE, "无身份证据", lines)
        }
        if (!geometryOk) {
            return if (strength == SjStrength.STRONG) {
                // 强身份兜底：几何只作警告。发版改布局是常态，文字/id 才是硬证据
                decide(true, "$label $geometryText(warn)")
            } else {
                decide(false, "$label $geometryText(reject)")
            }
        }
        return decide(true, "$label $geometryText")
    }

    /**
     * 1.8.2a M1：把像素相似度接进明鉴既有的强/弱身份分级。
     * ≥ 规则门槛（默认 0.85）为强身份；≥ 弱门槛（默认 0.60）为弱身份；否则 NONE。
     * 不新增引擎位，不改变节点树匹配的任何分支。
     */
    fun pixelStrength(score: Float, strong: Float, weak: Float): SjStrength =
        when {
            score >= strong -> SjStrength.STRONG
            score >= weak -> SjStrength.WEAK
            else -> SjStrength.NONE
        }

    /** 1.8.2a M1：生成视觉证据的匹配明细，沿用 SjMatchLog 的 trace 口径。 */
    fun pixelDetail(
        spec: SjRuleSpec,
        score: Float,
        strength: SjStrength,
        costMs: Long,
        reason: String,
        appId: String,
        activityName: String?,
        channel: String = "rule",
        stepNo: Int = 0,
    ): SjMatchDetail {
        val label =
            when (spec.pixelMode) {
                app.shanjing.vision.SjPixelMatch.PIXEL_COLOR -> "像素HSV"
                app.shanjing.vision.SjPixelMatch.PIXEL_OCR -> "OCR文字"
                else -> "像素ZNCC"
            }
        val evidence =
            listOf(
                SjEvidenceLine("$label %.2f".format(score), (score * 100).toInt(), strength != SjStrength.NONE),
                SjEvidenceLine("耗时 ${costMs}ms", 0, true),
            )
        return SjMatchDetail(
            ruleSummary = spec.summary(),
            packageName = appId,
            activityName = activityName,
            hit = strength != SjStrength.NONE,
            score = (score * 100).toInt(),
            threshold = spec.effMinScore,
            strength = strength,
            scanned = 0,
            evidence = evidence,
            reason = reason,
            channel = channel,
            stepNo = stepNo,
        )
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
    private fun <N : Any> upgradeToClickable(node: N, adapter: SjNodeAdapter<N>): N? {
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
