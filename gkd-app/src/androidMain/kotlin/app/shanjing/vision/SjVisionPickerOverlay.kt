/*
 * 闪净 —— 悬浮球像素采集器（1.8.2d）
 *
 * 编辑器点「模板小块 / 目标颜色 / 识别区域」后不直接抓屏（那时前台是闪净自己），
 * 而是放出一个可拖动的 TYPE_ACCESSIBILITY_OVERLAY 悬浮球：用户切到目标 App、
 * 停在要采集的那一屏，再点球展开全屏采集层，取一帧目标 App 画面做底图并框选。
 *
 * 整屏底图只在内存里处理，确认后只保存用户主动框选的小块，绝不落盘整屏；
 * 采集结果经 SjVisionPicker 静态单次队列回传指法编辑器（ON_RESUME 消费）。
 */
package app.shanjing.vision

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

object SjVisionPickerOverlay {
    private const val BALL_DP = 44
    private const val TOOL_BAR_DP = 38
    private const val DRAG_SLOP_PX = 8

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wm: WindowManager? = null
    private var service: AccessibilityService? = null
    private var ballView: View? = null
    private var panelView: View? = null
    private var ballParams: WindowManager.LayoutParams? = null
    private var captureJob: Job? = null

    @Volatile private var active = false
    private var mode = SjVisionPicker.MODE_TEMPLATE
    private var frame: Bitmap? = null
    private var dst = RectF()
    private var box: RectF? = null
    private var pickPoint: Pair<Int, Int>? = null
    private var status = "正在取帧…"
    private var panelCanvas: PickerView? = null
    private var statusView: TextView? = null

    fun isActive(): Boolean = active

