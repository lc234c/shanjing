/*
 * 闪净 —— 自有 OCR 引擎（1.8.2b M2）
 *
 * 使用 Paddle-Lite v2.13-rc（Apache-2.0）的公开 Java 绑定加载用户主动导入的
 * PaddleOCR .nb 模型（det.nb / rec.nb / keys.txt 必需，cls.nb 可选）：
 *   · 模型不打包进 APK，导入后解压到应用私有目录 ocr_models/<lang>/；
 *   · 默认关闭，导入后仍需用户在设置页选定模型并开启 OCR 证据；
 *   · cls.nb 存在时才加载并启用 180° 方向纠正，缺失不影响 OCR 可用性；
 *   · 所有 JNI 调用串行化，切换模型先释放旧 predictor；
 *   · 整屏截图只在内存推理，不落盘、不上传。
 *
 * 预处理参数对齐 PaddleOCR 官方 deploy/android_demo：
 *   det max_side_len=960、32 对齐、mean={0.485,0.456,0.406}、scale=1/{0.229,0.224,0.225}；
 *   rec 高 48、宽动态 ≤320、mean=0.5、scale=2；cls 3×48×175、mean=0.5、scale=2；BGR NHWC→NCHW。
 */
package app.shanjing.vision

import android.content.Context
import android.net.Uri
import com.baidu.paddle.lite.MobileConfig
import com.baidu.paddle.lite.PaddlePredictor
import com.baidu.paddle.lite.PowerMode
import com.baidu.paddle.lite.Tensor
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

data class SjOcrLine(
    val text: String,
    val score: Float,
    val quad: SjOcrQuad,
)

object SjOcrEngine {
    private const val DET_MAX_SIDE = 960
    private const val REC_HEIGHT = 48
    private const val REC_MAX_WIDTH = 320
    private const val CLS_HEIGHT = 48
    private const val CLS_WIDTH = 175
    private const val MAX_ZIP_BYTES = 48L * 1024 * 1024
    private const val MAX_ENTRY_BYTES = 24L * 1024 * 1024
    private val DET_MEAN = floatArrayOf(0.485f, 0.456f, 0.406f)
    private val DET_SCALE = floatArrayOf(1f / 0.229f, 1f / 0.224f, 1f / 0.225f)
    private val REC_MEAN = floatArrayOf(0.5f, 0.5f, 0.5f)
    private val REC_SCALE = floatArrayOf(2f, 2f, 2f)
    private val CLS_MEAN = floatArrayOf(0.5f, 0.5f, 0.5f)
    private val CLS_SCALE = floatArrayOf(2f, 2f, 2f)

    /** 方向分类阈值：与 PaddleOCR use_angle_cls 的 cls_thresh=0.9 同口径。 */
    private const val CLS_THRESHOLD = 0.9f
    private const val CLS_FLIP_LABEL = 1

    /**
     * 模型包必备文件。
     *
     * cls.nb 不在这里：官方 ch_ppocr_mobile_v2.0 的 det/rec 组合就够跑通，
     * 方向分类只是锦上添花（横屏/倒置文本）。要求它会让只有 det+rec 的模型包
     * 直接判为「缺文件」，而推理链路本来就没用 cls。
     */
    private val REQUIRED = setOf("det.nb", "rec.nb", "keys.txt")

    /** 可选文件：存在即加载，用于 180° 方向纠正。 */
    private const val CLS_FILE = "cls.nb"

    @Volatile private var diagnostic = "未导入 OCR 模型"

    private var det: PaddlePredictor? = null
    private var rec: PaddlePredictor? = null
    private var cls: PaddlePredictor? = null
    private var keys: List<String> = emptyList()
    private var loadedLang = ""

    fun diagnostic(): String = diagnostic

    fun activeModel(): String = loadedLang

    fun modelsDir(): File = SjVisionStore.modelsDir()

    fun availableModels(): List<String> =
        runCatching {
            modelsDir().listFiles { f -> f.isDirectory && REQUIRED.all { n -> f.resolve(n).exists() } }
                ?.map { it.name }
                ?.sorted()
                ?: emptyList()
        }.getOrDefault(emptyList())

    fun modelReady(lang: String): Boolean {
        if (lang.isBlank()) return false
        val dir = modelsDir().resolve(lang)
        return REQUIRED.all { dir.resolve(it).exists() }
    }

