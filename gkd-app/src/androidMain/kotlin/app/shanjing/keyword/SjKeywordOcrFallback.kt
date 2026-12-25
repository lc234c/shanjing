/*
 * 闪净 —— 词捕 OCR 并列兜底（1.8.2d，默认关闭）
 *
 * 不改 KeywordSkipEngine.kt 的扫描档位、倒计时确认与匹配循环；
 * 在 A11yService 事件链上并列挂一层：词捕语义树全未命中、处于开屏窗口、
 * 用户已开视觉识别总开关 + 闪净一词页「OCR 兜底」分闸 + 单应用「视觉证据」开关
 * + 已导入 OCR 模型时，才懒抓一帧，用 SjOcrEngine 识别静态动作词
 * （「跳过 / 关闭广告 / skip」等）。
 *
 * 点击仍走 SkipDispatcher.SOURCE_KEYWORD 唯一出口，沿用误点落点拉黑与跨通道去重；
 * 不做倒计时确认（不逐帧跑 OCR），整屏截图只在内存里过一遍，不落盘、不联网。
 */
package app.shanjing.keyword

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import app.shanjing.vision.SjOcrEngine
import app.shanjing.vision.SjPixelHit
import app.shanjing.vision.SjPixelMatch
import app.shanjing.vision.SjVisionRuntime
import app.shanjing.vision.SjVisionStore
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import li.gkd.app.keyword.KeywordActivation
import li.gkd.app.keyword.KeywordSkipEngine
import li.gkd.app.matching.SkipDispatcher
import li.gkd.app.matching.input.currentTopActivity
import li.gkd.app.matching.input.isInteractive
import li.gkd.app.settings.AppPolicies
import li.gkd.app.settings.ScanProfile
import li.gkd.app.settings.SettingsRepository
import li.gkd.app.sjrule.SjMatchLog
import li.gkd.app.sjrule.SjMatcher
import li.gkd.app.sjrule.SjRuleSpec
import li.gkd.app.sjrule.SjScreen
import li.gkd.app.sjrule.SjStrength

object SjKeywordOcrFallback {
    /** 与词捕一致的静态动作词基线；自定义词从 SjKeywordStore 读。 */
    private val BASE_WORDS = listOf("跳过", "跳過", "略過", "关闭广告", "skip")
    private val HEAD_WORDS = listOf("点击", "立即", "快速", "马上", "轻触")
    private val NEGATIVE_WORDS = listOf("vip", "会员", "元", "块")
    private val EXCLUDE_WORDS =
        listOf("联网", "网络", "片头", "片尾", "引导", "登录", "注册", "介绍", "验证", "教程", "课程", "视频")
    private val DECORATIONS = charArrayOf('(', ')', '（', '）', ':', '：', '|', '｜', '·', '>', '»', '/', '\\', '-')
    private val COUNTDOWN_TRIM = charArrayOf('s', '秒', '后')
    private val TAIL_DECOR = Regex("[s秒后广告廣告此该ad|>》】\\]()（）:：,，.。·\\-—~～ ]*")
    private val HEAD_DECOR = Regex("[s秒后|>》：:()（）\\-—~～ ]*")

    private const val MIN_SCORE = 0.55f
    private const val OCR_THROTTLE_MS = 1_500L
    private const val RECENT_CLICK_MS = 1_500L
    private const val MAX_TREE_NODES = 80
    private val PROBE_DELAYS = longArrayOf(250L, 700L, 1_400L)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val handler = Handler(Looper.getMainLooper())

    @Volatile private var lastForegroundApp = ""
    private var appEnterElapsed = 0L
    @Volatile private var lastOcrAt = 0L
    @Volatile private var lastDiagnostic = "词捕 OCR 兜底待命"

    fun diagnostic(): String = lastDiagnostic

