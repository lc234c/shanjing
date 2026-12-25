/*
 * 闪净 —— 自有 OCR 后处理（1.8.2b M2）
 *
 * 纯 Kotlin 实现，不引入 OpenCV：
 *   · DBNet 概率图 → 二值化 → 连通域 → 最小外接矩形 → box score → unclip；
 *   · CRNN 输出 → CTC 贪心解码（blank=0，去连续重复）；
 *   · 四点文本框 → 透视变换 + 双线性采样 → 识别输入（BGR/NCHW 由调用方填充）；
 *   · 方向分类预处理 + 180° 翻转（cls.nb 缺失时这条整段跳过，det+rec 照常出结果）。
 *
 * 参数与 PaddleOCR 官方 deploy/android_demo 一致：
 *   det_db_thresh=0.3、box_thresh=0.5、unclip_ratio=1.6、min_size=3、cls image_shape=3×48×175。
 */
package app.shanjing.vision

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** 顺时针四个顶点，坐标为 det 输入图像像素。 */
data class SjOcrQuad(val pts: FloatArray) {
    fun scaled(sx: Float, sy: Float): SjOcrQuad =
        SjOcrQuad(
            floatArrayOf(
                pts[0] * sx, pts[1] * sy,
                pts[2] * sx, pts[3] * sy,
                pts[4] * sx, pts[5] * sy,
                pts[6] * sx, pts[7] * sy,
            ),
        )

    fun bounds(): FloatArray {
        var x0 = Float.MAX_VALUE
        var y0 = Float.MAX_VALUE
        var x1 = -Float.MAX_VALUE
        var y1 = -Float.MAX_VALUE
        for (i in 0 until 4) {
            x0 = min(x0, pts[i * 2])
            y0 = min(y0, pts[i * 2 + 1])
            x1 = max(x1, pts[i * 2])
            y1 = max(y1, pts[i * 2 + 1])
        }
        return floatArrayOf(x0, y0, x1, y1)
    }
}

data class SjOcrBox(val quad: SjOcrQuad, val score: Float)

data class SjOcrText(val text: String, val score: Float)

/** 识别模型输入张量（NHWC 的 BGR 浮点，交给调用方转 NCHW）。 */
data class SjOcrRecInput(
    val bgr: FloatArray,
    val width: Int,
    val height: Int,
)

object SjOcrPostProcess {
    private const val DET_THRESH = 0.3f
    private const val BOX_THRESH = 0.5f
    private const val UNCLIP_RATIO = 1.6f
    private const val MIN_SIZE = 3
    private const val MAX_CANDIDATES = 1000

