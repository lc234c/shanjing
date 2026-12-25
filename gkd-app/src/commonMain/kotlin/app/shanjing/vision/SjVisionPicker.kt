/*
 * 闪净 —— 自有视觉采集器桥（1.8.2a M1 / M3）
 *
 * commonMain 只定义结果与入口声明；实际 Activity 在 androidMain。
 * 采集结果经静态单次队列传递，页面 ON_RESUME 时消费，避免跨 Compose 生命周期回调泄漏。
 */
package app.shanjing.vision

data class SjVisionPickResult(
    val mode: Int,
    val templateName: String? = null,
    val color: Int? = null,
    val region: String? = null,
)

object SjVisionPicker {
    const val MODE_TEMPLATE = 1
    const val MODE_COLOR = 2
    const val MODE_AREA = 3

    @Volatile private var pending: SjVisionPickResult? = null

    fun post(result: SjVisionPickResult) {
        pending = result
    }

    fun consume(): SjVisionPickResult? {
        val r = pending
        pending = null
        return r
    }
}

expect fun launchSjVisionPicker(mode: Int)

expect fun launchSjMediaProjection()

expect fun requestSjShizukuPermission()

expect fun sjVisionDiagnostic(): String

expect fun sjSwitchVisionChannel(channel: Int): Boolean

expect fun sjRestoreChannelFollow()

expect fun sjDegradeVisionChannel()

/** 1.8.2b M2：打开系统文件选择器导入 OCR 模型 zip（不打包进 APK）。 */
expect fun launchSjOcrModelImport()

/** 1.8.2b M2：OCR 引擎诊断文本。 */
expect fun sjOcrDiagnostic(): String

/** 1.8.2b M2：已导入的 OCR 模型语言列表。 */
expect fun sjOcrAvailableModels(): List<String>

/** 1.8.2b M2：切换并加载已导入的 OCR 模型。 */
expect fun sjSelectOcrModel(lang: String): String

/** 1.8.2b M2：删除已导入的 OCR 模型。 */
expect fun sjDeleteOcrModel(lang: String): Boolean
