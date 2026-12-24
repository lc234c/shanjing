package app.shanjing.gesture

actual fun sjGestureShowOverlay(): String? = "手势连点悬浮面板只在手机端可用"

actual fun sjGestureHideOverlay() = Unit

actual fun sjGestureIsRunning(): Boolean = false