    /**
     * DBNet 概率图 → 文本框列表。
     * @param prob 长度 w*h，取值 0..1（模型末尾 sigmoid 已应用）
     */
    fun boxesFromBitmap(
        prob: FloatArray,
        w: Int,
        h: Int,
        detThresh: Float = DET_THRESH,
        boxThresh: Float = BOX_THRESH,
        unclipRatio: Float = UNCLIP_RATIO,
    ): List<SjOcrBox> {
        if (w <= 0 || h <= 0 || prob.size < w * h) return emptyList()
        val binary = BooleanArray(w * h) { prob[it] > detThresh }
        val visited = BooleanArray(w * h)
        val queue = IntArray(w * h)
        val xs = ArrayList<Int>(256)
        val ys = ArrayList<Int>(256)
        val result = ArrayList<SjOcrBox>(16)

        for (start in 0 until w * h) {
            if (result.size >= MAX_CANDIDATES) break
            if (!binary[start] || visited[start]) continue
            var head = 0
            var tail = 0
            queue[tail++] = start
            visited[start] = true
            xs.clear()
            ys.clear()

            while (head < tail) {
                val idx = queue[head++]
                val x = idx % w
                val y = idx / w
                xs.add(x)
                ys.add(y)
                if (x > 0) {
                    val n = idx - 1
                    if (binary[n] && !visited[n]) { visited[n] = true; queue[tail++] = n }
                }
                if (x + 1 < w) {
                    val n = idx + 1
                    if (binary[n] && !visited[n]) { visited[n] = true; queue[tail++] = n }
                }
                if (y > 0) {
                    val n = idx - w
                    if (binary[n] && !visited[n]) { visited[n] = true; queue[tail++] = n }
                }
                if (y + 1 < h) {
                    val n = idx + w
                    if (binary[n] && !visited[n]) { visited[n] = true; queue[tail++] = n }
                }
            }
            if (xs.size < MIN_SIZE * MIN_SIZE) continue

            val box = minAreaRect(xs, ys) ?: continue
            val b = box.bounds()
            if (min(b[2] - b[0], b[3] - b[1]) < MIN_SIZE) continue
            val score = boxScoreFast(prob, w, h, box)
            if (score < boxThresh) continue

            val expanded = unclip(box, unclipRatio)
            val eb = expanded.bounds()
            if (min(eb[2] - eb[0], eb[3] - eb[1]) < MIN_SIZE + 2) continue
            // 与 PaddleOCR 一致：把越界坐标夹到图像范围内
            for (i in 0 until 4) {
                expanded.pts[i * 2] = expanded.pts[i * 2].coerceIn(0f, w.toFloat())
                expanded.pts[i * 2 + 1] = expanded.pts[i * 2 + 1].coerceIn(0f, h.toFloat())
            }
            result += SjOcrBox(expanded, score)
        }
        // 从上到下、从左到右排序，便于按阅读顺序拼接
        return result.sortedWith(
            compareBy<SjOcrBox> { floor((it.quad.bounds()[1] + it.quad.bounds()[3]) / 20f) }
                .thenBy { it.quad.bounds()[0] },
        )
    }

    /** 四边形内概率均值（等价于 OpenCV fillPoly + mean）。 */
    fun boxScoreFast(prob: FloatArray, w: Int, h: Int, quad: SjOcrQuad): Float {
        val b = quad.bounds()
        val x0 = floor(b[0]).toInt().coerceIn(0, w - 1)
        val x1 = ceil(b[2]).toInt().coerceIn(0, w - 1)
        val y0 = floor(b[1]).toInt().coerceIn(0, h - 1)
        val y1 = ceil(b[3]).toInt().coerceIn(0, h - 1)
        var sum = 0f
        var count = 0
        for (y in y0..y1) {
            val py = y + 0.5f
            for (x in x0..x1) {
                if (pointInQuad(x + 0.5f, py, quad)) {
                    sum += prob[y * w + x]
                    count++
                }
            }
        }
        return if (count == 0) 0f else sum / count
    }

    fun pointInQuad(px: Float, py: Float, quad: SjOcrQuad): Boolean {
        var inside = false
        var j = 3
        for (i in 0..3) {
            val xi = quad.pts[i * 2]
            val yi = quad.pts[i * 2 + 1]
            val xj = quad.pts[j * 2]
            val yj = quad.pts[j * 2 + 1]
            if ((yi > py) != (yj > py) && px < (xj - xi) * (py - yi) / (yj - yi) + xi) {
                inside = !inside
            }
            j = i
        }
        return inside
    }

