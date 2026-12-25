/*
 * 闪净 —— 自有视觉识别 · 纯 Kotlin 像素匹配（M1）
 *
 * 只做两件事：限定区域找色、限定区域找图。零第三方依赖、零 native、零模型文件，
 * 可直接在 commonMain / jvmTest 里跑。
 *
 * 找色：HSV 色相环绕三段处理（红色 0°/360° 不割裂）+ 容差阈值 + 采样网格连通域，
 *       返回最大连通区域的矩形与置信度。
 * 找图：帧与模板按同一比例下采样（最长边 480 / 模板 96）→ 8×8 粗筛 top-K →
 *       积分图 ZNCC 精算（抗亮度偏移）→ 贪心 NMS(IoU 0.5)；边缘模式用 Sobel
 *       梯度幅值替代灰度，抗换肤。
 *
 * 复杂度受控：强制限定区域 + 下采样，绝不心疼全图 O(W·H·w·h) 的暴力滑窗。
 */
package app.shanjing.vision

/** 限定区域，全部为 0..1 相对比例。 */
data class SjPixelRegion(
    val x: Float = 0f,
    val y: Float = 0f,
    val w: Float = 1f,
    val h: Float = 1f,
) {
    companion object {
        fun parse(value: String?): SjPixelRegion {
            if (value.isNullOrBlank()) return SjPixelRegion()
            val p = value.split(',').mapNotNull { it.toFloatOrNull() }
            if (p.size != 4) return SjPixelRegion()
            val x = (p[0] / 100f).coerceIn(0f, 1f)
            val y = (p[1] / 100f).coerceIn(0f, 1f)
            val w = (p[2] / 100f).coerceIn(0.01f, 1f - x)
            val h = (p[3] / 100f).coerceIn(0.01f, 1f - y)
            return SjPixelRegion(x, y, w, h)
        }

        fun format(region: SjPixelRegion): String =
            listOf(
                (region.x * 100f).toInt(),
                (region.y * 100f).toInt(),
                (region.w * 100f).toInt().coerceAtLeast(1),
                (region.h * 100f).toInt().coerceAtLeast(1),
            ).joinToString(",")
    }
}

/** 一次像素命中，坐标为传入帧的像素单位。 */
data class SjPixelHit(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val score: Float,
    val costMs: Long,
) {
    val centerX: Int get() = (left + right) / 2
    val centerY: Int get() = (top + bottom) / 2
}

/** 轻量 RGB 位图（ARGB_8888 的 IntArray 直接传入）。 */
data class SjRgbImage(val pixels: IntArray, val width: Int, val height: Int) {
    fun isEmpty(): Boolean = pixels.isEmpty() || width <= 0 || height <= 0
}

object SjPixelMatch {
    const val PIXEL_OFF = 0
    const val PIXEL_IMAGE = 1
    const val PIXEL_COLOR = 2
    const val PIXEL_OCR = 3 // 1.8.2b M2：OCR 文字识别（Paddle-Lite .nb，用户导入模型）

    /** 1.8.2c：findImages 粗筛候选上限（也是「第几个命中 / 最少命中数」的硬上限） */
    const val MAX_MATCH_RESULTS = 20
    /** 多目标排序：按相似度分数降序 */
    const val ORDER_SCORE = 0
    /** 多目标排序：按屏幕阅读顺序（先上后下，同行先左后右） */
    const val ORDER_READING = 1

    private const val MAX_FRAME_SIDE = 480
    private const val MAX_TEMPLATE_SIDE = 96
    private const val COARSE_SIZE = 8
    private const val TOP_K = MAX_MATCH_RESULTS
    private const val NMS_IOU = 0.5f

    const val ANCHOR_CENTER = "CENTER"
    const val ANCHOR_TOP_LEFT = "TOP_LEFT"
    const val ANCHOR_TOP = "TOP"
    const val ANCHOR_TOP_RIGHT = "TOP_RIGHT"
    const val ANCHOR_LEFT = "LEFT"
    const val ANCHOR_RIGHT = "RIGHT"
    const val ANCHOR_BOTTOM_LEFT = "BOTTOM_LEFT"
    const val ANCHOR_BOTTOM = "BOTTOM"
    const val ANCHOR_BOTTOM_RIGHT = "BOTTOM_RIGHT"