    /** 由 A11yService 在词捕引擎之后调用（无障碍事件线程）。 */
    fun onA11yEvent(service: AccessibilityService, event: AccessibilityEvent) {
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            event.eventType != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
        ) {
            return
        }
        runCatching { handle(service, event) }
    }

    private fun handle(service: AccessibilityService, event: AccessibilityEvent) {
        if (!enabled()) return
        if (!isInteractive) return
        val top = currentTopActivity
        val appId = top.appId
        if (appId.isEmpty()) return
        val now = SystemClock.elapsedRealtime()
        if (appId != lastForegroundApp) {
            handler.removeCallbacksAndMessages(null)
            lastForegroundApp = appId
            appEnterElapsed = now
            lastOcrAt = 0L
            for (delay in PROBE_DELAYS) {
                handler.postDelayed({
                    runCatching { run(service, appId, top.activityId) }
                }, delay)
            }
            return
        }
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
            runCatching { run(service, appId, top.activityId) }
        }
    }

    private fun enabled(): Boolean {
        val cfg = SjVisionStore.snapshot()
        if (!cfg.keywordOcrVisionOn() || cfg.ocrModel.isBlank()) return false
        val kw = SjKeywordStore.snapshot()
        return kw.keywordEnabled && KeywordActivation.activated(kw.keywordText)
    }

    private fun run(
        service: AccessibilityService,
        appId: String,
        activityId: String?,
    ) {
        if (!enabled() || !isInteractive) return
        val store = SettingsRepository.settings.value
        // 复用视觉证据单应用开关 + 词捕应用通道开关
        if (!AppPolicies.visionOn(store, appId)) return
        if (!AppPolicies.keywordChannelOn(store, SettingsRepository.blockMatchAppList.value, appId)) return

        val kw = SjKeywordStore.snapshot()
        val timing = ScanProfile.of(kw.scanProfile)
        val window = if (SjKeywordStore.habitOf(appId).isLate) timing.lateFallbackWindowMs else timing.splashWindowMs
        val now = SystemClock.elapsedRealtime()
        if (appEnterElapsed <= 0L || now - appEnterElapsed > window) return
        // 词捕语义树刚刚点过：把这一轮让给词捕，不重复 OCR 抓帧
        if (System.currentTimeMillis() - KeywordSkipEngine.lastClickedWallAt() < RECENT_CLICK_MS) return
        if (now - lastOcrAt < OCR_THROTTLE_MS) return
        lastOcrAt = now

        val words = actionWords(kw)
        if (words.isEmpty()) return
        // 语义树检查必须在主线程；若树里已有可点的动作节点，说明词捕能处理，不必抓帧
        if (treeHasActionNode(service.rootInActiveWindow, words)) return

        scope.launch {
            try {
                val cfg = SjVisionStore.snapshot()
                if (!cfg.keywordOcrVisionOn() || cfg.ocrModel.isBlank() || !AppPolicies.visionOn(store, appId)) return@launch
                if (!isInteractive || currentTopActivity.appId != appId) return@launch
                if (SjOcrEngine.activeModel() != cfg.ocrModel) {
                    val status = SjOcrEngine.activate(cfg.ocrModel)
                    if (status != "OK") {
                        lastDiagnostic = "OCR 模型加载失败：$status"
                        return@launch
                    }
                }
                val metrics = service.resources.displayMetrics
                val frame =
                    SjVisionRuntime.acquireFrame(service, SjScreen(metrics.widthPixels, metrics.heightPixels))
                        ?: return@launch
                // 取帧期间用户可能切应用或改开关，再核一遍
                if (!isInteractive || currentTopActivity.appId != appId) return@launch
                if (!SjVisionStore.snapshot().keywordOcrVisionOn() || !AppPolicies.visionOn(store, appId)) return@launch

                val start = System.currentTimeMillis()
                val lines = withContext(Dispatchers.Default) { SjOcrEngine.recognize(frame) }
                val cost = System.currentTimeMillis() - start
                val hit =
                    lines.asSequence()
                        .filter { it.score >= MIN_SCORE }
                        .mapNotNull { line -> actionWord(line.text, words)?.let { line to it } }
                        .maxByOrNull { it.first.score }
                if (hit == null) {
                    val preview = lines.joinToString(" / ") { it.text }.take(60)
                    lastDiagnostic =
                        "词捕 OCR 未命中动作词${if (preview.isEmpty()) "" else " · 识别到 $preview"} · ${cost}ms"
                    return@launch
                }
                val (line, word) = hit
                val b = line.quad.bounds()
                val sx = frame.sourceWidth.toFloat() / maxOf(1, frame.image.width)
                val sy = frame.sourceHeight.toFloat() / maxOf(1, frame.image.height)
                val box =
                    frame.toScreen(
                        SjPixelHit(
                            (b[0] * sx).toInt(),
                            (b[1] * sy).toInt(),
                            (b[2] * sx).toInt().coerceAtMost(frame.sourceWidth),
                            (b[3] * sy).toInt().coerceAtMost(frame.sourceHeight),
                            line.score,
                            cost,
                        ),
                    )
                val x = (box.left + box.right) / 2
                val y = (box.top + box.bottom) / 2
                if (x < 0 || y < 0) return@launch
                if (SjKeywordStore.isWrongSpot(appId, x, y)) {
                    lastDiagnostic = "词捕 OCR 命中「$word」，但该落点被标记过点错，不点"
                    return@launch
                }
                val outcome =
                    SkipDispatcher.dispatchNow(
                        SkipDispatcher.Target(appId, activityId, SkipDispatcher.SOURCE_KEYWORD, x, y),
                    ) {
                        tap(service, x, y)
                    }
                val reason =
                    when (outcome) {
                        SkipDispatcher.Result.Dispatched -> "词捕 OCR 命中「$word」· ${"%.2f".format(line.score)} · ${cost}ms"
                        else -> "词捕 OCR 命中「$word」，被跨通道去重拦下"
                    }
                lastDiagnostic = reason
                SjMatchLog.record(
                    SjMatcher.pixelDetail(
                        spec = SjRuleSpec(packageName = appId, pixelEnabled = true, pixelMode = SjPixelMatch.PIXEL_OCR),
                        score = line.score,
                        strength = SjStrength.STRONG,
                        costMs = cost,
                        reason = reason,
                        appId = appId,
                        activityName = activityId,
                        channel = "keyword-ocr",
                    ),
                )
            } catch (t: Throwable) {
                lastDiagnostic = "词捕 OCR 兜底异常：${t.javaClass.simpleName}"
            }
        }
    }

    /** 轻量语义树检查：节点里有可点的动作词就交给词捕引擎，不额外抓帧。 */
    private fun treeHasActionNode(
        root: AccessibilityNodeInfo?,
        words: List<String>,
    ): Boolean {
        if (root == null) return false
        var count = 0
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.add(root)
        while (stack.isNotEmpty() && count < MAX_TREE_NODES) {
            val node = stack.removeLast()
            count++
            val text = node.text?.toString().orEmpty()
            val desc = node.contentDescription?.toString().orEmpty()
            if (node.isClickable && (actionWord(text, words) != null || actionWord(desc, words) != null)) {
                return true
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { stack.add(it) }
            }
        }
        return false
    }

    private fun tap(
        service: AccessibilityService,
        x: Int,
        y: Int,
    ): Boolean =
        runCatching {
            val path =
                Path().apply {
                    moveTo(x.toFloat(), y.toFloat())
                }
            val stroke = GestureDescription.StrokeDescription(path, 0, 40)
            val gesture = GestureDescription.Builder().addStroke(stroke).build()
            service.dispatchGesture(gesture, null, null)
        }.getOrDefault(false)

    private fun actionWords(kw: SjKeywordData): List<String> {
        val raw =
            if (kw.keywordItems.isNotEmpty()) {
                kw.keywordItems.filter { it.enabled }.map { it.text }
            } else {
                kw.keywordText.split('\n', ',', '，', '、', ';', '；')
            }
        val custom =
            raw.map { normalize(it) }
                .filter { it.length in 2..10 }
                .distinct()
                .take(6)
        return if (custom.isEmpty()) BASE_WORDS else (BASE_WORDS + custom).distinct()
    }

    /** 与词捕 acceptable() 同口径的静态动作词判定：不做倒计时确认。 */
    private fun actionWord(
        value: String,
        words: List<String>,
    ): String? {
        val raw = value.trim()
        if (raw.isEmpty() || raw.length > 10) return null
        val lower = raw.lowercase(Locale.ROOT)
        if (NEGATIVE_WORDS.any { lower.contains(it) }) return null
        if (EXCLUDE_WORDS.any { lower.contains(it) }) return null
        val normalized = normalize(raw)
        if (normalized.isEmpty()) return null
        val stripped = normalized.trim { it in DECORATIONS }
        val loose = stripped.trim(*COUNTDOWN_TRIM)
        for (word in words) {
            if (normalized == word || stripped == word || loose == word) return word
            if (normalized.length > word.length &&
                normalized.startsWith(word) &&
                TAIL_DECOR.matches(normalized.substring(word.length))
            ) {
                return word
            }
            if (normalized.length > word.length && normalized.endsWith(word)) {
                val head = normalized.substring(0, normalized.length - word.length)
                if (HEAD_WORDS.any { it == head } || HEAD_DECOR.matches(head)) return word
            }
        }
        return null
    }

    private fun normalize(value: String): String {
        val sb = StringBuilder(value.length)
        for (c in value.trim()) {
            when {
                c.isWhitespace() || c.isDigit() -> {}
                c == '：' -> sb.append(':')
                c == '（' -> sb.append('(')
                c == '）' -> sb.append(')')
                c == '｜' -> sb.append('|')
                else -> sb.append(c.lowercaseChar())
            }
        }
        return sb.toString()
    }
}