    /** 沿四边外法线扩张 distance = area * ratio / perimeter，再取最小外接矩形。 */
    fun unclip(quad: SjOcrQuad, ratio: Float): SjOcrQuad {
        var area2 = 0f
        var perimeter = 0f
        for (i in 0 until 4) {
            val j = (i + 1) % 4
            area2 += quad.pts[i * 2] * quad.pts[j * 2 + 1] - quad.pts[i * 2 + 1] * quad.pts[j * 2]
            perimeter += hypot(
                quad.pts[j * 2] - quad.pts[i * 2],
                quad.pts[j * 2 + 1] - quad.pts[i * 2 + 1],
            )
        }
        if (perimeter <= 0.001f) return quad
        val distance = abs(area2) * 0.5f * ratio / perimeter
        val out = FloatArray(8)
        val cx = (quad.pts[0] + quad.pts[2] + quad.pts[4] + quad.pts[6]) * 0.25f
        val cy = (quad.pts[1] + quad.pts[3] + quad.pts[5] + quad.pts[7]) * 0.25f
        for (i in 0 until 4) {
            val prev = (i + 3) % 4
            val next = (i + 1) % 4
            val px = quad.pts[i * 2]
            val py = quad.pts[i * 2 + 1]
            // 两条邻边的外法线：用法线相对边中点与中心的方向判定朝向
            val e1x = px - quad.pts[prev * 2]
            val e1y = py - quad.pts[prev * 2 + 1]
            val n1x = e1y
            val n1y = -e1x
            val l1 = hypot(n1x, n1y).coerceAtLeast(0.001f)
            val m1x = (px + quad.pts[prev * 2]) * 0.5f
            val m1y = (py + quad.pts[prev * 2 + 1]) * 0.5f
            val s1 = if ((m1x - cx) * n1x + (m1y - cy) * n1y >= 0f) 1f else -1f
            val e2x = quad.pts[next * 2] - px
            val e2y = quad.pts[next * 2 + 1] - py
            val n2x = e2y
            val n2y = -e2x
            val l2 = hypot(n2x, n2y).coerceAtLeast(0.001f)
            val m2x = (px + quad.pts[next * 2]) * 0.5f
            val m2y = (py + quad.pts[next * 2 + 1]) * 0.5f
            val s2 = if ((m2x - cx) * n2x + (m2y - cy) * n2y >= 0f) 1f else -1f
            val d1x = n1x / l1 * distance * s1
            val d1y = n1y / l1 * distance * s1
            val d2x = n2x / l2 * distance * s2
            val d2y = n2y / l2 * distance * s2
            // 两条平移边交点：p + d1 + t*e1 = p + d2 + s*e2
            val denom = e1x * e2y - e1y * e2x
            val t = if (abs(denom) > 1e-4f) {
                ((d2x - d1x) * e2y - (d2y - d1y) * e2x) / denom
            } else 1f
            out[i * 2] = px + d1x + e1x * t
            out[i * 2 + 1] = py + d1y + e1y * t
        }
        return minAreaRect(out[0], out[1], out[2], out[3], out[4], out[5], out[6], out[7]) ?: SjOcrQuad(out)
    }

    /**
     * 点集最小外接矩形：凸包 + 旋转卡壳求最小面积。
     * 点数过多时按步长抽样到 ≤ 240，保证单帧耗时可控。
     */
    fun minAreaRect(xs: List<Int>, ys: List<Int>): SjOcrQuad? {
        val n = xs.size
        if (n < 3) return null
        val step = max(1, (n + 239) / 240)
        val px = FloatArray((n + step - 1) / step)
        val py = FloatArray(px.size)
        var k = 0
        var i = 0
        while (i < n) {
            px[k] = xs[i].toFloat()
            py[k] = ys[i].toFloat()
            k++
            i += step
        }
        return minAreaRectFromPoints(px, py, k)
    }

    fun minAreaRect(
        x0: Float, y0: Float, x1: Float, y1: Float,
        x2: Float, y2: Float, x3: Float, y3: Float,
    ): SjOcrQuad? =
        minAreaRectFromPoints(floatArrayOf(x0, x1, x2, x3), floatArrayOf(y0, y1, y2, y3), 4)