    /** 导入用户选择的 OCR 模型 zip，校验结构与 .nb 魔数后落到私有目录。 */
    @Synchronized
    fun importZip(
        context: Context,
        uri: Uri,
    ): String {
        val tmp = File(modelsDir(), ".import_${System.currentTimeMillis()}")
        try {
            if (!tmp.mkdirs()) return "无法创建临时目录"
            var total = 0L
            val entries = mutableSetOf<String>()
            var lang = ""
            val stream = context.contentResolver.openInputStream(uri) ?: return "无法打开模型文件"
            ZipInputStream(stream).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory) {
                        val name = entry.name.substringAfterLast('/')
                        if (name in REQUIRED || name == CLS_FILE) {
                            if (name == "keys.txt") {
                                val raw = zis.readBytes()
                                total += raw.size
                                val text = raw.toString(Charsets.UTF_8)
                                if (total > MAX_ZIP_BYTES) return "模型包过大"
                                val lines = text.lineSequence().map { it.trimEnd('\r') }.toList()
                                lang = if (lines.size > 1000) "zh" else "en"
                                File(tmp, name).writeText(text, Charsets.UTF_8)
                            } else {
                                val buf = ByteArray(16 * 1024)
                                val out = FileOutputStream(File(tmp, name))
                                var count = 0L
                                try {
                                    while (true) {
                                        val n = zis.read(buf)
                                        if (n < 0) break
                                        count += n
                                        total += n
                                        if (count > MAX_ENTRY_BYTES || total > MAX_ZIP_BYTES) {
                                            return "模型包过大或已损坏"
                                        }
                                        out.write(buf, 0, n)
                                    }
                                } finally {
                                    out.close()
                                }
                                // Paddle-Lite naive_buffer 魔数：02 00 'v'
                                val head = File(tmp, name).readBytes().copyOfRange(0, minOf(3, count.toInt()))
                                if (head.size < 3 || head[0] != 2.toByte() || head[2] != 'v'.code.toByte()) {
                                    return "$name 不是有效的 Paddle-Lite .nb 模型"
                                }
                            }
                            entries += name
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
            val missing = REQUIRED - entries
            if (missing.isNotEmpty()) {
                return "模型包缺少：${missing.joinToString("、")}"
            }
            val target = File(modelsDir(), lang)
            val backup = File(modelsDir(), ".bak_${lang}_${System.currentTimeMillis()}")
            if (target.exists() && !target.renameTo(backup)) return "旧模型占用中，请稍后重试"
            if (!tmp.renameTo(target)) {
                if (backup.exists()) backup.renameTo(target)
                return "写入模型失败"
            }
            if (backup.exists()) backup.deleteRecursively()
            if (loadedLang == lang) {
                // 同一语言被重新导入，释放旧实例，下次识别时重载
                releaseLocked()
            }
            val clsNote = if (CLS_FILE in entries) "，含方向纠正" else "，无 cls.nb（方向纠正关闭）"
            diagnostic = "已导入 $lang 模型（${entries.size} 个文件$clsNote）"
            return "OK:$lang"
        } catch (t: Throwable) {
            diagnostic = "导入失败：${t.javaClass.simpleName}"
            return "导入失败：${t.javaClass.simpleName}"
        } finally {
            if (tmp.exists()) tmp.deleteRecursively()
        }
    }

    /** 切换并加载模型；串行执行，失败时保留原模型状态并返回原因。 */
    @Synchronized
    fun activate(lang: String): String {
        if (lang.isBlank()) return "未选择模型"
        if (!modelReady(lang)) return "缺少 $lang 模型文件"
        if (loadedLang == lang && det != null && rec != null) return "OK"
        val dir = modelsDir().resolve(lang)
        val newKeys =
            runCatching { dir.resolve("keys.txt").readLines().map { it.trimEnd('\r') } }
                .getOrElse { return "字符表读取失败" }
        if (newKeys.isEmpty()) return "字符表为空"
        val newDet =
            runCatching { createPredictor(dir.resolve("det.nb").absolutePath) }.getOrNull()
                ?: return "检测模型加载失败（det.nb）"
        val newRec =
            runCatching { createPredictor(dir.resolve("rec.nb").absolutePath) }.getOrNull()
                ?: return "识别模型加载失败（rec.nb）"
        // cls.nb 可选：没有就少一路方向纠正，有但加载失败也不能拖垮 det/rec
        val newCls =
            if (dir.resolve(CLS_FILE).exists()) {
                runCatching { createPredictor(dir.resolve(CLS_FILE).absolutePath) }.getOrNull()
            } else {
                null
            }
        releaseLocked()
        det = newDet
        rec = newRec
        cls = newCls
        keys = newKeys
        loadedLang = lang
        val clsNote = if (newCls != null) " · 方向纠正开" else " · 无 cls.nb"
        diagnostic = "已加载 $lang OCR 模型 · ${newKeys.size} 字表$clsNote"
        return "OK"
    }

    fun deleteModel(lang: String): Boolean =
        synchronized(this) {
            if (lang == loadedLang) releaseLocked()
            runCatching { modelsDir().resolve(lang).deleteRecursively() }.getOrDefault(false)
        }

    private fun createPredictor(path: String): PaddlePredictor {
        val config =
            MobileConfig().apply {
                setModelFromFile(path)
                setThreads(2)
                setPowerMode(PowerMode.LITE_POWER_HIGH)
            }
        return PaddlePredictor.createPaddlePredictor(config)
    }

    @Synchronized
    fun release() {
        releaseLocked()
        diagnostic = "已释放 OCR 模型"
    }

    private fun releaseLocked() {
        // PaddlePredictor.clear() 为 protected，置空引用交给 finalize 释放 native 实例
        det = null
        rec = null
        cls = null
        keys = emptyList()
        loadedLang = ""
    }

    /**
     * 对一帧执行 det +（可选 cls）+ rec。region 非空时只返回框中心落在区域内的行。
     * 返回空列表表示未识别到文字；诊断信息可通过 diagnostic() 读取。
     */
    @Synchronized
    fun recognize(
        frame: SjVisionFrame,
        region: SjPixelRegion? = null,
    ): List<SjOcrLine> {
        val detPredictor = det
        val recPredictor = rec
        if (detPredictor == null || recPredictor == null || keys.isEmpty()) {
            diagnostic = "OCR 模型未加载"
            return emptyList()
        }
        val clsPredictor = cls
        val start = System.currentTimeMillis()
        val detOut = inferDet(detPredictor, frame) ?: return emptyList()
        val (prob, dw, dh) = detOut
        val boxes =
            SjOcrPostProcess.boxesFromBitmap(prob, dw, dh)
        if (boxes.isEmpty()) {
            diagnostic = "OCR 未检测到文字框 · ${System.currentTimeMillis() - start}ms"
            return emptyList()
        }
        val out = ArrayList<SjOcrLine>(min(boxes.size, 24))
        var covered = 0
        var flipped = 0
        for (box in boxes.take(24)) {
            val crop = SjOcrPostProcess.cropQuadToBgr(frame.image, box.quad) ?: continue
            // 倒置文本（横屏手机倒拿、部分游戏 HUD）在这里翻回来；没 cls.nb 就跳过
            val oriented =
                if (clsPredictor != null && shouldRotate(clsPredictor, crop)) {
                    flipped++
                    SjOcrPostProcess.rotate180(crop)
                } else {
                    crop
                }
            val text = inferRec(recPredictor, oriented) ?: continue
            if (text.text.isEmpty()) continue
            val line = SjOcrLine(text.text, text.score, box.quad)
            covered++
            if (region != null && !region.containsQuad(box.quad, dw, dh)) continue
            out += line
        }
        val flipNote = if (flipped > 0) " · 翻转 $flipped 行" else ""
        diagnostic = "OCR 识别 ${covered} 行$flipNote · ${System.currentTimeMillis() - start}ms"
        return out
    }

    /** cls 判定为倒置且置信度足够时才真正翻转，拿不准一律按原方向走。 */
    private fun shouldRotate(
        predictor: PaddlePredictor,
        crop: SjOcrRecInput,
    ): Boolean {
        val (label, score) = inferCls(predictor, crop) ?: return false
        return label == CLS_FLIP_LABEL && score >= CLS_THRESHOLD
    }

    /**
     * 方向分类推理：输出 2 类概率 [正向, 倒置]。
     * 先按模型自带的 H/W 填，填不进去再退回官方 3×48×175。
     */
    private fun inferCls(
        predictor: PaddlePredictor,
        crop: SjOcrRecInput,
    ): Pair<Int, Float>? {
        val input = predictor.getInput(0)
        var h = CLS_HEIGHT
        var w = CLS_WIDTH
        runCatching {
            val shape = input.shape()
            if (shape.size >= 4) {
                if (shape[2] > 0) h = shape[2].toInt()
                if (shape[3] > 0) w = shape[3].toInt()
            }
        }
        var ok = fillCls(input, crop, h, w)
        if (!ok && (h != CLS_HEIGHT || w != CLS_WIDTH)) {
            ok = fillCls(input, crop, CLS_HEIGHT, CLS_WIDTH)
        }
        if (!ok) {
            diagnostic = "cls 输入填充失败"
            return null
        }
        if (!predictor.run()) {
            diagnostic = "cls 推理失败"
            return null
        }
        val probs = runCatching { predictor.getOutput(0).floatData }.getOrNull()
        if (probs == null || probs.isEmpty()) {
            diagnostic = "cls 输出异常"
            return null
        }
        var best = 0
        for (i in probs.indices) if (probs[i] > probs[best]) best = i
        return best to probs[best]
    }

    private fun fillCls(
        input: Tensor,
        crop: SjOcrRecInput,
        h: Int,
        w: Int,
    ): Boolean {
        val resized = SjOcrPostProcess.clsInput(crop, h, w)
        val data = SjOcrPostProcess.normalizeBgrToNchw(resized, h * w, CLS_MEAN, CLS_SCALE)
        return input.resize(longArrayOf(1, 3, h.toLong(), w.toLong())) && input.setData(data)
    }

    private fun inferDet(
        predictor: PaddlePredictor,
        frame: SjVisionFrame,
    ): Triple<FloatArray, Int, Int>? {
        val input = predictor.getInput(0)
        var (dw, dh) = detSize(frame.sourceWidth, frame.sourceHeight)
        var bgr = SjOcrPostProcess.resizeBgrNhwc(frame.image.pixels, frame.image.width, frame.image.height, dw, dh)
        var data = SjOcrPostProcess.normalizeBgrToNchw(bgr, dw * dh, DET_MEAN, DET_SCALE)
        if (!input.resize(longArrayOf(1, 3, dh.toLong(), dw.toLong())) || !input.setData(data)) {
            val shape = runCatching { input.shape() }.getOrNull()
            val fh = shape?.getOrNull(2)?.toInt()?.takeIf { it > 0 } ?: 0
            val fw = shape?.getOrNull(3)?.toInt()?.takeIf { it > 0 } ?: 0
            if (fh <= 0 || fw <= 0) {
                diagnostic = "det 输入尺寸协商失败"
                return null
            }
            dh = fh; dw = fw
            bgr = SjOcrPostProcess.resizeBgrNhwc(frame.image.pixels, frame.image.width, frame.image.height, dw, dh)
            data = SjOcrPostProcess.normalizeBgrToNchw(bgr, dw * dh, DET_MEAN, DET_SCALE)
            if (!input.resize(longArrayOf(1, 3, dh.toLong(), dw.toLong())) || !input.setData(data)) {
                diagnostic = "det 输入填充失败"
                return null
            }
        }
        if (!predictor.run()) {
            diagnostic = "det 推理失败"
            return null
        }
        val output = predictor.getOutput(0)
        val shape = output.shape()
        val prob = output.floatData
        if (shape.size < 4 || prob.size < shape[2] * shape[3]) {
            diagnostic = "det 输出形状异常"
            return null
        }
        return Triple(prob, shape[3].toInt(), shape[2].toInt())
    }

    private fun inferRec(
        predictor: PaddlePredictor,
        crop: SjOcrRecInput,
    ): SjOcrText? {
        val input = predictor.getInput(0)
        var w = crop.width
        var h = crop.height
        var bgr = crop.bgr
        var ok = input.resize(longArrayOf(1, 3, h.toLong(), w.toLong()))
        if (!ok) {
            // 模型固定宽度时右侧补 0 到 320
            w = REC_MAX_WIDTH
            h = REC_HEIGHT
            val padded = FloatArray(w * h * 3)
            val copyW = min(crop.width, w)
            val copyH = min(crop.height, h)
            for (y in 0 until copyH) {
                System.arraycopy(crop.bgr, y * crop.width * 3, padded, y * w * 3, copyW * 3)
            }
            bgr = padded
            ok = input.resize(longArrayOf(1, 3, h.toLong(), w.toLong()))
        }
        if (!ok) return null
        val data = SjOcrPostProcess.normalizeBgrToNchw(bgr, w * h, REC_MEAN, REC_SCALE)
        if (!input.setData(data) || !predictor.run()) return null
        val output = predictor.getOutput(0)
        val shape = output.shape()
        val logits = output.floatData
        if (shape.size < 3) return null
        val steps = shape[1].toInt()
        val classes = shape[2].toInt()
        return SjOcrPostProcess.ctcDecode(logits, steps, classes, keys)
    }

    /** 与 PaddleOCR DetResizeImg 一致：最长边 ≤960，宽高向下对齐 32 的倍数，最小 32。 */
    private fun detSize(
        srcW: Int,
        srcH: Int,
    ): Pair<Int, Int> {
        val maxWh = maxOf(srcW, srcH)
        val ratio = if (maxWh > DET_MAX_SIDE) DET_MAX_SIDE.toFloat() / maxWh else 1f
        var w = (srcW * ratio).toInt()
        var h = (srcH * ratio).toInt()
        w = if (w % 32 == 0) w else max(32, (w / 32) * 32)
        h = if (h % 32 == 0) h else max(32, (h / 32) * 32)
        return w to h
    }
}

private fun SjPixelRegion.containsQuad(
    quad: SjOcrQuad,
    detW: Int,
    detH: Int,
): Boolean {
    val b = quad.bounds()
    val cx = (b[0] + b[2]) * 0.5f / detW.coerceAtLeast(1)
    val cy = (b[1] + b[3]) * 0.5f / detH.coerceAtLeast(1)
    return cx in x..(x + w) && cy in y..(y + h)
}