    // ------------------------------------------------------------------ 找色

    /**
     * 在限定区域内找与 [colorArgb] 最接近的色块。
     * [tolerance] 取 0..100，越大越宽松；[step] 为采样步长（像素）。
     */
    fun findColor(
        frame: SjRgbImage,
        colorArgb: Int,
        tolerance: Int,
        region: SjPixelRegion = SjPixelRegion(),
        step: Int = 2,
    ): SjPixelHit? {
        val start = nowMs()
        if (frame.isEmpty()) return null
        val stride = step.coerceIn(1, 8)
        val target = toHsv(colorArgb)
        val limit = (tolerance.coerceIn(1, 100) / 100f)

        val x0 = (frame.width * region.x).toInt().coerceIn(0, frame.width - 1)
        val y0 = (frame.height * region.y).toInt().coerceIn(0, frame.height - 1)
        val x1 = (frame.width * (region.x + region.w)).toInt().coerceIn(x0 + 1, frame.width)
        val y1 = (frame.height * (region.y + region.h)).toInt().coerceIn(y0 + 1, frame.height)
        val cols = (x1 - x0 + stride - 1) / stride
        val rows = (y1 - y0 + stride - 1) / stride
        if (cols <= 0 || rows <= 0) return null

        val matched = BooleanArray(cols * rows)
        val distances = FloatArray(cols * rows)
        var hitCount = 0
        for (ry in 0 until rows) {
            val py = y0 + ry * stride
            val rowOffset = py * frame.width
            for (rx in 0 until cols) {
                val px = x0 + rx * stride
                val idx = ry * cols + rx
                val d = hsvDistance(target, toHsv(frame.pixels[rowOffset + px]))
                distances[idx] = d
                if (d <= limit) {
                    matched[idx] = true
                    hitCount++
                }
            }
        }
        if (hitCount == 0) return null

        // 8 邻域连通域：取最大的那块（避免被单个噪点带偏）
        val visited = BooleanArray(cols * rows)
        var bestCells: List<Int> = emptyList()
        var bestScore = 0f
        val queue = IntArray(cols * rows)
        for (idx in 0 until matched.size) {
            if (!matched[idx] || visited[idx]) continue
            var head = 0
            var tail = 0
            queue[tail++] = idx
            visited[idx] = true
            var sumDist = 0f
            var minX = cols
            var maxX = -1
            var minY = rows
            var maxY = -1
            var count = 0
            while (head < tail) {
                val cur = queue[head++]
                val cx = cur % cols
                val cy = cur / cols
                count++
                sumDist += distances[cur]
                if (cx < minX) minX = cx
                if (cx > maxX) maxX = cx
                if (cy < minY) minY = cy
                if (cy > maxY) maxY = cy
                for (dy in -1..1) {
                    val ny = cy + dy
                    if (ny < 0 || ny >= rows) continue
                    for (dx in -1..1) {
                        val nx = cx + dx
                        if (nx < 0 || nx >= cols) continue
                        val nIdx = ny * cols + nx
                        if (matched[nIdx] && !visited[nIdx]) {
                            visited[nIdx] = true
                            queue[tail++] = nIdx
                        }
                    }
                }
            }
            val score = (1f - sumDist / count / limit.coerceAtLeast(0.01f)).coerceIn(0f, 1f)
            if (count > bestCells.size || (count == bestCells.size && score > bestScore)) {
                bestCells = listOf(minX, minY, maxX, maxY, count, score.toBits())
                bestScore = score
            }
        }
        if (bestCells.size < 6) return null
        val left = (x0 + bestCells[0] * stride).coerceAtMost(frame.width - 1)
        val top = (y0 + bestCells[1] * stride).coerceAtMost(frame.height - 1)
        val right = (x0 + bestCells[2] * stride + stride).coerceAtMost(frame.width)
        val bottom = (y0 + bestCells[3] * stride + stride).coerceAtMost(frame.height)
        return SjPixelHit(left, top, right, bottom, bestScore, nowMs() - start)
    }

    // ------------------------------------------------------------------ 找图