    private fun minAreaRectFromPoints(px: FloatArray, py: FloatArray, n: Int): SjOcrQuad? {
        if (n < 3) return null
        val order = (0 until n).sortedWith(compareBy<Int> { px[it] }.thenBy { py[it] }).toIntArray()
        val hull = IntArray(n * 2)
        var m = 0
        for (idx in order) {
            while (m >= 2 && cross(px[hull[m - 2]], py[hull[m - 2]], px[hull[m - 1]], py[hull[m - 1]], px[idx], py[idx]) <= 0f) m--
            hull[m++] = idx
        }
        val lower = m
        for (t in n - 2 downTo 0) {
            val idx = order[t]
            while (m > lower && cross(px[hull[m - 2]], py[hull[m - 2]], px[hull[m - 1]], py[hull[m - 1]], px[idx], py[idx]) <= 0f) m--
            hull[m++] = idx
        }
        val hn = m - 1
        if (hn < 3) return null

        var bestArea = Float.MAX_VALUE
        var best = floatArrayOf(px[hull[0]], py[hull[0]], px[hull[1]], py[hull[1]], px[hull[2]], py[hull[2]], px[hull[3]], py[hull[3]])
        for (a in 0 until hn) {
            val ax = px[hull[a]]
            val ay = py[hull[a]]
            val bx = px[hull[(a + 1) % hn]]
            val by = py[hull[(a + 1) % hn]]
            val ex = bx - ax
            val ey = by - ay
            val len = hypot(ex, ey)
            if (len < 1e-5f) continue
            val ux = ex / len
            val uy = ey / len
            val vx = -uy
            val vy = ux
            var minU = Float.MAX_VALUE
            var maxU = -Float.MAX_VALUE
            var minV = Float.MAX_VALUE
            var maxV = -Float.MAX_VALUE
            for (b in 0 until hn) {
                val dx = px[hull[b]] - ax
                val dy = py[hull[b]] - ay
                val u = dx * ux + dy * uy
                val v = dx * vx + dy * vy
                minU = min(minU, u); maxU = max(maxU, u)
                minV = min(minV, v); maxV = max(maxV, v)
            }
            val area = (maxU - minU) * (maxV - minV)
            if (area < bestArea) {
                bestArea = area
                // 顺时针：左上 → 右上 → 右下 → 左下
                best = floatArrayOf(
                    ax + minU * ux + minV * vx, ay + minU * uy + minV * vy,
                    ax + maxU * ux + minV * vx, ay + maxU * uy + minV * vy,
                    ax + maxU * ux + maxV * vx, ay + maxU * uy + maxV * vy,
                    ax + minU * ux + maxV * vx, ay + minU * uy + maxV * vy,
                )
            }
        }
        return SjOcrQuad(best)
    }

    private fun cross(ax: Float, ay: Float, bx: Float, by: Float, cx: Float, cy: Float): Float =
        (bx - ax) * (cy - ay) - (by - ay) * (cx - ax)

    private fun hypot(x: Float, y: Float): Float = sqrt(x * x + y * y)

    /**
     * CRNN CTC 贪心解码。blank=0，keys 不含 blank，因此字符下标为 argmax-1。
     */
    fun ctcDecode(
        logits: FloatArray,
        steps: Int,
        classes: Int,
        keys: List<String>,
    ): SjOcrText {
        if (steps <= 0 || classes <= 1 || logits.size < steps * classes) return SjOcrText("", 0f)
        val sb = StringBuilder()
        var last = -1
        var scoreSum = 0f
        var count = 0
        for (t in 0 until steps) {
            val base = t * classes
            var bestIdx = 0
            var bestVal = logits[base]
            for (c in 1 until classes) {
                val v = logits[base + c]
                if (v > bestVal) { bestVal = v; bestIdx = c }
            }
            if (bestIdx > 0 && bestIdx != last) {
                val ch = keys.getOrNull(bestIdx - 1)
                if (!ch.isNullOrEmpty()) sb.append(ch)
                scoreSum += bestVal
                count++
            }
            last = bestIdx
        }
        return SjOcrText(sb.toString(), if (count == 0) 0f else scoreSum / count)
    }

