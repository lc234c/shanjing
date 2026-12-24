package app.shanjing.vision

import android.content.Intent
import li.gkd.app.app

actual fun launchSjVisionPicker(mode: Int) {
    val ctx = app
    runCatching {
        ctx.startActivity(
            Intent(ctx, SjVisionPickerActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(SjVisionPickerActivity.EXTRA_MODE, mode),
        )
    }
}

actual fun launchSjMediaProjection() {
    val ctx = app
    runCatching {
        ctx.startActivity(
            Intent(ctx, SjMediaProjectionActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}

actual fun requestSjShizukuPermission() = SjPrivilegeChannel.requestShizukuPermission()

actual fun sjVisionDiagnostic(): String =
    "${SjVisionRuntime.diagnostic()} · ${SjPrivilegeChannel.diagnostic()} · ${SjFrameProvider.diagnostic()}"

actual fun sjSwitchVisionChannel(channel: Int): Boolean = SjPrivilegeChannel.switchChannel(channel)

actual fun sjDegradeVisionChannel() = SjPrivilegeChannel.degradeToA11y("用户手动降级")

actual fun launchSjOcrModelImport() {
    val ctx = app
    runCatching {
        ctx.startActivity(
            Intent(ctx, SjOcrImportActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}

actual fun sjOcrDiagnostic(): String = SjOcrEngine.diagnostic()

actual fun sjOcrAvailableModels(): List<String> = SjOcrEngine.availableModels()

actual fun sjSelectOcrModel(lang: String): String {
    val status = SjOcrEngine.activate(lang)
    if (status == "OK") SjVisionStore.update { c -> c.copy(ocrModel = lang) }
    return status
}

actual fun sjDeleteOcrModel(lang: String): Boolean =
    SjOcrEngine.deleteModel(lang).also {
        if (it && SjVisionStore.snapshot().ocrModel == lang) {
            SjVisionStore.update { c -> c.copy(ocrModel = "", ocrEnabled = false) }
        }
    }