    /** 放出悬浮球。重复调用只会刷新采集模式，不会叠出第二个球。 */
    fun show(svc: AccessibilityService, pickerMode: Int) {
        if (active) {
            mode = pickerMode
            return
        }
        val manager =
            runCatching { svc.getSystemService(AccessibilityService.WINDOW_SERVICE) as WindowManager }
                .getOrNull() ?: return
        active = true
        service = svc
        wm = manager
        mode = pickerMode
        val density = svc.resources.displayMetrics.density
        val size = (BALL_DP * density).toInt()
        val params =
            WindowManager.LayoutParams(
                size, size,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.END
                x = (10 * density).toInt()
                y = (96 * density).toInt()
            }
        val ball =
            TextView(svc).apply {
                text = "取"
                textSize = 17f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                setBackgroundColor(Color.rgb(21, 122, 69))
                alpha = 0.92f
            }
        var downX = 0f
        var downY = 0f
        var originX = params.x
        var originY = params.y
        var moved = false
        ball.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.rawX
                    downY = ev.rawY
                    originX = params.x
                    originY = params.y
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - downX
                    val dy = ev.rawY - downY
                    if (kotlin.math.abs(dx) > DRAG_SLOP_PX || kotlin.math.abs(dy) > DRAG_SLOP_PX) {
                        moved = true
                    }
                    if (moved) {
                        params.x = (originX - dx).toInt()
                        params.y = (originY + dy).toInt()
                        runCatching { manager.updateViewLayout(ball, params) }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        hideBall()
                        expand()
                    }
                    true
                }
                else -> true
            }
        }
        runCatching { manager.addView(ball, params) }
            .onFailure {
                active = false
                service = null
                wm = null
            }
        ballView = ball
        ballParams = params
    }

    private fun expand() {
        val svc = service ?: return
        val manager = wm ?: return
        val root = FrameLayout(svc)
        root.setBackgroundColor(Color.rgb(16, 20, 18))
        val canvas = PickerView(svc)
        root.addView(canvas, FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        val info =
            TextView(svc).apply {
                setTextColor(Color.WHITE)
                textSize = 13f
                setBackgroundColor(Color.argb(180, 8, 51, 29))
                setPadding((24 * svc.resources.displayMetrics.density).toInt(), 14, 24, 14)
            }
        root.addView(
            info,
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT,
        )
        val bar = buildToolbar(svc)
        root.addView(
            bar,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                (TOOL_BAR_DP * svc.resources.displayMetrics.density).toInt(),
                Gravity.BOTTOM,
            ),
        )
        val params =
            WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT,
            ).apply { gravity = Gravity.TOP or Gravity.START }
        runCatching { manager.addView(root, params) }
            .onFailure {
                hide()
                return
            }
        panelView = root
        panelCanvas = canvas
        statusView = info
        refreshFrame()
    }

    private fun buildToolbar(svc: AccessibilityService): View {
        val density = svc.resources.displayMetrics.density
        val bar =
            LinearLayout(svc).apply {
                orientation = LinearLayout.HORIZONTAL
                setBackgroundColor(Color.rgb(8, 51, 29))
                gravity = Gravity.CENTER_VERTICAL
                setPadding((10 * density).toInt(), 0, (10 * density).toInt(), 0)
            }
        fun button(text: String, color: Int, onClick: () -> Unit): TextView =
            TextView(svc).apply {
                this.text = text
                this.textSize = 13f
                setTextColor(Color.WHITE)
                setBackgroundColor(color)
                gravity = Gravity.CENTER
                val h = (30 * density).toInt()
                layoutParams =
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, h,
                    ).apply { leftMargin = (8 * density).toInt() }
                setPadding((14 * density).toInt(), 0, (14 * density).toInt(), 0)
                setOnClickListener { onClick() }
            }
        bar.addView(
            TextView(svc).apply {
                text =
                    when (mode) {
                        SjVisionPicker.MODE_COLOR -> "点选取色"
                        SjVisionPicker.MODE_AREA -> "框选区域"
                        else -> "框选模板"
                    }
                textSize = 13f
                setTextColor(Color.WHITE)
                layoutParams =
                    LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f,
                    )
            },
        )
        bar.addView(button("重取帧", Color.rgb(26, 78, 50)) { refreshFrame() })
        bar.addView(button("取消", Color.rgb(90, 96, 92)) { hide() })
        bar.addView(button("确认", Color.rgb(21, 122, 69)) { confirm() })
        return bar
    }

    private fun refreshFrame() {
        val svc = service ?: return
        status = "正在取帧…"
        statusView?.text = status
        captureJob?.cancel()
        captureJob =
            scope.launch {
                val bmp =
                    withContext(Dispatchers.IO) {
                        SjPrivilegeChannel.capture(svc, fresh = true)
                    }
                frame?.recycle()
                frame = bmp
                box = null
                pickPoint = null
                status =
                    if (bmp == null || bmp.isRecycled) {
                        "取帧失败：${SjPrivilegeChannel.diagnostic()}"
                    } else {
                        when (mode) {
                            SjVisionPicker.MODE_COLOR -> "点一下目标颜色，放大镜辅助定位"
                            SjVisionPicker.MODE_AREA -> "拖框选择识别限定区域"
                            else -> "拖框圈出要找的小图案（尽量只框特征本身）"
                        }
                    }
                statusView?.text = status
                panelCanvas?.invalidate()
            }
    }

    private fun confirm() {
        val bmp = frame
        if (bmp == null || bmp.isRecycled) {
            SjVisionPicker.post(SjVisionPickResult(mode))
            hide()
            return
        }
        when (mode) {
            SjVisionPicker.MODE_COLOR -> {
                val p = pickPoint
                if (p == null) {
                    status = "请先点一下目标颜色"
                    statusView?.text = status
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
                    statusView?.text = status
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
                    statusView?.text = status
                    return
                }
                val left = r.left.toInt().coerceIn(0, bmp.width - 2)
                val top = r.top.toInt().coerceIn(0, bmp.height - 2)
                val w = r.width().toInt().coerceIn(2, bmp.width - left)
                val h = r.height().toInt().coerceIn(2, bmp.height - top)
                val cut = Bitmap.createBitmap(bmp, left, top, w, h)
                captureJob?.cancel()
                captureJob =
                    scope.launch {
                        val name =
                            withContext(Dispatchers.IO) {
                                SjVisionRuntime.saveTemplate(cut)
                            }
                        cut.recycle()
                        SjVisionPicker.post(SjVisionPickResult(mode, templateName = name))
                        hide()
                    }
                return
            }
        }
        hide()
    }

    /** 收起悬浮球与采集层；取消时不向编辑器回传结果。 */
    fun hide() {
        if (!active) return
        active = false
        captureJob?.cancel()
        captureJob = null
        hidePanel()
        hideBall()
        frame?.recycle()
        frame = null
        box = null
        pickPoint = null
        service = null
        wm = null
    }

    private fun hideBall() {
        val v = ballView ?: return
        ballView = null
        ballParams = null
        runCatching { wm?.removeView(v) }
    }

    private fun hidePanel() {
        val v = panelView ?: return
        panelView = null
        panelCanvas = null
        statusView = null
        runCatching { wm?.removeView(v) }
    }

    private class PickerView(context: android.content.Context) : View(context) {
        private val maskPaint = Paint().apply { color = Color.argb(150, 0, 0, 0) }
        private val borderPaint =
            Paint().apply {
                color = Color.rgb(201, 242, 126)
                style = Paint.Style.STROKE
                strokeWidth = 3f
            }
        private val lensPaint = Paint().apply { color = Color.WHITE }
        private val lensBorder =
            Paint().apply {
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
                val pickedColor =
                    bmp.getPixel(p.first.coerceIn(0, bmp.width - 1), p.second.coerceIn(0, bmp.height - 1))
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
                        box =
                            RectF(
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
}
