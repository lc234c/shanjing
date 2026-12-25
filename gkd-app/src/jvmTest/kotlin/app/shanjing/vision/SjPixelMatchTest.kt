/*
 * 闪净 —— 自有视觉识别纯 JVM 回归测试（1.8.2a M1）
 *
 * 覆盖找色 HSV 色相环绕、找图 ZNCC 抗亮度偏移、限定区域约束、锚点与旧规则零迁移。
 */
package app.shanjing.vision

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import li.gkd.app.sjrule.SjRuleSpec

class SjPixelMatchTest {
    private fun argb(r: Int, g: Int, b: Int): Int = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    private fun solid(w: Int, h: Int, color: Int): SjRgbImage =
        SjRgbImage(IntArray(w * h) { color }, w, h)

    @Test
    fun `findColor handles red hue wrap`() {
        val w = 40
        val h = 40
        val px = IntArray(w * h) { argb(20, 30, 40) }
        // 目标色在 0°/360° 两侧，色相环绕必须都算命中
        px[10 * w + 10] = argb(250, 0, 8)
        px[20 * w + 25] = argb(250, 8, 0)
        val hit = SjPixelMatch.findColor(SjRgbImage(px, w, h), argb(255, 0, 0), tolerance = 24)
        assertNotNull(hit)
        assertTrue(hit.score > 0.5f)
    }

    @Test
    fun `findColor respects restricted region`() {
        val w = 40
        val h = 40
        val px = IntArray(w * h) { argb(20, 30, 40) }
        px[5 * w + 5] = argb(255, 0, 0)
        val hit =
            SjPixelMatch.findColor(
                SjRgbImage(px, w, h),
                argb(255, 0, 0),
                tolerance = 20,
                region = SjPixelRegion(0.5f, 0.5f, 0.5f, 0.5f),
            )
        assertNull(hit)
    }

    @Test
    fun `findImage locates template and tolerates brightness shift`() {
        val w = 64
        val h = 64
        val bg = argb(120, 120, 120)
        val base = IntArray(w * h) { bg }
        val tw = 10
        val th = 8
        val tplPx = IntArray(tw * th)
        for (y in 0 until th) {
            for (x in 0 until tw) {
                tplPx[y * tw + x] =
                    if ((x + y) % 3 == 0) argb(30, 200, 90) else argb(220, 40, 60)
            }
        }
        val ox = 21
        val oy = 17
        for (y in 0 until th) {
            for (x in 0 until tw) {
                base[(oy + y) * w + (ox + x)] = tplPx[y * tw + x]
            }
        }
        val frame = SjRgbImage(base, w, h)
        val tpl = SjRgbImage(tplPx, tw, th)
        val hit = SjPixelMatch.findImage(frame, tpl, threshold = 0.85f)
        assertNotNull(hit)
        assertTrue(hit.score >= 0.85f, "score=${hit.score}")
        assertTrue(kotlin.math.abs(hit.centerX - (ox + tw / 2)) <= 3)
        assertTrue(kotlin.math.abs(hit.centerY - (oy + th / 2)) <= 3)

        // 整体亮度降 25%，ZNCC 抗线性亮度偏移仍应命中
        val dim = IntArray(w * h) { i ->
            val c = base[i]
            argb(
                (((c shr 16) and 0xFF) * 0.75f).toInt(),
                (((c shr 8) and 0xFF) * 0.75f).toInt(),
                ((c and 0xFF) * 0.75f).toInt(),
            )
        }
        val dimHit = SjPixelMatch.findImage(SjRgbImage(dim, w, h), tpl, threshold = 0.85f)
        assertNotNull(dimHit)
        assertTrue(dimHit.score >= 0.85f)
    }

