package ai.uebox.rebox.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** 线性图标，24 网格、1.8 线宽、圆头。颜色由 Icon 的 tint 决定 */
object RbIcons {
    private fun icon(name: String, block: PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                pathBuilder = block,
            )
        }.build()

    val Back = icon("back") { moveTo(15f, 5f); lineTo(8f, 12f); lineTo(15f, 19f) }
    val Chevron = icon("chevron") { moveTo(9f, 6f); lineTo(15f, 12f); lineTo(9f, 18f) }
    val Send = icon("send") {
        moveTo(12f, 19f); lineTo(12f, 5f)
        moveTo(6f, 11f); lineTo(12f, 5f); lineTo(18f, 11f)
    }
    val Stop = icon("stop") {
        moveTo(8f, 7f); lineTo(16f, 7f); quadTo(17f, 7f, 17f, 8f); lineTo(17f, 16f); quadTo(17f, 17f, 16f, 17f)
        lineTo(8f, 17f); quadTo(7f, 17f, 7f, 16f); lineTo(7f, 8f); quadTo(7f, 7f, 8f, 7f); close()
    }
    val ArrowDown = icon("arrowDown") {
        moveTo(12f, 5f); lineTo(12f, 19f)
        moveTo(6f, 13f); lineTo(12f, 19f); lineTo(18f, 13f)
    }
    val ChevronDown = icon("chevronDown") { moveTo(7f, 10f); lineTo(12f, 15f); lineTo(17f, 10f) }
    val Copy = icon("copy") {
        moveTo(10f, 8f); lineTo(18f, 8f); quadTo(20f, 8f, 20f, 10f); lineTo(20f, 18f); quadTo(20f, 20f, 18f, 20f)
        lineTo(10f, 20f); quadTo(8f, 20f, 8f, 18f); lineTo(8f, 10f); quadTo(8f, 8f, 10f, 8f); close()
        moveTo(16f, 8f); lineTo(16f, 6f); quadTo(16f, 4f, 14f, 4f); lineTo(6f, 4f); quadTo(4f, 4f, 4f, 6f)
        lineTo(4f, 14f); quadTo(4f, 16f, 6f, 16f); lineTo(8f, 16f)
    }
    val Scan = icon("scan") {
        moveTo(4f, 9f); lineTo(4f, 6f); quadTo(4f, 4f, 6f, 4f); lineTo(9f, 4f)
        moveTo(15f, 4f); lineTo(18f, 4f); quadTo(20f, 4f, 20f, 6f); lineTo(20f, 9f)
        moveTo(20f, 15f); lineTo(20f, 18f); quadTo(20f, 20f, 18f, 20f); lineTo(15f, 20f)
        moveTo(9f, 20f); lineTo(6f, 20f); quadTo(4f, 20f, 4f, 18f); lineTo(4f, 15f)
        moveTo(7.5f, 12f); lineTo(16.5f, 12f)
    }
    val Pin = icon("pin") {
        moveTo(9f, 4f); lineTo(15f, 4f); moveTo(10f, 4f); lineTo(10f, 9f); lineTo(7f, 13f); lineTo(17f, 13f)
        lineTo(14f, 9f); lineTo(14f, 4f); moveTo(12f, 13f); lineTo(12f, 20f)
    }
    val Archive = icon("archive") {
        moveTo(4f, 5f); lineTo(20f, 5f); lineTo(20f, 9f); lineTo(4f, 9f); close()
        moveTo(5f, 9f); lineTo(5f, 19f); lineTo(19f, 19f); lineTo(19f, 9f); moveTo(10f, 13f); lineTo(14f, 13f)
    }
    val Pencil = icon("pencil") {
        moveTo(4f, 20f); lineTo(8f, 19f); lineTo(19f, 8f); lineTo(16f, 5f); lineTo(5f, 16f); close()
        moveTo(14f, 7f); lineTo(17f, 10f)
    }
    val Search = icon("search") {
        moveTo(11f, 4f); quadTo(18f, 4f, 18f, 11f); quadTo(18f, 18f, 11f, 18f); quadTo(4f, 18f, 4f, 11f)
        quadTo(4f, 4f, 11f, 4f); close(); moveTo(16f, 16f); lineTo(20f, 20f)
    }
    val Chip = icon("chip") {
        moveTo(7f, 7f); lineTo(17f, 7f); lineTo(17f, 17f); lineTo(7f, 17f); close()
        moveTo(10f, 7f); lineTo(10f, 4f); moveTo(14f, 7f); lineTo(14f, 4f); moveTo(10f, 17f); lineTo(10f, 20f)
        moveTo(14f, 17f); lineTo(14f, 20f); moveTo(7f, 10f); lineTo(4f, 10f); moveTo(7f, 14f); lineTo(4f, 14f)
        moveTo(17f, 10f); lineTo(20f, 10f); moveTo(17f, 14f); lineTo(20f, 14f)
    }
    val Bulb = icon("bulb") {
        moveTo(9f, 18f); lineTo(15f, 18f); moveTo(10f, 21f); lineTo(14f, 21f)
        moveTo(9f, 15f); quadTo(6f, 13f, 6f, 9.5f); quadTo(6f, 4f, 12f, 4f); quadTo(18f, 4f, 18f, 9.5f)
        quadTo(18f, 13f, 15f, 15f); close()
    }
    val Shield = icon("shield") {
        moveTo(12f, 3f); lineTo(19f, 6f); lineTo(19f, 11f); quadTo(19f, 17f, 12f, 21f); quadTo(5f, 17f, 5f, 11f)
        lineTo(5f, 6f); close()
    }
    val Folder = icon("folder") {
        moveTo(4f, 6f); lineTo(9f, 6f); lineTo(11f, 8f); lineTo(20f, 8f); lineTo(20f, 18f); lineTo(4f, 18f); close()
    }
    val Mic = icon("mic") {
        moveTo(12f, 3f); quadTo(15f, 3f, 15f, 6f); lineTo(15f, 11f); quadTo(15f, 14f, 12f, 14f)
        quadTo(9f, 14f, 9f, 11f); lineTo(9f, 6f); quadTo(9f, 3f, 12f, 3f); close()
        moveTo(6f, 11f); quadTo(6f, 17f, 12f, 17f); quadTo(18f, 17f, 18f, 11f); moveTo(12f, 17f); lineTo(12f, 21f)
    }
    val Retry = icon("retry") {
        moveTo(19f, 12f); quadTo(19f, 19f, 12f, 19f); quadTo(5f, 19f, 5f, 12f); quadTo(5f, 5f, 12f, 5f); lineTo(16f, 5f)
        moveTo(13f, 2f); lineTo(16f, 5f); lineTo(13f, 8f)
    }
    val Camera = icon("camera") {
        moveTo(5f, 7.5f); lineTo(8f, 7.5f); lineTo(9.5f, 5f); lineTo(14.5f, 5f); lineTo(16f, 7.5f); lineTo(19f, 7.5f)
        quadTo(21f, 7.5f, 21f, 9.5f); lineTo(21f, 17f); quadTo(21f, 19f, 19f, 19f); lineTo(5f, 19f)
        quadTo(3f, 19f, 3f, 17f); lineTo(3f, 9.5f); quadTo(3f, 7.5f, 5f, 7.5f); close()
        moveTo(8.5f, 13f); arcTo(3.5f, 3.5f, 0f, false, false, 15.5f, 13f); arcTo(3.5f, 3.5f, 0f, false, false, 8.5f, 13f); close()
    }
    val Photo = icon("photo") {
        moveTo(6f, 4f); lineTo(18f, 4f); quadTo(20f, 4f, 20f, 6f); lineTo(20f, 18f); quadTo(20f, 20f, 18f, 20f)
        lineTo(6f, 20f); quadTo(4f, 20f, 4f, 18f); lineTo(4f, 6f); quadTo(4f, 4f, 6f, 4f); close()
        moveTo(7.5f, 9f); arcTo(1.5f, 1.5f, 0f, false, false, 10.5f, 9f); arcTo(1.5f, 1.5f, 0f, false, false, 7.5f, 9f); close()
        moveTo(4f, 16.5f); lineTo(9f, 12f); lineTo(13f, 15.5f); lineTo(15.5f, 13f); lineTo(20f, 17f)
    }
    val File = icon("file") {
        moveTo(7f, 3f); lineTo(14f, 3f); lineTo(19f, 8f); lineTo(19f, 19f); quadTo(19f, 21f, 17f, 21f)
        lineTo(7f, 21f); quadTo(5f, 21f, 5f, 19f); lineTo(5f, 5f); quadTo(5f, 3f, 7f, 3f); close()
        moveTo(14f, 3f); lineTo(14f, 8f); lineTo(19f, 8f)
    }
    val Play = icon("play") { moveTo(8f, 5.5f); lineTo(18.5f, 12f); lineTo(8f, 18.5f); close() }
    val Pause = icon("pause") { moveTo(9f, 6f); lineTo(9f, 18f); moveTo(15f, 6f); lineTo(15f, 18f) }
    val Cube = icon("cube") {
        moveTo(12f, 3f); lineTo(20f, 7.5f); lineTo(20f, 16.5f); lineTo(12f, 21f); lineTo(4f, 16.5f); lineTo(4f, 7.5f); close()
        moveTo(4f, 7.5f); lineTo(12f, 12f); lineTo(20f, 7.5f); moveTo(12f, 12f); lineTo(12f, 21f)
    }
    val Target = icon("target") {
        moveTo(3.5f, 12f); arcTo(8.5f, 8.5f, 0f, false, false, 20.5f, 12f); arcTo(8.5f, 8.5f, 0f, false, false, 3.5f, 12f); close()
        moveTo(8f, 12f); arcTo(4f, 4f, 0f, false, false, 16f, 12f); arcTo(4f, 4f, 0f, false, false, 8f, 12f); close()
    }
    val Team = icon("team") {
        moveTo(6f, 8.5f); arcTo(3f, 3f, 0f, false, false, 12f, 8.5f); arcTo(3f, 3f, 0f, false, false, 6f, 8.5f); close()
        moveTo(3f, 19f); quadTo(3f, 14f, 9f, 14f); quadTo(15f, 14f, 15f, 19f)
        moveTo(15f, 5.6f); quadTo(18f, 5.8f, 18f, 8.5f); quadTo(18f, 11.2f, 15f, 11.4f)
        moveTo(17f, 14.3f); quadTo(21f, 15f, 21f, 19f)
    }
    val Spark = icon("spark") {
        moveTo(12f, 3f); quadTo(13f, 11f, 21f, 12f); quadTo(13f, 13f, 12f, 21f); quadTo(11f, 13f, 3f, 12f); quadTo(11f, 11f, 12f, 3f); close()
    }
    val Gauge = icon("gauge") {
        moveTo(4f, 17f); arcTo(8.5f, 8.5f, 0f, true, true, 20f, 17f)
        moveTo(12f, 14f); lineTo(16f, 9f)
    }
    val Download = icon("download") {
        moveTo(12f, 4f); lineTo(12f, 15f)
        moveTo(7f, 10.5f); lineTo(12f, 15.5f); lineTo(17f, 10.5f)
        moveTo(5f, 19.5f); lineTo(19f, 19.5f)
    }
    val Share = icon("share") {
        moveTo(12f, 15f); lineTo(12f, 4f)
        moveTo(8f, 8f); lineTo(12f, 4f); lineTo(16f, 8f)
        moveTo(8f, 11.5f); lineTo(6.5f, 11.5f); quadTo(5f, 11.5f, 5f, 13f); lineTo(5f, 18.5f); quadTo(5f, 20f, 6.5f, 20f)
        lineTo(17.5f, 20f); quadTo(19f, 20f, 19f, 18.5f); lineTo(19f, 13f); quadTo(19f, 11.5f, 17.5f, 11.5f); lineTo(16f, 11.5f)
    }
    val Plus = icon("plus") { moveTo(12f, 5f); lineTo(12f, 19f); moveTo(5f, 12f); lineTo(19f, 12f) }
    val Check = icon("check") { moveTo(5f, 12.5f); lineTo(10f, 17.5f); lineTo(19f, 7f) }
    val Close = icon("close") { moveTo(6f, 6f); lineTo(18f, 18f); moveTo(18f, 6f); lineTo(6f, 18f) }
    val Sliders = icon("sliders") {
        moveTo(4f, 7f); lineTo(14f, 7f); moveTo(18f, 7f); lineTo(20f, 7f)
        moveTo(4f, 17f); lineTo(6f, 17f); moveTo(10f, 17f); lineTo(20f, 17f)
        moveTo(16f, 5f); lineTo(16f, 9f); moveTo(8f, 15f); lineTo(8f, 19f)
    }
    val Tool = icon("tool") { moveTo(13f, 3f); lineTo(5f, 13.5f); lineTo(11.5f, 13.5f); lineTo(10.5f, 21f); lineTo(19f, 10f); lineTo(12.5f, 10f); close() }
    val Link = icon("link") {
        moveTo(10f, 14f); lineTo(14f, 10f)
        moveTo(11f, 6.5f); lineTo(13f, 4.5f); quadTo(16.5f, 1.5f, 19.5f, 4.5f); quadTo(22.5f, 7.5f, 19.5f, 11f); lineTo(17.5f, 13f)
        moveTo(13f, 17.5f); lineTo(11f, 19.5f); quadTo(7.5f, 22.5f, 4.5f, 19.5f); quadTo(1.5f, 16.5f, 4.5f, 13f); lineTo(6.5f, 11f)
    }
    val Clipboard = icon("clipboard") {
        moveTo(9f, 4f); lineTo(15f, 4f); lineTo(15f, 7f); lineTo(9f, 7f); close()
        moveTo(9f, 5.5f); lineTo(7f, 5.5f); quadTo(5f, 5.5f, 5f, 7.5f); lineTo(5f, 19f); quadTo(5f, 21f, 7f, 21f)
        lineTo(17f, 21f); quadTo(19f, 21f, 19f, 19f); lineTo(19f, 7.5f); quadTo(19f, 5.5f, 17f, 5.5f); lineTo(15f, 5.5f)
    }
    val Trash = icon("trash") {
        moveTo(4f, 7f); lineTo(20f, 7f)
        moveTo(9f, 7f); lineTo(9f, 4.5f); lineTo(15f, 4.5f); lineTo(15f, 7f)
        moveTo(6.5f, 7f); lineTo(7.5f, 20f); lineTo(16.5f, 20f); lineTo(17.5f, 7f)
    }
    val Desktop = icon("desktop") {
        moveTo(4f, 5f); lineTo(20f, 5f); quadTo(21f, 5f, 21f, 6f); lineTo(21f, 15f); quadTo(21f, 16f, 20f, 16f)
        lineTo(4f, 16f); quadTo(3f, 16f, 3f, 15f); lineTo(3f, 6f); quadTo(3f, 5f, 4f, 5f); close()
        moveTo(9f, 20f); lineTo(15f, 20f); moveTo(12f, 16f); lineTo(12f, 20f)
    }
    val Cloud = icon("cloud") {
        moveTo(7f, 18f); quadTo(3f, 18f, 3f, 14.5f); quadTo(3f, 11f, 6.8f, 11f); quadTo(7.5f, 6f, 12f, 6f)
        quadTo(16.5f, 6f, 17.3f, 10.5f); quadTo(21f, 11f, 21f, 14.5f); quadTo(21f, 18f, 17f, 18f); close()
    }
    val Refresh = icon("refresh") {
        moveTo(20f, 12f); quadTo(20f, 20f, 12f, 20f); quadTo(6f, 20f, 4.5f, 15f)
        moveTo(4f, 12f); quadTo(4f, 4f, 12f, 4f); quadTo(18f, 4f, 19.5f, 9f)
        moveTo(19.5f, 4.5f); lineTo(19.5f, 9f); lineTo(15f, 9f)
        moveTo(4.5f, 19.5f); lineTo(4.5f, 15f); lineTo(9f, 15f)
    }
}
