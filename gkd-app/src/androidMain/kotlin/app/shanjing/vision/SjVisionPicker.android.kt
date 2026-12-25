package app.shanjing.vision

import android.content.Intent
import app.shanjing.keyword.SjKeywordOcrFallback
import app.shanjing.runtime.ShanjingToast
import li.gkd.app.app
import li.gkd.app.service.A11yService

actual fun launchSjVisionPicker(mode: Int) {
    val svc = A11yService.instance
    if (svc == null) {
        ShanjingToast.show("无障碍服务未运行，无法放出采集悬浮球")
        return
    }
    SjVisionPickerOverlay.show(svc, mode)
    ShanjingToast.show("悬浮球已出现，请切到目标 App 后点球展开框选")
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
    "${SjVisionRuntime.diagnostic()} · ${SjPrivilegeChannel.diagnostic()} · ${SjFrameProvider.diagnostic()} · ${SjKeywordOcrFallback.diagnostic()}"

actual fun sjSwitchVisionChannel(channel: Int): Boolean = SjPrivilegeChannel.switchChannel(channel)

actual fun sjRestoreChannelFollow() = SjPrivilegeChannel.restoreFollow()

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
