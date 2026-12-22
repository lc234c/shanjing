/*
 * 闪净 —— 自有图标聚合层（脱离上游 li.gkd.app.ui.component.GkIcons）
 *
 * 收录闪净自有页面实际用到的图标符号：
 *   - Material Icons（androidx.compose.material.icons，第三方库，非上游 GKD）
 *   - 闪净手绘图标（原 li.gkd.app.ui.icon.*，此处内联其路径数据，做到零上游依赖）
 *
 * 上游代码仍继续使用 li.gkd.app.ui.component.GkIcons，两者并存互不冲突。
 * 手绘图标路径数据原样内联，视觉与上游完全一致。
 *
 * 第五步（step2e）补充：SettingsPage / PolicyPage 用到的 12 个符号 +
 * GkAppIcon 的 fallback 图标 AndroidHead（内联为 sjAndroidHead）。
 */
package app.shanjing.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.automirrored.outlined.Rule
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.RocketLaunch
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.group
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

object SjIcons {
    // ---- Material Icons 转发 ----
    val Add: ImageVector get() = Icons.Outlined.Add
    val Category: ImageVector get() = Icons.Filled.Category
    val Check: ImageVector get() = Icons.Outlined.Check
    val ContentCopy: ImageVector get() = Icons.Outlined.ContentCopy
    val Edit: ImageVector get() = Icons.Outlined.Edit
    val HelpOutline: ImageVector get() = Icons.AutoMirrored.Outlined.HelpOutline
    val History: ImageVector get() = Icons.Default.History
    val Info: ImageVector get() = Icons.Outlined.Info
    val Key: ImageVector get() = Icons.Outlined.Key
    val Layers: ImageVector get() = Icons.Outlined.Layers
    val Lock: ImageVector get() = Icons.Outlined.Lock
    val Notifications: ImageVector get() = Icons.Outlined.Notifications
    val RocketLaunch: ImageVector get() = Icons.Outlined.RocketLaunch
    val Rule: ImageVector get() = Icons.AutoMirrored.Outlined.Rule
    val Sort: ImageVector get() = Icons.AutoMirrored.Filled.Sort
    val Settings: ImageVector get() = Icons.Outlined.Settings
    val Share: ImageVector get() = Icons.Default.Share

    // ---- 闪净手绘图标（内联路径数据）----
    val AndroidHead: ImageVector get() = sjAndroidHead
    val Bolt: ImageVector get() = sjBolt
    val ChannelMoveAxis: ImageVector get() = sjChannelMoveAxis
    val ChannelSearch: ImageVector get() = sjChannelSearch
    val FlashOn: ImageVector get() = sjFlashOn
    val Flowchart: ImageVector get() = sjFlowchart
    val FrameInspect: ImageVector get() = sjFrameInspect
    val PageInfo: ImageVector get() = sjPageInfo
    val StackedDocuments: ImageVector get() = sjStackedDocuments
}

// 描边图标 helper（24 视口 + 1.8 描边，与 Material 图标同尺寸可混用）
private fun sjStrokeIcon(name: String, pathData: String, width: Float = 1.8f): ImageVector =
    ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        )
        .addPath(
            pathData = PathParser().parsePathString(pathData).toNodes(),
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = width,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        )
        .build()

/** 一词：放大镜 */
private val sjChannelSearch: ImageVector by lazy {
    sjStrokeIcon(
        "ChannelSearch",
        "M10.5,5 C13.54,5 16,7.46 16,10.5 C16,13.54 13.54,16 10.5,16 " +
            "C7.46,16 5,13.54 5,10.5 C5,7.46 7.46,5 10.5,5 Z " +
            "M14.6,14.6 L19,19",
    )
}

/** 一指：竖双箭头 + 右箭头 */
private val sjChannelMoveAxis: ImageVector by lazy {
    sjStrokeIcon(
        "ChannelMoveAxis",
        "M7,20 L7,4 M4,7 L7,4 L10,7 M4,17 L7,20 L10,17 " +
            "M13,12 L20,12 M17,9 L20,12 L17,15",
    )
}

