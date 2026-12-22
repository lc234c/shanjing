package app.shanjing

import li.gkd.app.MainActivity

/**
 * 闪净自有启动 Activity 入口（独立化第一步）。
 *
 * 设计：继承上游 [MainActivity]，完整复用其启动流程（Splash、EdgeToEdge、
 * 权限请求、VM 注册、StatusService、AppRoot Compose 内容等）。
 * Manifest 将 LAUNCHER intent-filter 指向本类；上游 MainActivity 仍保留声明，
 * 供 EntryActivity / NotificationDispatcher / PrivilegeContext 里写死的
 * ComponentName 显式启动，避免破坏这些入口链路。
 *
 * 第二步逐模块替换依赖时，可在此逐步覆写启动逻辑，最终脱离 [MainActivity]。
 */
class ShanjingMainActivity : MainActivity()
