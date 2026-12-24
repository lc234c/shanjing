package app.shanjing.gesture

import li.gkd.app.service.A11yService.Companion.instance

actual fun sjGestureShowOverlay(): String? {
    val service = instance ?: return "无障碍服务未连接，请先开启闪净无障碍权限"
    return SjGestureOverlayController.show(service)
}

actual fun sjGestureHideOverlay() = SjGestureOverlayController.hide()

/**
 * 是否因手势连点正在回放而暂停另外三路（1.8.1d）。
 *
 * 运行与否只看悬浮工具栏 ▶ 启动、顶部状态栏 ‖ 暂停 / ■ 停止，
 * 与设置页总开关解耦；且只在回放协程确实活跃、未暂停、未卡死时才放行互斥。
 */
actual fun sjGestureIsRunning(): Boolean = SjGestureRuntime.isBlockingOtherChannels()
