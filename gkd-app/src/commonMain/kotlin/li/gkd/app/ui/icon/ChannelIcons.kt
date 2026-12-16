/*
 * 闪净 —— 基于 gkd-kit/gkd 修改 (GPL-3.0-only)
 *
 * 首页「识别方式」两条通道的图标，按设计稿手绘：
 *   一词  放大镜（认字 + 倒计时确认）
 *   一指  竖双箭头 + 右箭头（订阅 + 本地规则，一指点下去）
 *
 * 全部用 24 视口 + 1.8 描边，靠 Icon 的 tint 上色，和 Material 图标同尺寸可混用。
 */
package li.gkd.app.ui.icon

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

private fun strokeIcon(
    name: String,
    pathData: String,
    width: Float = 1.8f,
): ImageVector =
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

/** 一词：放大镜。圆用四段三次贝塞尔画，避免 arc 在不同渲染器上的差异。 */
val ChannelSearch: ImageVector by lazy {
    strokeIcon(
        "ChannelSearch",
        "M10.5,5 C13.54,5 16,7.46 16,10.5 C16,13.54 13.54,16 10.5,16 " +
            "C7.46,16 5,13.54 5,10.5 C5,7.46 7.46,5 10.5,5 Z " +
            "M14.6,14.6 L19,19",
    )
}

/** 一指：左侧竖双箭头，右侧一个右箭头。 */
val ChannelMoveAxis: ImageVector by lazy {
    strokeIcon(
        "ChannelMoveAxis",
        "M7,20 L7,4 M4,7 L7,4 L10,7 M4,17 L7,20 L10,17 " +
            "M13,12 L20,12 M17,9 L20,12 L17,15",
    )
}