private val sjBolt: ImageVector by lazy {
    ImageVector.Builder(
            name = "Bolt",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        )
        .apply {
            path(fill = SolidColor(Color.Black)) {
                moveTo(10.55f, 18.2f)
                lineTo(15.73f, 12f)
                horizontalLineToRelative(-4f)
                lineTo(12.45f, 6.32f)
                lineTo(7.83f, 13f)
                horizontalLineTo(11.3f)
                lineToRelative(-0.75f, 5.2f)
                close()
                moveTo(8f, 22f)
                lineTo(9f, 15f)
                horizontalLineTo(4f)
                lineTo(13f, 2f)
                horizontalLineToRelative(2f)
                lineToRelative(-1f, 8f)
                horizontalLineToRelative(6f)
                lineTo(10f, 22f)
                horizontalLineTo(8f)
                close()
            }
        }
        .build()
}

private val sjStackedDocuments: ImageVector by lazy {
    ImageVector.Builder(
            name = "StackedDocuments",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        )
        .apply {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(5f, 17f)
                curveTo(3.9f, 17f, 3f, 16.1f, 3f, 15f)
                lineTo(3f, 5f)
                curveTo(3f, 3.9f, 3.9f, 3f, 5f, 3f)
                lineTo(15f, 3f)
                curveTo(16.1f, 3f, 17f, 3.9f, 17f, 5f)
                moveTo(9f, 7f)
                lineTo(19f, 7f)
                curveTo(20.1f, 7f, 21f, 7.9f, 21f, 9f)
                lineTo(21f, 19f)
                curveTo(21f, 20.1f, 20.1f, 21f, 19f, 21f)
                lineTo(9f, 21f)
                curveTo(7.9f, 21f, 7f, 20.1f, 7f, 19f)
                lineTo(7f, 9f)
                curveTo(7f, 7.9f, 7.9f, 7f, 9f, 7f)
                close()
                moveTo(11f, 12f)
                lineTo(16f, 12f)
                moveTo(11f, 16f)
                lineTo(14f, 16f)
            }
        }
        .build()
}

private val sjFlowchart: ImageVector by lazy {
    ImageVector.Builder(
            name = "Flowchart",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 960f,
            viewportHeight = 960f,
        )
        .apply {
            group(translationY = 960f) {
                addPath(
                    pathData =
                        PathParser()
                            .parsePathString(
                                "M600-160v-80H440v-200h-80v80H80v-240h280v80h80v-200h160v-80h280v240H600v-80h-80v320h80v-80h280v240H600Zm80-80h120v-80H680v80ZM160-440h120v-80H160v80Zm520-200h120v-80H680v80Zm0 400v-80 80ZM280-440v-80 80Zm400-200v-80 80Z",
                            )
                            .toNodes(),
                    fill = SolidColor(Color.Black),
                )
            }
        }
        .build()
}

/** GkAppIcon 的 fallback：机器人头像 */
private val sjAndroidHead: ImageVector by lazy {
    ImageVector.Builder(
            name = "AndroidHead",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        )
        .apply {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(7f, 7f)
                lineTo(5f, 4f)
                moveTo(17f, 7f)
                lineTo(19f, 4f)
                moveTo(3f, 18f)
                lineTo(3f, 16f)
                arcTo(9f, 9f, 0f, false, true, 21f, 16f)
                lineTo(21f, 18f)
                close()
            }
            path(fill = SolidColor(Color.Black)) {
                moveTo(9f, 13f)
                arcTo(1f, 1f, 0f, true, true, 7f, 13f)
                arcTo(1f, 1f, 0f, true, true, 9f, 13f)
                close()
                moveTo(17f, 13f)
                arcTo(1f, 1f, 0f, true, true, 15f, 13f)
                arcTo(1f, 1f, 0f, true, true, 17f, 13f)
                close()
            }
        }
        .build()
}

/** 闪电（开启自动识别） */
private val sjFlashOn: ImageVector by lazy {
    ImageVector.Builder(
            name = "FlashOn",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 960f,
            viewportHeight = 960f,
        )
        .apply {
            path(fill = SolidColor(Color.Black)) {
                moveToRelative(480f, 624f)
                lineToRelative(128f, -184f)
                lineTo(494f, 440f)
                lineToRelative(80f, -280f)
                lineTo(360f, 160f)
                verticalLineToRelative(320f)
                horizontalLineToRelative(120f)
                verticalLineToRelative(144f)
                close()
                moveTo(400f, 880f)
                verticalLineToRelative(-320f)
                lineTo(280f, 560f)
                verticalLineToRelative(-480f)
                horizontalLineToRelative(400f)
                lineToRelative(-80f, 280f)
                horizontalLineToRelative(160f)
                lineTo(400f, 880f)
                close()
                moveTo(480f, 480f)
                lineTo(360f, 480f)
                horizontalLineToRelative(120f)
                close()
            }
        }
        .build()
}

