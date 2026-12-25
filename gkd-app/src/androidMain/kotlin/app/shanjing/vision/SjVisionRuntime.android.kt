/*
 * 闪净 —— 自有视觉识别运行时（1.8.2a M1）
 *
 * 把 M0 帧提供器 / M3 通道与 M1 纯 Kotlin 匹配串起来：
 *   · 一次事件只取一帧，同帧多条像素规则共享，节流默认 800ms；
 *   · 仅在节点树未命中且用户主动开启视觉识别时才抓帧；
 *   · 匹配结果接进明鉴强/弱身份分级与 SjMatchLog trace；
 *   · 模板小块只存应用私有目录，整屏位图不落盘。
 */
package app.shanjing.vision

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import li.gkd.app.sjrule.SjMatcher
import li.gkd.app.sjrule.SjMatchLog
import li.gkd.app.sjrule.SjStrength
import li.gkd.app.sjrule.SjRuleSpec
import li.gkd.app.sjrule.SjScreen

/** 一帧可供多条规则共享的像素数据。 */
data class SjVisionFrame(
    val image: SjRgbImage,
    val sourceWidth: Int,
    val sourceHeight: Int,
    val screen: SjScreen,
    val costMs: Long,
    val channel: String,
) {
    /** 把命中框从帧坐标折算成屏幕坐标。 */
    fun toScreen(hit: SjPixelHit): SjPixelHit {
        val sx = screen.width.toFloat() / sourceWidth.coerceAtLeast(1)
        val sy = screen.height.toFloat() / sourceHeight.coerceAtLeast(1)
        if (sx == 1f && sy == 1f) return hit
        return SjPixelHit(
            (hit.left * sx).toInt(),
            (hit.top * sy).toInt(),
            (hit.right * sx).toInt().coerceAtMost(screen.width),
            (hit.bottom * sy).toInt().coerceAtMost(screen.height),
            hit.score,
            hit.costMs,
        )
    }
}

object SjVisionRuntime {
    @Volatile private var lastCaptureAt = 0L
    @Volatile private var lastDiagnostic = "视觉识别未启用"

    fun diagnostic(): String = lastDiagnostic

    fun resetThrottle() {
        lastCaptureAt = 0L
    }

    /** 取一帧共享像素数据；受节流控制，未启用或失败返回 null。 */
    suspend fun acquireFrame(
        service: AccessibilityService,
        screen: SjScreen,
    ): SjVisionFrame? {
        val cfg = SjVisionStore.snapshot()
        if (!cfg.visionEnabled) return null
        val channelLabel = cfg.effectiveChannelName(li.gkd.app.settings.SettingsRepository.settings.value.useA11y)
        val now = System.currentTimeMillis()
        if (now - lastCaptureAt < cfg.frameIntervalMs.coerceAtLeast(200L)) return null
        val start = now
        val bitmap = SjPrivilegeChannel.capture(service, fresh = false)
        if (bitmap == null || bitmap.isRecycled) {
            lastDiagnostic = "取帧失败（通道 $channelLabel）· ${SjFrameProvider.diagnostic()}"
            SjMatchLog.record(
                SjMatcher.pixelDetail(
                    spec = SjRuleSpec(packageName = "vision", pixelEnabled = true, pixelMode = SjPixelMatch.PIXEL_IMAGE),
                    score = 0f,
                    strength = SjStrength.NONE,
                    costMs = System.currentTimeMillis() - start,
                    reason = "没抓到帧：$channelLabel 通道不可用",
                    appId = "vision",
                    activityName = null,
                    channel = "vision",
                )
            )
            return null
        }
        return try {
            val w = bitmap.width
            val h = bitmap.height
            @Suppress("DEPRECATION")
            val pixels = IntArray(w * h)
            bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
            lastCaptureAt = System.currentTimeMillis()
            val cost = lastCaptureAt - start
            lastDiagnostic = "取帧成功 · $channelLabel · ${w}×${h} · ${cost}ms"
            SjVisionFrame(SjRgbImage(pixels, w, h), w, h, screen, cost, channelLabel)
        } catch (t: Throwable) {
            lastDiagnostic = "读取像素失败：${t.javaClass.simpleName}"
            null
        } finally {
            // 只有在是自己新建的副本时才回收；缓存帧由 SjFrameProvider 管理。
            if (bitmap !== SjFrameProvider.cached()) {
                runCatching { bitmap.recycle() }
            }
        }
    }