    /**
     * 限定区域模板匹配，只取最优的一个命中框。
     *
     * 内部同样跑完 NMS，所以多目标场景请直接用 [findImages] —— 这里等价于
     * `findImages(..., maxResults = 1)`，保留单值返回是为了老规则与调用点不变。
     */
    fun findImage(
        frame: SjRgbImage,
        template: SjRgbImage,
        region: SjPixelRegion = SjPixelRegion(),
        threshold: Float = 0.85f,
        edgeMode: Boolean = false,
    ): SjPixelHit? = findImages(frame, template, region, threshold, edgeMode, 1).firstOrNull()

    /**
     * 多目标找图：返回 ZNCC 过阈、且经贪心 NMS 去重的命中框，按分数从高到低排列。
     *
     * 一次「粗筛 top-K → 精算」的扫描就能同时给出所有目标，代价与 [findImage] 基本相同；
     * 适合「同一种按钮/图标出现多个，要点第 N 个」或「先数有几个」这类规则。
     * [maxResults] 是返回上限（粗筛本身只有 TOP_K 个候选，给再大也不会超过它）。
     * [edgeMode] 为 true 时改用 Sobel 梯度幅值，抗换肤/亮度变化。
     */
    fun findImages(
        frame: SjRgbImage,
        template: SjRgbImage,
        region: SjPixelRegion = SjPixelRegion(),
        threshold: Float = 0.85f,
        edgeMode: Boolean = false,
        maxResults: Int = 8,
    ): List<SjPixelHit> {
        val start = nowMs()
        if (frame.isEmpty() || template.isEmpty()) return emptyList()
        val limit = maxOf(1, maxResults)
        val scale = minOf(
            1f,
            MAX_FRAME_SIDE.toFloat() / maxOf(frame.width, frame.height),
            MAX_FRAME_SIDE.toFloat() / maxOf(1, template.width * 2),
        )
        val fw = (frame.width * scale).toInt().coerceAtLeast(1)
        val fh = (frame.height * scale).toInt().coerceAtLeast(1)
        val tw = (template.width * scale).toInt().coerceAtLeast(1).coerceAtMost(MAX_TEMPLATE_SIDE)
        val th = (template.height * scale).toInt().coerceAtLeast(1).coerceAtMost(MAX_TEMPLATE_SIDE)
        if (tw > fw || th > fh) return emptyList()

        val smallFrame = downsampleRgb(frame, fw, fh)
        val smallTemplate = downsampleRgb(template, tw, th)
        val frameGray = if (edgeMode) edges(smallFrame, fw, fh) else gray(smallFrame, fw, fh)
        val rawTemplateGray = if (edgeMode) edges(smallTemplate, tw, th) else gray(smallTemplate, tw, th)
        // Sobel 边界像素与子图内部邻居不同，边缘模式下内缩 1 像素再匹配，消除边框效应
        val inset = if (edgeMode && tw > 4 && th > 4) 1 else 0
        val effTw = tw - 2 * inset
        val effTh = th - 2 * inset
        val templateGray = if (inset > 0) cropInset(rawTemplateGray, tw, th, inset) else rawTemplateGray

        val x0 = (fw * region.x).toInt().coerceIn(0, fw - tw)
        val y0 = (fh * region.y).toInt().coerceIn(0, fh - th)
        val x1 = (fw * (region.x + region.w)).toInt().coerceIn(x0 + tw, fw)
        val y1 = (fh * (region.y + region.h)).toInt().coerceIn(y0 + th, fh)
        val maxCx = x1 - tw
        val maxCy = y1 - th
        if (maxCx < x0 || maxCy < y0) return emptyList()

        // 第一级：同尺度左上角裁片粗筛（与完整模板窗口原点对齐，绝不能做中心裁片，
        // 否则候选整体偏移 offX/offY；也不缩放模板而让帧窗口保持原尺度）。
        // 每窗口最多 64 次乘加，收集 top-K 候选
        val cw = minOf(COARSE_SIZE, effTw)
        val ch = minOf(COARSE_SIZE, effTh)
        val coarseT = cropTopLeft(templateGray, effTw, effTh, cw, ch)
        val coarseCandidates = FloatArray(TOP_K) { -2f }
        val coarseX = IntArray(TOP_K)
        val coarseY = IntArray(TOP_K)
        val tMean = mean(coarseT)
        val tStd = std(coarseT, tMean)
        if (tStd < 1e-4f) return emptyList()
        for (cy in y0..maxCy) {
            for (cx in x0..maxCx) {
                val s = nccAt(frameGray, fw, fh, cx + inset, cy + inset, cw, ch, coarseT, tMean, tStd, 1)
                if (s <= coarseCandidates[TOP_K - 1]) continue
                var pos = TOP_K - 1
                while (pos > 0 && s > coarseCandidates[pos - 1]) {
                    coarseCandidates[pos] = coarseCandidates[pos - 1]
                    coarseX[pos] = coarseX[pos - 1]
                    coarseY[pos] = coarseY[pos - 1]
                    pos--
                }
                coarseCandidates[pos] = s
                coarseX[pos] = cx
                coarseY[pos] = cy
            }
        }

        // 第二级：全尺寸 ZNCC 精算（积分图求窗口均值/方差，交叉项逐像素）
        val integral = integralImage(frameGray, fw, fh)
        val integralSq = integralImageSquare(frameGray, fw, fh)
        val tMeanFull = mean(templateGray)
        val tVarFull = variance(templateGray, tMeanFull)
        if (tVarFull < 1e-4f) return emptyList()
        val refineStep = if (effTw * effTh > 2_048) 2 else 1

        val scored = mutableListOf<SjPixelHit>()
        for (i in 0 until TOP_K) {
            if (coarseCandidates[i] < -1f) break
            val cx = coarseX[i]
            val cy = coarseY[i]
            val score =
                znccWindow(
                    frameGray, integral, integralSq, fw, fh,
                    cx + inset, cy + inset, effTw, effTh, templateGray, tMeanFull, tVarFull, refineStep,
                )
            if (score >= threshold.coerceIn(0f, 1f)) {
                val inv = 1f / scale
                val left = (cx * inv).toInt()
                val top = (cy * inv).toInt()
                val right = ((cx + tw) * inv).toInt().coerceAtMost(frame.width)
                val bottom = ((cy + th) * inv).toInt().coerceAtMost(frame.height)
                scored += SjPixelHit(left, top, right, bottom, score, 0L)
            }
        }
        if (scored.isEmpty()) return emptyList()
        scored.sortByDescending { it.score }
        // 贪心 NMS：IoU > 0.5 抑制重叠框
        val kept = mutableListOf<SjPixelHit>()
        for (candidate in scored) {
            if (kept.any { iou(it, candidate) > NMS_IOU }) continue
            kept += candidate
            if (kept.size >= limit) break
        }
        val cost = nowMs() - start
        return kept.map { it.copy(costMs = cost) }
    }

