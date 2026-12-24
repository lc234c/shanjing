/*
 * 闪净 —— OCR 模型导入（1.8.2b M2）
 *
 * 通过系统文件选择器让用户主动选择 PaddleOCR .nb 模型 zip；
 * 校验后解压到应用私有目录，绝不打包模型进 APK。
 */
package app.shanjing.vision

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import li.gkd.app.appScope

class SjOcrImportActivity : Activity() {
    companion object {
        private const val REQ_IMPORT = 0x5A01
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        runCatching {
            val intent =
                Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "application/zip"
                    putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/zip", "application/octet-stream"))
                }
            startActivityForResult(intent, REQ_IMPORT)
        }.onFailure {
            Toast.makeText(this, "无法打开文件选择器", Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    override fun onActivityResult(
        requestCode: Int,
        resultCode: Int,
        data: Intent?,
    ) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_IMPORT) {
            finish()
            return
        }
        val uri = if (resultCode == RESULT_OK) data?.data else null
        if (uri == null) {
            finish()
            return
        }
        appScope.launch(Dispatchers.IO) {
            val result = SjOcrEngine.importZip(this@SjOcrImportActivity, uri)
            val message =
                if (result.startsWith("OK:")) {
                    val lang = result.removePrefix("OK:")
                    SjVisionStore.update { it.copy(ocrModel = lang, ocrEnabled = true) }
                    "已导入 $lang OCR 模型，可在视觉识别设置里切换或关闭"
                } else result
            withContext(Dispatchers.Main) {
                Toast.makeText(this@SjOcrImportActivity, message, Toast.LENGTH_LONG).show()
                finish()
            }
        }
    }
}