    /**
     * 从整帧 ARGB 像素里按四边形做透视矫正 + 双线性采样，输出 BGR 浮点（NHWC）。
     * 与 PaddleOCR getRotateCropImage + crnnResizeNormImg 等价。
     */
    fun cropQuadToBgr(
        image: SjRgbImage,
        quad: SjOcrQuad,
        outHeight: Int = 48,
        maxWidth: Int = 320,
    ): SjOcrRecInput? {
        val wTop = hypot(quad.pts[2] - quad.pts[0], quad.pts[3] - quad.pts[1])
        val wBot = hypot(quad.pts[4] - quad.pts[6], quad.pts[5] - quad.pts[7])
        val hLeft = hypot(quad.pts[6] - quad.pts[0], quad.pts[7] - quad.pts[1])
        val hRight = hypot(quad.pts[4] - quad.pts[2], quad.pts[5] - quad.pts[3])
        val cropW = max(1f, max(wTop, wBot))
        val cropH = max(1f, max(hLeft, hRight))
        val ratio = cropW / cropH
        val outW = min(max(ceil(outHeight * ratio).toInt(), 1), maxWidth)
        val h = solveHomography(quad, outW.toFloat(), outHeight.toFloat()) ?: return null

        val src = image.pixels
        val sw = image.width
        val sh = image.height
        val out = FloatArray(outW * outHeight * 3)
        for (y in 0 until outHeight) {
            val dy = y + 0.5f
            for (x in 0 until outW) {
                val dx = x + 0.5f
                val denom = h[6] * dx + h[7] * dy + h[8]
                if (abs(denom) < 1e-6f) continue
                val sx = (h[0] * dx + h[1] * dy + h[2]) / denom
                val sy = (h[3] * dx + h[4] * dy + h[5]) / denom
                if (sx < -1f || sy < -1f || sx >= sw + 1f || sy >= sh + 1f) continue
                val x0 = floor(sx).toInt().coerceIn(0, sw - 1)
                val y0 = floor(sy).toInt().coerceIn(0, sh - 1)
                val x1 = min(x0 + 1, sw - 1)
                val y1 = min(y0 + 1, sh - 1)
                val fx = (sx - x0).coerceIn(0f, 1f)
                val fy = (sy - y0).coerceIn(0f, 1f)
                val w00 = (1 - fx) * (1 - fy)
                val w10 = fx * (1 - fy)
                val w01 = (1 - fx) * fy
                val w11 = fx * fy
                val p00 = src[y0 * sw + x0]
                val p10 = src[y0 * sw + x1]
                val p01 = src[y1 * sw + x0]
                val p11 = src[y1 * sw + x1]
                val r = ((p00 ushr 16) and 0xFF) * w00 + ((p10 ushr 16) and 0xFF) * w10 +
                    ((p01 ushr 16) and 0xFF) * w01 + ((p11 ushr 16) and 0xFF) * w11
                val g = ((p00 ushr 8) and 0xFF) * w00 + ((p10 ushr 8) and 0xFF) * w10 +
                    ((p01 ushr 8) and 0xFF) * w01 + ((p11 ushr 8) and 0xFF) * w11
                val b = (p00 and 0xFF) * w00 + (p10 and 0xFF) * w10 +
                    (p01 and 0xFF) * w01 + (p11 and 0xFF) * w11
                val dst = (y * outW + x) * 3
                // PaddleOCR demo 输入为 BGR 顺序
                out[dst] = b / 255f
                out[dst + 1] = g / 255f
                out[dst + 2] = r / 255f
            }
        }
        return SjOcrRecInput(out, outW, outHeight)
    }

