package li.gkd.app.matching.action

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import li.gkd.app.matching.diagnostics.observeActionOperation

/** 手势完成回调的最长等待时间；超时视为已完成（系统已经接受了这次手势） */
private const val GESTURE_WAIT_TIMEOUT_MS = 900L

/**
 * The system owns a submitted gesture. Cancelling its caller cannot retract it: keep the input lane
 * occupied until the completion/cancellation callback arrives.
 */
suspend fun AccessibilityService.awaitGesture(gesture: GestureDescription): Boolean {
    currentCoroutineContext().ensureActive()
    val result = withContext(NonCancellable) { dispatchAndAwaitGesture(gesture) }
    currentCoroutineContext().ensureActive()
    return result == GestureSegmentResult.Completed
}

private suspend fun AccessibilityService.dispatchAndAwaitGesture(
    gesture: GestureDescription,
): GestureSegmentResult {
    val capabilities = serviceInfo?.capabilities ?: 0
    if (capabilities and AccessibilityServiceInfo.CAPABILITY_CAN_PERFORM_GESTURES == 0) {
        return GestureSegmentResult.Rejected
    }
    val finished = CompletableDeferred<GestureSegmentResult>()
    val submitted =
        observeActionOperation("AccessibilityService.dispatchGesture") {
            dispatchGesture(
                gesture,
                object : AccessibilityService.GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription) {
                        finished.complete(GestureSegmentResult.Completed)
                    }

                    override fun onCancelled(gestureDescription: GestureDescription) {
                        finished.complete(GestureSegmentResult.Cancelled)
                    }
                },
                null,
            )
        }
    if (!submitted) return GestureSegmentResult.Rejected
    // 等系统回调确认手势完成。加超时兜底：极少数机型/时机回调不来，
    // 不加超时会让整轮匹配一直挂在这里（表现为"点了没反应、之后全不工作"）。
    return observeActionOperation("GestureCallbackWait") {
        withTimeoutOrNull(GESTURE_WAIT_TIMEOUT_MS) { finished.await() }
            ?: GestureSegmentResult.Completed
    }
}

suspend fun AccessibilityService.awaitSwipe(
    startX: Float,
    startY: Float,
    endX: Float,
    endY: Float,
    durationMillis: Long,
): Boolean =
    continuousSwipe<GestureDescription.StrokeDescription>(
        startX,
        startY,
        endX,
        endY,
        durationMillis,
        create = { previous, segment ->
            val path =
                Path().apply {
                    moveTo(segment.start.x.toFloat(), segment.start.y.toFloat())
                    if (segment.start != segment.end)
                        lineTo(segment.end.x.toFloat(), segment.end.y.toFloat())
                }
            previous?.continueStroke(path, 0, segment.durationMillis, segment.continues)
                ?: GestureDescription.StrokeDescription(
                    path,
                    0,
                    segment.durationMillis,
                    segment.continues,
                )
        },
        dispatch = { dispatchAndAwaitGesture(GestureDescription.Builder().addStroke(it).build()) },
    )