/** 框选检查（配置页图标） */
private val sjFrameInspect: ImageVector by lazy {
    ImageVector.Builder(
            name = "FrameInspect",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 960f,
            viewportHeight = 960f,
        )
        .apply {
            group(translationY = 960f) {
                addPath(
                    pathData =
                        PathParser()
                            .parsePathString(
                                "M450-420q38 0 64-26t26-64q0-38-26-64t-64-26q-38 0-64 26t-26 64q0 38 26 64t64 26Z" +
                                    "m193 160L538-365q-20 13-42.5 19t-45.5 6q-71 0-120.5-49.5T280-510q0-71 49.5-120.5T450-680q71 0 120.5 49.5T620-510q0 23-6.5 45.5T594-422l106 106-57 56Z" +
                                    "M200-120q-33 0-56.5-23.5T120-200v-160h80v160h160v80H200Z" +
                                    "m400 0v-80h160v-160h80v160q0 33-23.5 56.5T760-120H600Z" +
                                    "M120-600v-160q0-33 23.5-56.5T200-840h160v80H200v160h-80Z" +
                                    "m640 0v-160H600v-80h160q33 0 56.5 23.5T840-760v160h-80Z",
                            )
                            .toNodes(),
                    fill = SolidColor(Color.Black),
                )
            }
        }
        .build()
}

/** 页面说明（提示文字图标） */
private val sjPageInfo: ImageVector by lazy {
    ImageVector.Builder(
            name = "PageInfo",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 960f,
            viewportHeight = 960f,
        )
        .apply {
            path(fill = SolidColor(Color.Black)) {
                moveTo(710f, 810f)
                quadTo(647f, 810f, 603.5f, 766.5f)
                quadTo(560f, 723f, 560f, 660f)
                quadTo(560f, 597f, 603.5f, 553.5f)
                quadTo(647f, 510f, 710f, 510f)
                quadTo(773f, 510f, 816.5f, 553.5f)
                quadTo(860f, 597f, 860f, 660f)
                quadTo(860f, 723f, 816.5f, 766.5f)
                quadTo(773f, 810f, 710f, 810f)
                close()
                moveTo(710f, 730f)
                quadTo(739f, 730f, 759.5f, 709.5f)
                quadTo(780f, 689f, 780f, 660f)
                quadTo(780f, 631f, 759.5f, 610.5f)
                quadTo(739f, 590f, 710f, 590f)
                quadTo(681f, 590f, 660.5f, 610.5f)
                quadTo(640f, 631f, 640f, 660f)
                quadTo(640f, 689f, 660.5f, 709.5f)
                quadTo(681f, 730f, 710f, 730f)
                close()
                moveTo(160f, 700f)
                lineTo(160f, 620f)
                lineTo(480f, 620f)
                lineTo(480f, 700f)
                lineTo(160f, 700f)
                close()
                moveTo(250f, 450f)
                quadTo(187f, 450f, 143.5f, 406.5f)
                quadTo(100f, 363f, 100f, 300f)
                quadTo(100f, 237f, 143.5f, 193.5f)
                quadTo(187f, 150f, 250f, 150f)
                quadTo(313f, 150f, 356.5f, 193.5f)
                quadTo(400f, 237f, 400f, 300f)
                quadTo(400f, 363f, 356.5f, 406.5f)
                quadTo(313f, 450f, 250f, 450f)
                close()
                moveTo(250f, 370f)
                quadTo(279f, 370f, 299.5f, 349.5f)
                quadTo(320f, 329f, 320f, 300f)
                quadTo(320f, 271f, 299.5f, 250.5f)
                quadTo(279f, 230f, 250f, 230f)
                quadTo(221f, 230f, 200.5f, 250.5f)
                quadTo(180f, 271f, 180f, 300f)
                quadTo(180f, 329f, 200.5f, 349.5f)
                quadTo(221f, 370f, 250f, 370f)
                close()
                moveTo(480f, 340f)
                lineTo(480f, 260f)
                lineTo(800f, 260f)
                lineTo(800f, 340f)
                lineTo(480f, 340f)
                close()
            }
        }
        .build()
}