    /** 求把目标矩形 (0,0)(W,0)(W,H)(0,H) 映射到源 quad 的 3×3 单应矩阵。 */
    private fun solveHomography(quad: SjOcrQuad, w: Float, h: Float): FloatArray? {
        val a = Array(8) { FloatArray(9) }
        val src = floatArrayOf(0f, 0f, w, 0f, w, h, 0f, h)
        for (i in 0 until 4) {
            val x = src[i * 2]
            val y = src[i * 2 + 1]
            val u = quad.pts[i * 2]
            val v = quad.pts[i * 2 + 1]
            a[i * 2] = floatArrayOf(x, y, 1f, 0f, 0f, 0f, -x * u, -y * u, u)
            a[i * 2 + 1] = floatArrayOf(0f, 0f, 0f, x, y, 1f, -x * v, -y * v, v)
        }
        // 8×8 高斯消元
        for (col in 0 until 8) {
            var pivot = col
            for (row in col + 1 until 8) {
                if (abs(a[row][col]) > abs(a[pivot][col])) pivot = row
            }
            if (abs(a[pivot][col]) < 1e-7f) return null
            val tmp = a[col]; a[col] = a[pivot]; a[pivot] = tmp
            val div = a[col][col]
            for (j in col until 9) a[col][j] /= div
            for (row in 0 until 8) {
                if (row == col) continue
                val factor = a[row][col]
                if (factor == 0f) continue
                for (j in col until 9) a[row][j] -= factor * a[col][j]
            }
        }
        return floatArrayOf(a[0][8], a[1][8], a[2][8], a[3][8], a[4][8], a[5][8], a[6][8], a[7][8], 1f)
    }

    /** 按官方参数把 NHWC(BGR) 转成 NCHW 并做 (x - mean) * scale。 */
    fun normalizeBgrToNchw(
        bgr: FloatArray,
        pixels: Int,
        mean: FloatArray,
        scale: FloatArray,
    ): FloatArray {
        val out = FloatArray(pixels * 3)
        for (i in 0 until pixels) {
            val s = i * 3
            out[i] = (bgr[s] - mean[0]) * scale[0]
            out[pixels + i] = (bgr[s + 1] - mean[1]) * scale[1]
            out[pixels * 2 + i] = (bgr[s + 2] - mean[2]) * scale[2]
        }
        return out
    }

    /** 双线性缩放到目标尺寸（NHWC BGR），用于 det 预处理。 */
    fun resizeBgrNhwc(
        src: IntArray,
        sw: Int,
        sh: Int,
        dw: Int,
        dh: Int,
    ): FloatArray {
        val out = FloatArray(dw * dh * 3)
        val sx = sw.toFloat() / dw
        val sy = sh.toFloat() / dh
        for (y in 0 until dh) {
            val fy = ((y + 0.5f) * sy - 0.5f).coerceIn(0f, (sh - 1).toFloat())
            val y0 = floor(fy).toInt().coerceIn(0, sh - 1)
            val y1 = min(y0 + 1, sh - 1)
            val wy = fy - y0
            for (x in 0 until dw) {
                val fx = ((x + 0.5f) * sx - 0.5f).coerceIn(0f, (sw - 1).toFloat())
                val x0 = floor(fx).toInt().coerceIn(0, sw - 1)
                val x1 = min(x0 + 1, sw - 1)
                val wx = fx - x0
                val w00 = (1 - wx) * (1 - wy)
                val w10 = wx * (1 - wy)
                val w01 = (1 - wx) * wy
                val w11 = wx * wy
                val p00 = src[y0 * sw + x0]
                val p10 = src[y0 * sw + x1]
                val p01 = src[y1 * sw + x0]
                val p11 = src[y1 * sw + x1]
                val d = (y * dw + x) * 3
                out[d] = ((p00 and 0xFF) * w00 + (p10 and 0xFF) * w10 +
                    (p01 and 0xFF) * w01 + (p11 and 0xFF) * w11) / 255f
                out[d + 1] = (((p00 ushr 8) and 0xFF) * w00 + ((p10 ushr 8) and 0xFF) * w10 +
                    ((p01 ushr 8) and 0xFF) * w01 + ((p11 ushr 8) and 0xFF) * w11) / 255f
                out[d + 2] = (((p00 ushr 16) and 0xFF) * w00 + ((p10 ushr 16) and 0xFF) * w10 +
                    ((p01 ushr 16) and 0xFF) * w01 + ((p11 ushr 16) and 0xFF) * w11) / 255f
            }
        }
        return out
    }