    /**
     * 在一帧上跑一条像素规则，并把结果写进明鉴 trace。
     * 命中返回屏幕坐标下的框与分数；未命中返回 null。
     */
    fun matchPixel(
        frame: SjVisionFrame,
        spec: SjRuleSpec,
        appId: String,
        activityName: String?,
        channel: String = "rule",
        stepNo: Int = 0,
    ): SjPixelHit? {
        val cfg = SjVisionStore.snapshot()
        if (!cfg.visionEnabled || !spec.hasPixel) return null
        val region = SjPixelRegion.parse(spec.pixelRegion)
        var matchNote = ""
        val raw =
            when (spec.pixelMode) {
                SjPixelMatch.PIXEL_IMAGE -> {
                    val template = loadTemplate(spec.pixelTemplate.orEmpty())
                    if (template == null) {
                        recordMiss(spec, "找不到模板小块 ${spec.pixelTemplate}", appId, activityName, channel, stepNo)
                        return null
                    }
                    // 1.8.2c：一次扫描出所有过阈目标，按规则口径排序后取第 N 个；一帧仍只点一个目标
                    val minMatches = spec.pixelMinMatches.coerceIn(1, SjPixelMatch.MAX_MATCH_RESULTS)
                    val index = spec.pixelMatchIndex.coerceIn(0, SjPixelMatch.MAX_MATCH_RESULTS - 1)
                    val limit = minOf(SjPixelMatch.MAX_MATCH_RESULTS, maxOf(index + 1, minMatches))
                    val hits =
                        SjPixelMatch.findImages(
                            frame.image, template, region,
                            threshold = spec.pixelSimilarity.coerceIn(0.3f, 1f),
                            edgeMode = spec.pixelEdgeMode,
                            maxResults = limit,
                        )
                    if (hits.size < minMatches) {
                        recordMiss(
                            spec,
                            "只找到 ${hits.size} 个匹配（需要至少 $minMatches 个）",
                            appId, activityName, channel, stepNo,
                        )
                        return null
                    }
                    val chosen = SjPixelMatch.orderHits(hits, spec.pixelMatchOrder).getOrNull(index)
                    if (chosen == null) {
                        recordMiss(spec, "第 ${index + 1} 个匹配不存在", appId, activityName, channel, stepNo)
                        return null
                    }
                    val orderName = if (spec.pixelMatchOrder == SjPixelMatch.ORDER_READING) "屏幕顺序" else "分数"
                    matchNote = " · 第 ${index + 1}/${hits.size} 个（$orderName）"
                    chosen
                }
                SjPixelMatch.PIXEL_COLOR -> {
                    val color = spec.pixelColor
                    if (color == null) {
                        recordMiss(spec, "未设置找色目标", appId, activityName, channel, stepNo)
                        return null
                    }
                    SjPixelMatch.findColor(
                        frame.image, color, spec.pixelTolerance, region,
                    )
                }
                SjPixelMatch.PIXEL_OCR -> return matchOcr(frame, spec, region, appId, activityName, channel, stepNo)
                else -> null
            }
        val strong = spec.pixelSimilarity.coerceIn(0.3f, 1f)
        val weak = cfg.weakThreshold.coerceIn(0.2f, strong)
        if (raw == null) {
            recordMiss(spec, "分数不足或未找到（强门槛 $strong）", appId, activityName, channel, stepNo)
            return null
        }
        val strength = SjMatcher.pixelStrength(raw.score, strong, weak)
        val hit = frame.toScreen(raw)
        val reason =
            when (strength) {
                SjStrength.STRONG -> "像素强身份 ${"%.2f".format(raw.score)} · ${raw.costMs}ms"
                SjStrength.WEAK -> "像素弱身份 ${"%.2f".format(raw.score)} · ${raw.costMs}ms"
                SjStrength.NONE -> "像素分数不足 ${"%.2f".format(raw.score)}"
            }
        SjMatchLog.record(
            SjMatcher.pixelDetail(
                spec, raw.score, strength, raw.costMs, "$reason$matchNote",
                appId, activityName, channel, stepNo,
            )
        )
        return if (strength == SjStrength.NONE) null else hit
    }

