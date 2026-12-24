package app.shanjing.vision

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SjOcrPostProcessTest {
    @Test
    fun `db post process detects single text region`() {
        val w = 64
        val h = 32
        val prob = FloatArray(w * h) { 0.05f }
        for (y in 8 until 24) {
            for (x in 10 until 54) {
                prob[y * w + x] = 0.95f
            }
        }
        val boxes = SjOcrPostProcess.boxesFromBitmap(prob, w, h, unclipRatio = 0.2f)
        assertEquals(1, boxes.size)
        val b = boxes[0].quad.bounds()
        assertTrue(b[0] in 8f..12f, "left=${b[0]}")
        assertTrue(b[1] in 6f..10f, "top=${b[1]}")
        assertTrue(b[2] in 52f..56f, "right=${b[2]}")
        assertTrue(b[3] in 22f..26f, "bottom=${b[3]}")
        assertTrue(boxes[0].score > 0.9f)
    }

    @Test
    fun `ctc greedy decode merges repeats and skips blank`() {
        val keys = listOf("你", "好", "闪", "净")
        val classes = keys.size + 1
        val steps = 7
        val logits = FloatArray(steps * classes)
        // blank, 你, 你, 好, blank, 闪, 净
        val seq = intArrayOf(0, 1, 1, 2, 0, 3, 4)
        for (t in 0 until steps) logits[t * classes + seq[t]] = 0.9f
        val out = SjOcrPostProcess.ctcDecode(logits, steps, classes, keys)
        assertEquals("你好闪净", out.text)
        assertTrue(out.score > 0.85f)
    }

    @Test
    fun `unclip expands rectangle`() {
        val q = SjOcrQuad(floatArrayOf(10f, 10f, 40f, 10f, 40f, 20f, 10f, 20f))
        val e = SjOcrPostProcess.unclip(q, 1.6f)
        val b = e.bounds()
        assertTrue(b[0] < 10f && b[1] < 10f && b[2] > 40f && b[3] > 20f, "bounds=$b")
    }

    @Test
    fun `crop quad reads argb as bgr nhwc`() {
        val img = SjRgbImage(IntArray(4 * 4) { 0xFFFF0000.toInt() }, 4, 4) // 纯红 ARGB
        val q = SjOcrQuad(floatArrayOf(0f, 0f, 4f, 0f, 4f, 4f, 0f, 4f))
        val crop = SjOcrPostProcess.cropQuadToBgr(img, q, outHeight = 4, maxWidth = 16)
        assertEquals(4, crop?.width)
        assertEquals(4, crop?.height)
        val bgr = crop!!.bgr
        assertTrue(bgr[0] < 0.01f && bgr[1] < 0.01f && bgr[2] > 0.99f, "first pixel=$bgr[0..2]")
    }

    @Test
    fun `normalize bgr to nchw matches official formula`() {
        val bgr = floatArrayOf(0.5f, 0.5f, 0.5f)
        val out =
            SjOcrPostProcess.normalizeBgrToNchw(
                bgr, 1,
                floatArrayOf(0.5f, 0.5f, 0.5f),
                floatArrayOf(2f, 2f, 2f),
            )
        assertEquals(0f, out[0], 0.0001f)
        assertEquals(0f, out[1], 0.0001f)
        assertEquals(0f, out[2], 0.0001f)
    }
}
