/*
 * 闪净 —— 自有视觉识别与特权通道设置（1.8.2a M1 / M3）
 *
 * 独立文件 shanjing-vision.json，不进订阅、不进 GKD 规则流、不改上游
 * SettingsRepository；新字段全部带默认值，ignoreUnknownKeys = true，
 * 旧配置零迁移。三者（像素证据、视觉识别总开关、特权通道）默认全关。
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
) {
    val channelName: String
        get() =
            when (channel) {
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
