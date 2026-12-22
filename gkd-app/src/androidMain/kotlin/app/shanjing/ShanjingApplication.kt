package app.shanjing

import li.gkd.app.App

/**
 * 闪净自有 Application 入口（独立化第一步）。
 *
 * 设计：继承上游 [App]，完整复用其初始化链（Db、订阅仓库、无障碍、
 * 权限、通知、匹配规则等）与全局单例 `li.gkd.app.app`。
 * 由于 [App] 的 `init` 块会把 this 赋给 innerApp，`app` getter 会自动
 * 指向本实例，所有依赖 `li.gkd.app.app` 的上游与闪净代码均无感。
 *
 * 第二步逐模块替换依赖时，可在此逐步覆写初始化方法，最终脱离 [App]。
 */
class ShanjingApplication : App()