    /**
     * 1.8.2c：按规则选定的口径排列多目标命中。
     * [ORDER_SCORE] 沿用 findImages 的分数降序；[ORDER_READING] 按阅读顺序
     * （纵向按 24px 行容差分组，再按 left 升序），方便「点屏幕上第 N 个」。
     */
    fun orderHits(hits: List<SjPixelHit>, order: Int): List<SjPixelHit> =
        if (order == ORDER_READING) {
            hits.sortedWith(compareBy<SjPixelHit> { it.top / 24 }.thenBy { it.left })
        } else {
            hits.sortedByDescending { it.score }
        }

    /** 按九宫格锚点把命中框折算成点击点。 */
    fun anchorPoint(hit: SjPixelHit, anchor: String): Pair<Int, Int> =
        when (anchor) {
            ANCHOR_TOP_LEFT -> hit.left to hit.top
            ANCHOR_TOP -> hit.centerX to hit.top
            ANCHOR_TOP_RIGHT -> hit.right to hit.top
            ANCHOR_LEFT -> hit.left to hit.centerY
            ANCHOR_RIGHT -> hit.right to hit.centerY
            ANCHOR_BOTTOM_LEFT -> hit.left to hit.bottom
            ANCHOR_BOTTOM -> hit.centerX to hit.bottom
            ANCHOR_BOTTOM_RIGHT -> hit.right to hit.bottom
            else -> hit.centerX to hit.centerY
        }

    // ------------------------------------------------------------------ 内部工具

    private fun nowMs(): Long = System.currentTimeMillis()

