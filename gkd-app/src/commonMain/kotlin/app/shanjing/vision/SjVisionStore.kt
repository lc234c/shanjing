/*
 * 闪净 —— 自有视觉识别与特权通道设置（1.8.2a M1 / M3）
 *
 * 独立文件 shanjing-vision.json，不进订阅、不进 GKD 规则流、不改上游
 * SettingsRepository；新字段全部带默认值，ignoreUnknownKeys = true，
 * 旧配置零迁移。视觉总闸、识别参数与通道默认全关；1.8.2g 起词捕 OCR 兜底分闸默认开
 * （但仍受视觉总闸硬上限约束，老配置行为与 1.8.2f 完全一致）。
 */
package app.shanjing.vision

import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import li.gkd.app.settings.FileSettingsStorage
import li.gkd.app.storage.appStorage

@Serializable
data class SjVisionConfig(
    /** 视觉识别总开关：默认关，升级后不自动抓帧 */
    val visionEnabled: Boolean = false,
    /** 截图通道：0=无障碍，1=MediaProjection，2=Shizuku，3=Root */
    val channel: Int = CHANNEL_A11Y,
    /** 1.8.2f：取帧通道跟随点击方式，默认开；旧配置零迁移即生效 */
    val channelFollowMode: Boolean = true,
    /** 常驻 shell 会话：默认关，需用户主动开启 */
    val shellEnabled: Boolean = false,
    /** 常驻 shell 读超时（毫秒） */
    val shellTimeoutMs: Long = 3_000L,
    /** 视觉取帧最小间隔（毫秒），默认 800ms 避开部分 ROM 频控 */
    val frameIntervalMs: Long = 800L,
    /** 像素 ZNCC 强身份门槛 */
    val strongThreshold: Float = 0.85f,
    /** 像素 ZNCC 弱身份门槛 */
    val weakThreshold: Float = 0.60f,
    /** 找色默认容差 0..100 */
    val colorTolerance: Int = 24,
    /** 1.8.2b M2：OCR 文字证据开关，默认关；需同时打开视觉识别总开关并选定模型 */
    val ocrEnabled: Boolean = false,
    /** 已选定的 OCR 模型语言（"" / "zh" / "en"），默认空 */
    val ocrModel: String = "",
    /**
     * 1.8.2g：闪净一词页的「OCR 兜底」分闸，默认开（旧配置零迁移）。
     * 只决定词捕语义树全未命中时允不允许抓帧认静态动作词；仍受 [visionEnabled]
     * 总闸、应用策略「视觉证据」、模型就绪与开屏窗口约束。关掉后词捕只用语义树。
     */
    val keywordOcrEnabled: Boolean = true,
) {
    val channelName: String
        get() = if (channelFollowMode) "跟随点击方式" else channelLabel(channel)

    /** 词捕 OCR 兜底是否允许抓帧：总闸是两路共用的硬上限。 */
    fun keywordOcrVisionOn(): Boolean = visionEnabled && keywordOcrEnabled

    /** 跟随模式下按点击方式解析实际取帧通道：无障碍→无障碍，自动化→Shizuku。 */
    fun effectiveChannel(useA11y: Boolean): Int =
        if (channelFollowMode) {
            if (useA11y) CHANNEL_A11Y else CHANNEL_SHIZUKU
        } else {
            channel
        }

    /** 供 UI 与诊断显示的写实通道名，跟随态一并带出实际生效通道。 */
    fun effectiveChannelName(useA11y: Boolean): String =
        if (channelFollowMode) "跟随点击方式（${channelLabel(effectiveChannel(useA11y))}）"
        else channelLabel(channel)

    private fun channelLabel(id: Int): String =
        when (id) {
            CHANNEL_MEDIA_PROJECTION -> "MediaProjection"
            CHANNEL_SHIZUKU -> "Shizuku"
            CHANNEL_ROOT -> "Root"
            else -> "无障碍"
        }

    companion object {
        const val CHANNEL_A11Y = 0
        const val CHANNEL_MEDIA_PROJECTION = 1
        const val CHANNEL_SHIZUKU = 2
        const val CHANNEL_ROOT = 3
    }
}

object SjVisionStore {
    private const val FILENAME = "shanjing-vision.json"
    private const val TEMPLATE_DIR = "vision_templates"
    private const val MODEL_DIR = "ocr_models"
    private val json = Json { ignoreUnknownKeys = true }
    private val storage by lazy { FileSettingsStorage(appStorage().store) }
    private val mutableState = MutableStateFlow(SjVisionConfig())
    private val loaded = AtomicBoolean(false)
    val state: StateFlow<SjVisionConfig>
        get() {
            ensureLoaded()
            return mutableState
        }

    /** 首次访问时同步加载一次（极小文件），不依赖上游 App 初始化链，零改上游。 */
    private fun ensureLoaded() {
        if (!loaded.compareAndSet(false, true)) return
        val text = runCatching { storage.read(FILENAME) }.getOrNull() ?: return
        val decoded = runCatching { json.decodeFromString<SjVisionConfig>(text) }.getOrNull()
        if (decoded != null) mutableState.value = decoded
    }

    fun snapshot(): SjVisionConfig {
        ensureLoaded()
        return mutableState.value
    }

    /** 模板小块存放目录（应用私有，不进公共媒体库）。 */
    fun templatesDir(): File =
        appStorage().store.resolve(TEMPLATE_DIR).also { if (!it.exists()) it.mkdirs() }

    /** OCR 模型存放目录（应用私有；模型由用户导入，不打包进 APK）。 */
    fun modelsDir(): File =
        appStorage().store.resolve(MODEL_DIR).also { if (!it.exists()) it.mkdirs() }

    /** 只保留安全文件名字符，防止路径穿越。 */
    fun safeTemplateName(name: String): String {
        val cleaned = name.trim().replace(Regex("[^A-Za-z0-9_.-]"), "_")
        return cleaned.takeIf { it.isNotEmpty() && it != "." && it != ".." }?.take(64) ?: "tpl"
    }

    suspend fun load() =
        withContext(Dispatchers.IO) {
            loaded.set(true)
            val text = runCatching { storage.read(FILENAME) }.getOrNull() ?: return@withContext
            val decoded = runCatching { json.decodeFromString<SjVisionConfig>(text) }.getOrNull()
            if (decoded != null) mutableState.value = decoded
        }

    fun update(transform: (SjVisionConfig) -> SjVisionConfig) {
        val next = transform(snapshot())
        mutableState.value = next
        persist(next)
    }

    private fun persist(config: SjVisionConfig) {
        runCatching {
            storage.writeAtomically(FILENAME, json.encodeToString(SjVisionConfig.serializer(), config))
        }
    }
}
