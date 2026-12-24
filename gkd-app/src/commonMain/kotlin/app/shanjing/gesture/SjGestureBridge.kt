package app.shanjing.gesture

/** 打开手势连点悬浮面板（仅 Android 端可用）。返回错误文案，null 表示成功。 */
expect fun sjGestureShowOverlay(): String?

/** 关闭手势连点悬浮面板并停止回放。 */
expect fun sjGestureHideOverlay()

/** 当前是否正在回放；无障碍服务用它暂停另外三路，避免抢点击。 */
expect fun sjGestureIsRunning(): Boolean