    private fun toHsv(argb: Int): FloatArray {
        val r = ((argb shr 16) and 0xFF) / 255f
        val g = ((argb shr 8) and 0xFF) / 255f
        val b = (argb and 0xFF) / 255f
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        val d = max - min
        val h =
            when {
                d <= 1e-6f -> 0f
                max == r -> ((g - b) / d) % 6f * 60f
                max == g -> ((b - r) / d + 2f) * 60f
                else -> ((r - g) / d + 4f) * 60f
            }
        val hue = if (h < 0f) h + 360f else h
        val s = if (max <= 1e-6f) 0f else d / max
        return floatArrayOf(hue, s, max)
    }

    /** 色相环绕归一化距离：红色两侧 359°/1° 视为相近，不割裂。 */
    private fun hsvDistance(a: FloatArray, b: FloatArray): Float {
        val dhRaw = kotlin.math.abs(a[0] - b[0])
        val dh = minOf(dhRaw, 360f - dhRaw) / 180f
        val ds = kotlin.math.abs(a[1] - b[1])
        val dv = kotlin.math.abs(a[2] - b[2])
        return dh * 0.55f + ds * 0.25f + dv * 0.20f
    }

    private fun downsampleRgb(src: SjRgbImage, w: Int, h: Int): SjRgbImage {
        if (src.width == w && src.height == h) return src
        val out = IntArray(w * h)
        val sx = src.width.toFloat() / w
        val sy = src.height.toFloat() / h
        for (y in 0 until h) {
            val row = kotlin.math.min((y * sy).toInt(), src.height - 1) * src.width
            val dstRow = y * w
            for (x in 0 until w) {
                out[dstRow + x] = src.pixels[row + kotlin.math.min((x * sx).toInt(), src.width - 1)]
            }
        }
        return SjRgbImage(out, w, h)
    }

    private fun gray(img: SjRgbImage, w: Int, h: Int): FloatArray {
        val out = FloatArray(w * h)
        for (i in 0 until w * h) {
            val p = img.pixels[i]
            out[i] = (((p shr 16) and 0xFF) * 77 + ((p shr 8) and 0xFF) * 150 + (p and 0xFF) * 29) / 256f
        }
        return out
    }