    /** 1.8.2b M2：OCR 文字证据，命中后按九宫格锚点点击对应文本框。 */
    private fun matchOcr(
        frame: SjVisionFrame,
        spec: SjRuleSpec,
        region: SjPixelRegion,
        appId: String,
        activityName: String?,
        channel: String,
        stepNo: Int,
    ): SjPixelHit? {
        val cfg = SjVisionStore.snapshot()
        if (!cfg.ocrEnabled) {
            recordMiss(spec, "OCR 证据未开启", appId, activityName, channel, stepNo)
            return null
        }
        val target = spec.pixelOcrText?.trim().orEmpty()
        if (target.isEmpty()) {
            recordMiss(spec, "未填写 OCR 文字条件", appId, activityName, channel, stepNo)
            return null
        }
        if (cfg.ocrModel.isBlank()) {
            recordMiss(spec, "未选择 OCR 模型", appId, activityName, channel, stepNo)
            return null
        }
        if (SjOcrEngine.activeModel() != cfg.ocrModel) {
            val status = SjOcrEngine.activate(cfg.ocrModel)
            if (status != "OK") {
                recordMiss(spec, "OCR 模型加载失败：$status", appId, activityName, channel, stepNo)
                return null
            }
        }
        val start = System.currentTimeMillis()
        val lines = SjOcrEngine.recognize(frame, region)
        val cost = System.currentTimeMillis() - start
        val exact = target.startsWith("=")
        val needle = if (exact) target.drop(1).trim() else target
        val hitLine =
            lines.firstOrNull { line ->
                if (needle.isEmpty()) false
                else if (exact) line.text.equals(needle, ignoreCase = true)
                else line.text.contains(needle, ignoreCase = true)
            }
        if (hitLine == null) {
            val preview = lines.joinToString(" / ") { it.text }.take(80)
            recordMiss(
                spec,
                "OCR 未命中「$target」${if (preview.isEmpty()) "" else " · 识别到 $preview"}",
                appId, activityName, channel, stepNo,
            )
            return null
        }
        val score = hitLine.score.coerceIn(0f, 1f)
        val strength =
            when {
                score >= 0.75f -> SjStrength.STRONG
                score >= 0.50f -> SjStrength.WEAK
                else -> SjStrength.NONE
            }
        val b = hitLine.quad.bounds()
        val sx = frame.sourceWidth.toFloat() / maxOf(1, frame.image.width)
        val sy = frame.sourceHeight.toFloat() / maxOf(1, frame.image.height)
        val hit =
            SjPixelHit(
                (b[0] * sx).toInt(),
                (b[1] * sy).toInt(),
                (b[2] * sx).toInt().coerceAtMost(frame.sourceWidth),
                (b[3] * sy).toInt().coerceAtMost(frame.sourceHeight),
                score,
                cost,
            )
        val reason =
            "OCR「${hitLine.text.take(24)}」${"%.2f".format(score)} · ${cost}ms"
        SjMatchLog.record(
            SjMatcher.pixelDetail(spec, score, strength, cost, reason, appId, activityName, channel, stepNo),
        )
        return if (strength == SjStrength.NONE) null else frame.toScreen(hit)
    }

    private fun recordMiss(
        spec: SjRuleSpec,
        reason: String,
        appId: String,
        activityName: String?,
        channel: String,
        stepNo: Int,
    ) {
        SjMatchLog.record(
            SjMatcher.pixelDetail(spec, 0f, SjStrength.NONE, 0L, reason, appId, activityName, channel, stepNo)
        )
    }

    /** 读取私有目录里的模板小块；只解码缩略图，不长驻内存。 */
    private fun loadTemplate(name: String): SjRgbImage? {
        val safe = SjVisionStore.safeTemplateName(name)
        val file = SjVisionStore.templatesDir().resolve(safe)
        if (!file.exists()) return null
        return runCatching {
            val bmp = BitmapFactory.decodeFile(file.absolutePath) ?: return null
            try {
                val solid = bmp.copy(Bitmap.Config.ARGB_8888, false)
                try {
                    val w = solid.width
                    val h = solid.height
                    val px = IntArray(w * h)
                    solid.getPixels(px, 0, w, 0, 0, w, h)
                    SjRgbImage(px, w, h)
                } finally {
                    solid.recycle()
                }
            } finally {
                bmp.recycle()
            }
        }.getOrNull()
    }

    /** 把采集器裁下的模板小块落成 PNG（最长边 ≤ 160，仅存应用私有目录）。 */
    suspend fun saveTemplate(bitmap: Bitmap): String? =
        withContext(Dispatchers.IO) {
            val name = "tpl_${System.currentTimeMillis()}_${(Math.random() * 10000).toInt()}.png"
            val file: File = SjVisionStore.templatesDir().resolve(name)
            runCatching {
                val scale = minOf(1f, 160f / maxOf(bitmap.width, bitmap.height))
                val out =
                    if (scale < 1f) {
                        Bitmap.createScaledBitmap(
                            bitmap,
                            (bitmap.width * scale).toInt().coerceAtLeast(1),
                            (bitmap.height * scale).toInt().coerceAtLeast(1),
                            true,
                        )
                    } else bitmap
                try {
                    file.outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
                } finally {
                    if (out !== bitmap) out.recycle()
                }
                name
            }.getOrNull()
        }

    fun deleteTemplate(name: String) {
        runCatching { SjVisionStore.templatesDir().resolve(SjVisionStore.safeTemplateName(name)).delete() }
    }
}
