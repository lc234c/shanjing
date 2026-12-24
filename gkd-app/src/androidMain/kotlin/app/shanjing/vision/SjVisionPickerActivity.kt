/*
 * 闪净 —— 自有悬浮采集器（1.8.2a M1）
 *
 * 在闪净内打开的全屏采集页：取一帧当前画面作为底图，支持框选模板小块、
 * 点选取色（带放大镜）、框选限定区域；底部 38dp 工具栏与手势连点风格统一。
 * 整屏底图只在内存处理，确认后只保存用户主动框选的小块，绝不落盘整屏。
 */
package app.shanjing.vision

import androidx.activity.ComponentActivity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import li.gkd.app.service.A11yService

class SjVisionPickerActivity : ComponentActivity() {
    companion object {
        const val EXTRA_MODE = "mode"
    }

    private var mode = SjVisionPicker.MODE_TEMPLATE
    private var frame: Bitmap? = null
    private var dst = RectF()
    private var box: RectF? = null
    private var pickPoint: Pair<Int, Int>? = null
    private var status = "正在取帧…"
    private lateinit var canvasView: PickerView
    private lateinit var statusView: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mode = intent.getIntExtra(EXTRA_MODE, SjVisionPicker.MODE_TEMPLATE)
        window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        val root = FrameLayout(this)
        root.setBackgroundColor(Color.rgb(16, 20, 18))
        canvasView = PickerView(this)
        root.addView(canvasView, FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        statusView =
            TextView(this).apply {
                setTextColor(Color.WHITE)
                textSize = 13f
                setBackgroundColor(Color.argb(180, 8, 51, 29))
                setPadding(24, 14, 24, 14)
            }
        root.addView(
            statusView,
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT,
        )
        val bar = buildToolbar()
        root.addView(
            bar,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                (38 * resources.displayMetrics.density).toInt(),
                android.view.Gravity.BOTTOM,
            ),
        )
        setContentView(root)
        refreshFrame()
    }

    private fun buildToolbar(): View {
        val density = resources.displayMetrics.density
        val bar = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            setBackgroundColor(Color.rgb(8, 51, 29))
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding((10 * density).toInt(), 0, (10 * density).toInt(), 0)
        }
        fun button(text: String, color: Int, onClick: () -> Unit): TextView =
            TextView(this).apply {
                this.text = text
                this.textSize = 13f
                this.setTextColor(Color.WHITE)
                setBackgroundColor(color)
                gravity = android.view.Gravity.CENTER
                val h = (30 * density).toInt()
                layoutParams = android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, h,
                ).apply { leftMargin = (8 * density).toInt() }
                setPadding((14 * density).toInt(), 0, (14 * density).toInt(), 0)
                setOnClickListener { onClick() }
            }
        bar.addView(
            TextView(this).apply {
                text = when (mode) {
                    SjVisionPicker.MODE_COLOR -> "点选取色"
                    SjVisionPicker.MODE_AREA -> "框选区域"
                    else -> "框选模板"
                }
                textSize = 13f
                setTextColor(Color.WHITE)
                layoutParams = android.widget.LinearLayout.LayoutParams(
                    0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f,
                )
            },
        )
        bar.addView(button("重取帧", Color.rgb(26, 78, 50)) { refreshFrame() })
        bar.addView(button("取消", Color.rgb(90, 96, 92)) { finish() })
        bar.addView(button("确认", Color.rgb(21, 122, 69)) { confirm() })
        return bar
    }

    private fun refreshFrame() {
        status = "正在取帧…"
        statusView.text = status
        val service = A11yService.instance
        if (service == null) {
            status = "无障碍服务未运行，无法取帧"
            statusView.text = status
            return
        }
        lifecycleScope.launch {
            val bmp = withContext(Dispatchers.IO) { SjPrivilegeChannel.capture(service, fresh = true) }
            frame = bmp
            box = null
            pickPoint = null
            status =
                if (bmp == null) {
                    "取帧失败：${SjPrivilegeChannel.diagnostic()}"
                } else {
                    when (mode) {
                        SjVisionPicker.MODE_COLOR -> "点一下目标颜色，放大镜辅助定位"
                        SjVisionPicker.MODE_AREA -> "拖框选择识别限定区域"
                        else -> "拖框圈出要找的小图案（尽量只框特征本身）"
                    }
                }
            statusView.text = status
            canvasView.invalidate()
        }
    }

    private fun confirm() {
        val bmp = frame
        if (bmp == null || bmp.isRecycled) {
            SjVisionPicker.post(SjVisionPickResult(mode))
            finish()
            return
        }
        when (mode) {
            SjVisionPicker.MODE_COLOR -> {
                val p = pickPoint
                if (p == null) {
                    status = "请先点一下目标颜色"
                    statusView.text = status
                    return
                }
                val x = p.first.coerceIn(0, bmp.width - 1)
                val y = p.second.coerceIn(0, bmp.height - 1)
                SjVisionPicker.post(SjVisionPickResult(mode, color = bmp.getPixel(x, y)))
            }
            SjVisionPicker.MODE_AREA -> {
                val r = box
                if (r == null || r.width() < 8 || r.height() < 8) {
                    status = "请先拖出一个区域"
                    statusView.text = status
                    return
                }
                val region =
                    listOf(
                        (r.left / bmp.width * 100f).toInt(),
                        (r.top / bmp.height * 100f).toInt(),
                        (r.width() / bmp.width * 100f).toInt().coerceAtLeast(1),
                        (r.height() / bmp.height * 100f).toInt().coerceAtLeast(1),
                    ).joinToString(",")
                SjVisionPicker.post(SjVisionPickResult(mode, region = region))
            }
            else -> {
                val r = box
                if (r == null || r.width() < 8 || r.height() < 8) {
                    status = "请先框选模板小块"
                    statusView.text = status
                    return
                }
                val left = r.left.toInt().coerceIn(0, bmp.width - 2)
                val top = r.top.toInt().coerceIn(0, bmp.height - 2)
                val w = r.width().toInt().coerceIn(2, bmp.width - left)
                val h = r.height().toInt().coerceIn(2, bmp.height - top)
                val cut = Bitmap.createBitmap(bmp, left, top, w, h)
                lifecycleScope.launch {
                    val name = withContext(Dispatchers.IO) { SjVisionRuntime.saveTemplate(cut) }
                    cut.recycle()
                    SjVisionPicker.post(SjVisionPickResult(mode, templateName = name))
                    finish()
                }
                return
            }
        }
        finish()
    }

    private inner class PickerView(context: android.content.Context) : View(context) {
        private val maskPaint = Paint().apply { color = Color.argb(150, 0, 0, 0) }
        private val borderPaint = Paint().apply {
            color = Color.rgb(201, 242, 126)
            style = Paint.Style.STROKE
            strokeWidth = 3f
        }
        private val lensPaint = Paint().apply { color = Color.WHITE }
        private val lensBorder = Paint().apply {
            color = Color.rgb(21, 122, 69)
            style = Paint.Style.STROKE
            strokeWidth = 4f
        }
        private var startX = 0f
        private var startY = 0f
        private var dragging = false

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val bmp = frame
            if (bmp == null || bmp.isRecycled) return
            val scale = minOf(width.toFloat() / bmp.width, height.toFloat() / bmp.height)
            val dw = bmp.width * scale
            val dh = bmp.height * scale
            val left = (width - dw) / 2f
            val top = (height - dh) / 2f
            dst.set(left, top, left + dw, top + dh)
            canvas.drawBitmap(bmp, null, dst, null)

            val sel = box
            if (sel != null) {
                canvas.save()
                canvas.drawRect(0f, 0f, width.toFloat(), sel.top, maskPaint)
                canvas.drawRect(0f, sel.bottom, width.toFloat(), height.toFloat(), maskPaint)
                canvas.drawRect(0f, sel.top, sel.left, sel.bottom, maskPaint)
                canvas.drawRect(sel.right, sel.top, width.toFloat(), sel.bottom, maskPaint)
                canvas.restore()
                canvas.drawRect(sel, borderPaint)
            }
            val p = pickPoint
            if (mode == SjVisionPicker.MODE_COLOR && p != null) {
                val cx = left + p.first * scale
                val cy = top + p.second * scale
                val r = 54f
                val lensTop = (cy - r - 18f).coerceAtLeast(0f)
                val lensLeft = (cx - r).coerceIn(0f, width - 2 * r)
                canvas.drawCircle(lensLeft + r, lensTop + r, r, lensPaint)
                val pickedColor = bmp.getPixel(p.first.coerceIn(0, bmp.width - 1), p.second.coerceIn(0, bmp.height - 1))
                val ring = Paint().apply { color = pickedColor; style = Paint.Style.FILL }
                canvas.drawCircle(lensLeft + r, lensTop + r, r - 6f, ring)
                canvas.drawCircle(lensLeft + r, lensTop + r, r, lensBorder)
                canvas.drawCircle(cx, cy, 6f, borderPaint)
            }
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            val bmp = frame ?: return true
            val scale = minOf(width.toFloat() / bmp.width, height.toFloat() / bmp.height)
            val x = ((event.x - dst.left) / scale).coerceIn(0f, bmp.width - 1f).toInt()
            val y = ((event.y - dst.top) / scale).coerceIn(0f, bmp.height - 1f).toInt()
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.x
                    startY = event.y
                    dragging = true
                    if (mode == SjVisionPicker.MODE_COLOR) {
                        pickPoint = x to y
                    } else {
                        box = RectF(startX, startY, startX + 1, startY + 1)
                    }
                    invalidate()
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!dragging) return true
                    if (mode == SjVisionPicker.MODE_COLOR) {
                        pickPoint = x to y
                    } else {
                        box = RectF(
                            minOf(startX, event.x).coerceIn(dst.left, dst.right),
                            minOf(startY, event.y).coerceIn(dst.top, dst.bottom),
                            maxOf(startX, event.x).coerceIn(dst.left, dst.right),
                            maxOf(startY, event.y).coerceIn(dst.top, dst.bottom),
                        )
                    }
                    invalidate()
                }
                MotionEvent.ACTION_UP -> {
                    dragging = false
                    invalidate()
                }
            }
            return true
        }
    }

    override fun onDestroy() {
        frame?.recycle()
        frame = null
        super.onDestroy()
    }
}