    // ------------------------------------------------------------------ 方向分类（可选 cls.nb）

    /**
     * 把识别裁片转成方向分类输入：等比缩放进 [targetHeight]×[targetWidth]，不足处右侧补 0。
     * 与 PaddleOCR `ClsResizeImg`（image_shape=[3,48,175]）一致，输入为 NHWC(BGR) 的 0..1。
     */
    fun clsInput(
        src: SjOcrRecInput,
        targetHeight: Int = CLS_HEIGHT,
        targetWidth: Int = CLS_WIDTH,
    ): FloatArray {
        if (src.width <= 0 || src.height <= 0) return FloatArray(targetHeight * targetWidth * 3)
        val ratio = min(
            targetWidth.toFloat() / src.width,
            targetHeight.toFloat() / src.height,
        ).coerceAtMost(1e6f)
        val dw = max(1, min((src.width * ratio).toInt(), targetWidth))
        val dh = max(1, min((src.height * ratio).toInt(), targetHeight))
        val scaled = resizeFloatNhwc(src.bgr, src.width, src.height, dw, dh)
        val out = FloatArray(targetHeight * targetWidth * 3)
        for (y in 0 until dh) {
            System.arraycopy(scaled, y * dw * 3, out, y * targetWidth * 3, dw * 3)
        }
        return out
    }

    /** 180° 翻转识别裁片（NHWC 三通道），方向分类判定为倒置时使用。 */
    fun rotate180(src: SjOcrRecInput): SjOcrRecInput {
        val w = src.width
        val h = src.height
        if (w <= 0 || h <= 0) return src
        val out = FloatArray(src.bgr.size)
        for (y in 0 until h) {
            val sy = h - 1 - y
            for (x in 0 until w) {
                val s = (sy * w + (w - 1 - x)) * 3
                val d = (y * w + x) * 3
                out[d] = src.bgr[s]
                out[d + 1] = src.bgr[s + 1]
                out[d + 2] = src.bgr[s + 2]
            }
        }
        return SjOcrRecInput(out, w, h)
    }

    /** FloatArray 版双线性缩放（NHWC 三通道，取值区间原样保留）。 */
    private fun resizeFloatNhwc(
        src: FloatArray,
        sw: Int,
        sh: Int,
        dw: Int,
        dh: Int,
    ): FloatArray {
        val out = FloatArray(dw * dh * 3)
        val sx = sw.toFloat() / dw
        val sy = sh.toFloat() / dh
        for (y in 0 until dh) {
            val fy = ((y + 0.5f) * sy - 0.5f).coerceIn(0f, (sh - 1).toFloat())
            val y0 = floor(fy).toInt().coerceIn(0, sh - 1)
            val y1 = min(y0 + 1, sh - 1)
            val wy = fy - y0
            for (x in 0 until dw) {
                val fx = ((x + 0.5f) * sx - 0.5f).coerceIn(0f, (sw - 1).toFloat())
                val x0 = floor(fx).toInt().coerceIn(0, sw - 1)
                val x1 = min(x0 + 1, sw - 1)
                val wx = fx - x0
                val w00 = (1 - wx) * (1 - wy)
                val w10 = wx * (1 - wy)
                val w01 = (1 - wx) * wy
                val w11 = wx * wy
                val a = (y0 * sw + x0) * 3
                val b = (y0 * sw + x1) * 3
                val c = (y1 * sw + x0) * 3
                val d = (y1 * sw + x1) * 3
                val o = (y * dw + x) * 3
                for (k in 0 until 3) {
                    out[o + k] = src[a + k] * w00 + src[b + k] * w10 + src[c + k] * w01 + src[d + k] * w11
                }
            }
        }
        return out
    }

    private const val CLS_HEIGHT = 48
    private const val CLS_WIDTH = 175
}
