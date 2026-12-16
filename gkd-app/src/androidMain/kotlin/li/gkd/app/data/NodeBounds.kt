/*
 * 闪净 —— 基于 gkd-kit/gkd 修改 (GPL-3.0-only)
 *
 * 用公开 API 取控件边界。
 *
 * 原来用的是 `node.toHidden.boundsInScreen`（gkd-hidden-api 的桩类），
 * 但那些桩类是 compileOnly、运行时不打包 —— 一旦执行到就是 NoClassDefFoundError。
 * 公开的 getBoundsInScreen 拿到的矩形完全一样，没有任何理由继续用隐藏 API。
 */
package li.gkd.app.data

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo

fun AccessibilityNodeInfo.publicBounds(): Rect =
    Rect().also { runCatching { getBoundsInScreen(it) } }