    /** 简化 Sobel 梯度幅值，抗亮度/换肤变化。 */
    private fun edges(img: SjRgbImage, w: Int, h: Int): FloatArray {
        val g = gray(img, w, h)
        val out = FloatArray(w * h)
        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                val i = y * w + x
                val gx =
                    -g[i - w - 1] + g[i - w + 1] -
                        2f * g[i - 1] + 2f * g[i + 1] -
                        g[i + w - 1] + g[i + w + 1]
                val gy =
                    -g[i - w - 1] - 2f * g[i - w] - g[i - w + 1] +
                        g[i + w - 1] + 2f * g[i + w] + g[i + w + 1]
                out[i] = kotlin.math.min(kotlin.math.abs(gx) + kotlin.math.abs(gy), 255f) / 8f
            }
        }
        return out
    }

    /** 取模板左上角 cw×ch 裁片，与帧窗口原点对齐且像素尺度一致。 */
    private fun cropTopLeft(src: FloatArray, sw: Int, sh: Int, cw: Int, ch: Int): FloatArray {
        val out = FloatArray(cw * ch)
        for (y in 0 until ch) {
            System.arraycopy(src, y * sw, out, y * cw, cw)
        }
        return out
    }

    /** 内缩 [inset] 像素，去掉 Sobel 边界效应。 */
    private fun cropInset(src: FloatArray, sw: Int, sh: Int, inset: Int): FloatArray {
        val dw = sw - 2 * inset
        val dh = sh - 2 * inset
        val out = FloatArray(dw * dh)
        for (y in 0 until dh) {
            System.arraycopy(src, (y + inset) * sw + inset, out, y * dw, dw)
        }
        return out
    }

    private fun mean(a: FloatArray): Float {
        if (a.isEmpty()) return 0f
        var s = 0f
        for (v in a) s += v
        return s / a.size
    }

    private fun variance(a: FloatArray, avg: Float): Float {
        if (a.isEmpty()) return 0f
        var s = 0f
        for (v in a) {
            val d = v - avg
            s += d * d
        }
        return s / a.size
    }

    private fun std(a: FloatArray, avg: Float): Float = kotlin.math.sqrt(variance(a, avg))

    private fun nccAt(
        frame: FloatArray, fw: Int, fh: Int,
        x: Int, y: Int, tw: Int, th: Int,
        template: FloatArray, tMean: Float, tStd: Float,
        step: Int,
    ): Float {
        var sumP = 0f
        var sumP2 = 0f
        var sumPQ = 0f
        var count = 0
        var ty = 0
        while (ty < th) {
            val fRow = (y + ty) * fw + x
            val tRow = ty * tw
            var tx = 0
            while (tx < tw) {
                val p = frame[fRow + tx]
                sumP += p
                sumP2 += p * p
                sumPQ += p * template[tRow + tx]
                count++
                tx += step
            }
            ty += step
        }
        if (count == 0) return -2f
        val meanP = sumP / count
        val varP = (sumP2 / count - meanP * meanP).coerceAtLeast(0f)
        val stdP = kotlin.math.sqrt(varP)
        if (stdP < 1e-4f || tStd < 1e-4f) return -2f
        return ((sumPQ / count - meanP * tMean) / (stdP * tStd)).coerceIn(-1f, 1f)
    }

    private fun integralImage(src: FloatArray, w: Int, h: Int): DoubleArray {
        val out = DoubleArray((w + 1) * (h + 1))
        for (y in 0 until h) {
            var rowSum = 0.0
            for (x in 0 until w) {
                rowSum += src[y * w + x].toDouble()
                out[(y + 1) * (w + 1) + x + 1] = out[y * (w + 1) + x + 1] + rowSum
            }
        }
        return out
    }

    private fun integralImageSquare(src: FloatArray, w: Int, h: Int): DoubleArray {
        val out = DoubleArray((w + 1) * (h + 1))
        for (y in 0 until h) {
            var rowSum = 0.0
            for (x in 0 until w) {
                val v = src[y * w + x].toDouble()
                rowSum += v * v
                out[(y + 1) * (w + 1) + x + 1] = out[y * (w + 1) + x + 1] + rowSum
            }
        }
        return out
    }

    private fun rectSum(integral: DoubleArray, stride: Int, x: Int, y: Int, w: Int, h: Int): Double =
        integral[(y + h) * stride + x + w] - integral[y * stride + x + w] -
            integral[(y + h) * stride + x] + integral[y * stride + x]

    private fun znccWindow(
        frame: FloatArray, integral: DoubleArray, integralSq: DoubleArray,
        fw: Int, fh: Int, x: Int, y: Int, tw: Int, th: Int,
        template: FloatArray, tMean: Float, tVar: Float, step: Int,
    ): Float {
        val stride = fw + 1
        val n = (tw / step) * (th / step)
        if (n <= 1) return -2f
        // 积分图给的是全窗口统计，step>1 时按相同步长做近似校正
        val sumP = rectSum(integral, stride, x, y, tw, th) * (n.toDouble() / (tw * th))
        val sumP2 = rectSum(integralSq, stride, x, y, tw, th) * (n.toDouble() / (tw * th))
        val meanP = (sumP / n).toFloat()
        val varP = (sumP2 / n - meanP.toDouble() * meanP).toFloat().coerceAtLeast(0f)
        val stdP = kotlin.math.sqrt(varP)
        val stdT = kotlin.math.sqrt(tVar)
        if (stdP < 1e-4f || stdT < 1e-4f) return -2f
        var sumPQ = 0f
        var ty = 0
        while (ty < th) {
            val fRow = (y + ty) * fw + x
            val tRow = ty * tw
            var tx = 0
            while (tx < tw) {
                sumPQ += frame[fRow + tx] * template[tRow + tx]
                tx += step
            }
            ty += step
        }
        return ((sumPQ / n - meanP * tMean) / (stdP * stdT)).coerceIn(-1f, 1f)
    }

    private fun iou(a: SjPixelHit, b: SjPixelHit): Float {
        val ix = maxOf(0, minOf(a.right, b.right) - maxOf(a.left, b.left))
        val iy = maxOf(0, minOf(a.bottom, b.bottom) - maxOf(a.top, b.top))
        val inter = ix.toLong() * iy
        val union = (a.right - a.left).toLong() * (a.bottom - a.top) +
            (b.right - b.left).toLong() * (b.bottom - b.top) - inter
        return if (union <= 0) 0f else inter.toFloat() / union
    }
}