    @Test
    fun `findImages returns every separated match`() {
        val w = 96
        val h = 48
        val tw = 10
        val th = 8
        val tplPx = IntArray(tw * th) { i -> if (i % 3 == 0) argb(30, 200, 90) else argb(220, 40, 60) }
        val base = IntArray(w * h) { argb(120, 120, 120) }
        val spots = listOf(5 to 5, 35 to 20, 70 to 8)
        for ((ox, oy) in spots) {
            for (y in 0 until th) {
                for (x in 0 until tw) {
                    base[(oy + y) * w + ox + x] = tplPx[y * tw + x]
                }
            }
        }
        val frame = SjRgbImage(base, w, h)
        val tpl = SjRgbImage(tplPx, tw, th)

        val hits = SjPixelMatch.findImages(frame, tpl, threshold = 0.85f, maxResults = 8)
        assertTrue(hits.size >= 3, "hits=${hits.size}")
        assertTrue(hits.zipWithNext().all { it.first.score >= it.second.score }, "未按分数降序")
        for (hit in hits.take(3)) {
            assertTrue(hit.score >= 0.85f, "score=${hit.score}")
            assertTrue(
                spots.any { (ox, oy) ->
                    kotlin.math.abs(hit.left - ox) <= 2 && kotlin.math.abs(hit.top - oy) <= 2
                },
                "命中不在预设位置：$hit",
            )
        }
        // maxResults 生效
        assertEquals(2, SjPixelMatch.findImages(frame, tpl, threshold = 0.85f, maxResults = 2).size)
        // findImage 与多目标接口同口径：就是第一命中
        val single = SjPixelMatch.findImage(frame, tpl, threshold = 0.85f)
        assertNotNull(single)
        assertEquals(hits[0].left, single.left)
        assertEquals(hits[0].top, single.top)
        assertEquals(hits[0].score, single.score, 0.0001f)
    }

    @Test
    fun `anchors and region parse`() {
        val hit = SjPixelHit(10, 20, 50, 60, 0.9f, 1L)
        assertEquals(10 to 20, SjPixelMatch.anchorPoint(hit, SjPixelMatch.ANCHOR_TOP_LEFT))
        assertEquals(30 to 20, SjPixelMatch.anchorPoint(hit, SjPixelMatch.ANCHOR_TOP))
        assertEquals(50 to 60, SjPixelMatch.anchorPoint(hit, SjPixelMatch.ANCHOR_BOTTOM_RIGHT))
        assertEquals(30 to 40, SjPixelMatch.anchorPoint(hit, SjPixelMatch.ANCHOR_CENTER))
        val r = SjPixelRegion.parse("10,20,30,40")
        assertEquals(0.1f, r.x)
        assertEquals(0.4f, r.h)
        assertEquals("10,20,30,40", SjPixelRegion.format(r))
    }

    @Test
    fun `legacy rule spec stays pixel off`() {
        val legacy = """{"packageName":"com.demo","text":"跳过"}"""
        val spec = Json { ignoreUnknownKeys = true }.decodeFromString(SjRuleSpec.serializer(), legacy)
        assertFalse(spec.hasPixel)
        assertFalse(spec.pixelEnabled)
        assertEquals(SjPixelMatch.PIXEL_OFF, spec.pixelMode)
        assertEquals(SjPixelMatch.ANCHOR_CENTER, spec.pixelAnchor)
        // 1.8.2c 多目标字段全默认，旧规则零迁移
        assertEquals(0, spec.pixelMatchIndex)
        assertEquals(1, spec.pixelMinMatches)
        assertEquals(SjPixelMatch.ORDER_SCORE, spec.pixelMatchOrder)
    }

    @Test
    fun `orderHits supports score and reading order`() {
        // 底部分数最高、右上其次、左上最低
        val bottom = SjPixelHit(0, 100, 20, 120, 0.99f, 0L)
        val right = SjPixelHit(80, 10, 100, 30, 0.90f, 0L)
        val left = SjPixelHit(10, 12, 30, 32, 0.85f, 0L)
        val input = listOf(bottom, right, left)
        assertEquals(listOf(bottom, right, left), SjPixelMatch.orderHits(input, SjPixelMatch.ORDER_SCORE))
        // 阅读顺序：先上行（left 在 right 前），再下行
        assertEquals(listOf(left, right, bottom), SjPixelMatch.orderHits(input, SjPixelMatch.ORDER_READING))
    }

    @Test
    fun `multi match rule validation and summary`() {
        val base = SjRuleSpec(
            packageName = "com.demo",
            pixelEnabled = true,
            pixelMode = SjPixelMatch.PIXEL_IMAGE,
            pixelTemplate = "tpl.png",
        )
        assertTrue(base.validate().isEmpty())
        val bad = base.copy(pixelMatchIndex = 3, pixelMinMatches = 2)
        assertTrue(bad.validate().any { it.contains("第几个命中") })
        val outOfRange = base.copy(pixelMinMatches = 21)
        assertTrue(outOfRange.validate().any { it.contains("最少命中数") })
        val ok = base.copy(pixelMatchIndex = 1, pixelMinMatches = 2, pixelMatchOrder = SjPixelMatch.ORDER_READING)
        assertTrue(ok.validate().isEmpty())
        assertTrue(ok.summary().contains("第 2 个"))
        assertTrue(ok.summary().contains("至少 2 个"))
        assertTrue(ok.summary().contains("屏幕顺序"))
    }
}
