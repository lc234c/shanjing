/*
 * 闪净 —— 自有 MediaProjection 授权入口（1.8.2a M3）
 *
 * 每次会话由用户在系统面板主动授权；授权成功后建立取帧会话，
 * 若系统限制（如 Android 14+ 要求特定前台服务）则提示并自动降级回无障碍。
 */
package app.shanjing.vision

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

class SjMediaProjectionActivity : Activity() {
    private val requestCode = 2048

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = FrameLayout(this).apply { setBackgroundColor(android.graphics.Color.rgb(242, 246, 241)) }
        val text =
            TextView(this).apply {
                text = "正在请求屏幕采集授权…"
                textSize = 15f
                setTextColor(android.graphics.Color.rgb(18, 36, 26))
                setPadding(48, 48, 48, 48)
            }
        root.addView(
            text,
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT,
        )
        setContentView(root)
        val mgr = getSystemService(MediaProjectionManager::class.java)
        startActivityForResult(mgr.createScreenCaptureIntent(), requestCode)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != this.requestCode) return
        if (resultCode == RESULT_OK && data != null) {
            val ok = SjMediaProjectionSession.start(applicationContext, resultCode, data)
            if (ok) {
                SjPrivilegeChannel.switchChannel(SjVisionConfig.CHANNEL_MEDIA_PROJECTION)
                // 录屏通道开启后，视觉识别总开关保持默认关，用户可在设置页主动打开
                Toast.makeText(this, "已启用 MediaProjection 通道", Toast.LENGTH_SHORT).show()
            } else {
                SjPrivilegeChannel.degradeToA11y(SjMediaProjectionSession.lastError)
                Toast.makeText(
                    this,
                    "录屏通道不可用，已降级回无障碍：${SjMediaProjectionSession.lastError}",
                    Toast.LENGTH_LONG,
                ).show()
            }
        } else {
            Toast.makeText(this, "未授权屏幕采集，维持当前通道", Toast.LENGTH_SHORT).show()
        }
        finish()
    }
}
