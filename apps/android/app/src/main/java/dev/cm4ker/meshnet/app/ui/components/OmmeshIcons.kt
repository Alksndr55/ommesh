package dev.cm4ker.meshnet.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Icon

/**
 * Exact Ommesh SVG icons from `apps/web/src/components/Icons.tsx` & `apps/web/src/lib/glyphs.ts`.
 * Every path uses the exact 24x24 viewBox, 1.75 strokeWidth, round caps/joins.
 */
object OmmeshIcons {
    private fun strokeIcon(
        name: String,
        strokeWidth: Float = 1.75f,
        strokePaths: List<String> = emptyList(),
        fillPaths: List<String> = emptyList(),
        customStroke: List<Pair<String, Float>> = emptyList()
    ): ImageVector {
        val builder = ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        )
        for (d in strokePaths) {
            builder.addPath(
                pathData = PathParser().parsePathString(d).toNodes(),
                stroke = SolidColor(Color.White),
                strokeLineWidth = strokeWidth,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            )
        }
        for ((d, sw) in customStroke) {
            builder.addPath(
                pathData = PathParser().parsePathString(d).toNodes(),
                stroke = SolidColor(Color.White),
                strokeLineWidth = sw,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            )
        }
        for (d in fillPaths) {
            builder.addPath(
                pathData = PathParser().parsePathString(d).toNodes(),
                fill = SolidColor(Color.White)
            )
        }
        return builder.build()
    }

    private fun circlePath(cx: Float, cy: Float, r: Float): String =
        "M${cx - r},$cy a$r,$r 0 1,0 ${r * 2},0 a$r,$r 0 1,0 -${r * 2},0"

    private fun rectPath(x: Float, y: Float, w: Float, h: Float, rx: Float = 0f): String {
        if (rx <= 0f) return "M$x,$y h$w v$h h-$w Z"
        val r = minOf(rx, w / 2f, h / 2f)
        return "M${x + r},$y h${w - 2 * r} a$r,$r 0 0,1 $r,$r v${h - 2 * r} a$r,$r 0 0,1 -$r,$r h-${w - 2 * r} a$r,$r 0 0,1 -$r,-$r v-${h - 2 * r} a$r,$r 0 0,1 $r,-$r Z"
    }

    val Nodes: ImageVector by lazy {
        strokeIcon(
            name = "Nodes",
            customStroke = listOf("M12 5.5 5.5 17.5h13Z" to 1.5f),
            fillPaths = listOf(
                circlePath(12f, 5.5f, 2.4f),
                circlePath(5.5f, 17.5f, 2.4f),
                circlePath(18.5f, 17.5f, 2.4f)
            )
        )
    }

    val Settings: ImageVector by lazy {
        strokeIcon(
            name = "Settings",
            strokePaths = listOf(
                "M10.54 4.95 10.8 2.48h2.4l.26 2.47 2.49 1.03 1.93-1.57 1.71 1.71-1.57 1.93 1.03 2.49 2.47.26v2.4l-2.47.26-1.03 2.49 1.57 1.93-1.71 1.71-1.93-1.57-2.49 1.03-.26 2.47h-2.4l-.26-2.47-2.49-1.03-1.93 1.57-1.71-1.71 1.57-1.93-1.03-2.49-2.47-.26v-2.4l2.47-.26 1.03-2.49-1.57-1.93 1.71-1.71 1.93 1.57Z",
                circlePath(12f, 12f, 3f)
            )
        )
    }

    /** Exact `AppsIcon` from `apps/web/src/components/Icons.tsx`: 2x2 rounded squares. */
    val Apps: ImageVector by lazy {
        strokeIcon(
            name = "Apps",
            strokePaths = listOf(
                rectPath(4f, 4f, 6.5f, 6.5f, 1.5f),
                rectPath(13.5f, 4f, 6.5f, 6.5f, 1.5f),
                rectPath(4f, 13.5f, 6.5f, 6.5f, 1.5f),
                rectPath(13.5f, 13.5f, 6.5f, 6.5f, 1.5f)
            )
        )
    }

    val Bluetooth: ImageVector by lazy {
        strokeIcon("Bluetooth", strokePaths = listOf("M7 7l10 10-5 4V3l5 4L7 17"))
    }

    val Wifi: ImageVector by lazy {
        strokeIcon(
            "Wifi",
            strokePaths = listOf(
                "M2.5 9a14 14 0 0 1 19 0",
                "M5.5 12.5a9.5 9.5 0 0 1 13 0",
                "M8.5 16a5 5 0 0 1 7 0",
                circlePath(12f, 19.5f, 0.75f)
            )
        )
    }

    val Play: ImageVector by lazy {
        strokeIcon("Play", strokePaths = listOf("M8 5.5v13l10.5-6.5z"))
    }

    val Plus: ImageVector by lazy {
        strokeIcon("Plus", strokePaths = listOf("M12 5v14", "M5 12h14"))
    }

    val Search: ImageVector by lazy {
        strokeIcon("Search", strokePaths = listOf(circlePath(11f, 11f, 6.5f), "M16 16l4.5 4.5"))
    }

    val Close: ImageVector by lazy {
        strokeIcon("Close", strokePaths = listOf("M6 6l12 12", "M18 6L6 18"))
    }

    val Back: ImageVector by lazy {
        strokeIcon("Back", strokePaths = listOf("M15 5l-7 7 7 7"))
    }

    val ChevronRight: ImageVector by lazy {
        strokeIcon("ChevronRight", strokePaths = listOf("M9 5l7 7-7 7"))
    }

    val ChevronDown: ImageVector by lazy {
        strokeIcon("ChevronDown", strokePaths = listOf("M7 10l5 5 5-5"))
    }

    val ChevronUp: ImageVector by lazy {
        strokeIcon("ChevronUp", strokePaths = listOf("M7 14l5-5 5 5"))
    }

    val Sort: ImageVector by lazy {
        strokeIcon("Sort", strokePaths = listOf("M4 7h16", "M7 12h10", "M10 17h4"))
    }

    val Sliders: ImageVector by lazy {
        strokeIcon(
            "Sliders",
            strokePaths = listOf(
                "M4 7h10", "M18 7h2", "M4 17h4", "M12 17h8",
                circlePath(16f, 7f, 2f),
                circlePath(10f, 17f, 2f)
            )
        )
    }

    val Terminal: ImageVector by lazy {
        strokeIcon(
            "Terminal",
            strokePaths = listOf(
                rectPath(3f, 5f, 18f, 14f, 2f),
                "M7 10l3 2-3 2",
                "M12 15h5"
            )
        )
    }

    val Air: ImageVector by lazy {
        strokeIcon(
            "Air",
            strokePaths = listOf(
                "M12 21v-8.5",
                circlePath(12f, 10.5f, 1.6f),
                "M8.3 7a5.2 5.2 0 0 0 0 7",
                "M15.7 7a5.2 5.2 0 0 1 0 7",
                "M5.6 4.4a9 9 0 0 0 0 12.2",
                "M18.4 4.4a9 9 0 0 1 0 12.2"
            )
        )
    }

    val Radio: ImageVector by lazy {
        strokeIcon(
            "Radio",
            strokePaths = listOf(
                circlePath(12f, 13f, 2.5f),
                "M7.5 17.5a6.5 6.5 0 0 1 0-9",
                "M16.5 8.5a6.5 6.5 0 0 1 0 9",
                "M4.5 20.5a10.5 10.5 0 0 1 0-15",
                "M19.5 5.5a10.5 10.5 0 0 1 0 15"
            )
        )
    }

    val Waves: ImageVector by lazy {
        strokeIcon(
            "Waves",
            strokePaths = listOf(
                "M3 8.5c1.5-1.4 3-1.4 4.5 0s3 1.4 4.5 0 3-1.4 4.5 0 3 1.4 4.5 0",
                "M3 13c1.5-1.4 3-1.4 4.5 0s3 1.4 4.5 0 3-1.4 4.5 0 3 1.4 4.5 0",
                "M3 17.5c1.5-1.4 3-1.4 4.5 0s3 1.4 4.5 0 3-1.4 4.5 0 3 1.4 4.5 0"
            )
        )
    }

    val Person: ImageVector by lazy {
        strokeIcon(
            "Person",
            strokePaths = listOf(
                circlePath(12f, 8f, 4f),
                "M4 21c0-4 3.6-7 8-7s8 3 8 7"
            )
        )
    }

    val Gauge: ImageVector by lazy {
        strokeIcon(
            "Gauge",
            strokePaths = listOf(
                "M4.5 16.5a7.5 7.5 0 1 1 15 0",
                "M12 16.5l3.5-4.5"
            )
        )
    }

    val Users: ImageVector by lazy {
        strokeIcon(
            "Users",
            strokePaths = listOf(
                circlePath(9f, 8f, 3.5f),
                "M3 20c0-3.5 2.7-6 6-6s6 2.5 6 6",
                "M16 4.5a3.5 3.5 0 0 1 0 7",
                "M17.5 14.5c2 .8 3.5 2.8 3.5 5.5"
            )
        )
    }

    val Shield: ImageVector by lazy {
        strokeIcon("Shield", strokePaths = listOf("M12 3l7 3v5c0 5-3.5 8.5-7 10-3.5-1.5-7-5-7-10V6z"))
    }

    val Bell: ImageVector by lazy {
        strokeIcon(
            "Bell",
            strokePaths = listOf(
                "M6 16V11a6 6 0 0 1 12 0v5l1.5 2h-15z",
                "M10 20.5a2 2 0 0 0 4 0"
            )
        )
    }

    val BellOff: ImageVector by lazy {
        strokeIcon(
            "BellOff",
            strokePaths = listOf(
                "M8.5 5.2A6 6 0 0 1 18 11v4.5",
                "M6 11v5l-1.5 2H18",
                "M10 20.5a2 2 0 0 0 4 0",
                "M3.5 3.5l17 17"
            )
        )
    }

    val Speaker: ImageVector by lazy {
        strokeIcon(
            "Speaker",
            strokePaths = listOf(
                "M4 9.5h3.5L12 6v12l-4.5-3.5H4z",
                "M15.5 9.5a3.5 3.5 0 0 1 0 5",
                "M18 7a7 7 0 0 1 0 10"
            )
        )
    }

    val At: ImageVector by lazy {
        strokeIcon(
            "At",
            strokePaths = listOf(
                circlePath(12f, 12f, 3.5f),
                "M15.5 12v1.5a2.5 2.5 0 0 0 5 0V12a8.5 8.5 0 1 0-3.2 6.6"
            )
        )
    }

    val TextIcon: ImageVector by lazy {
        strokeIcon("TextIcon", strokePaths = listOf("M5 6h14", "M12 6v13", "M8 19h8"))
    }

    val Picture: ImageVector by lazy {
        strokeIcon(
            "Picture",
            strokePaths = listOf(
                rectPath(3.5f, 4.5f, 17f, 15f, 2f),
                "M3.5 16.5l5-5 4 4 2.5-2.5 5.5 5",
                circlePath(15.5f, 9f, 1.5f)
            )
        )
    }

    val Attach: ImageVector by lazy {
        strokeIcon(
            "Attach",
            strokePaths = listOf(
                "M20 11.5l-8 8a5 5 0 0 1-7-7l8.5-8.5a3.3 3.3 0 0 1 4.7 4.7l-8.4 8.4a1.7 1.7 0 0 1-2.4-2.4l7.6-7.6"
            )
        )
    }

    val FileIcon: ImageVector by lazy {
        strokeIcon(
            "FileIcon",
            strokePaths = listOf(
                "M7 3.5h7l4 4v13H7z",
                "M14 3.5v4h4"
            )
        )
    }

    val Palette: ImageVector by lazy {
        strokeIcon(
            "Palette",
            strokePaths = listOf(
                "M12 3a9 9 0 1 0 0 18c1.2 0 1.7-.8 1.4-1.8-.4-1.2.4-2.2 1.6-2.2H18a3 3 0 0 0 3-3A9 9 0 0 0 12 3z",
                circlePath(8f, 11f, 1f),
                circlePath(12f, 7.5f, 1f),
                circlePath(16f, 11f, 1f)
            )
        )
    }

    val Log: ImageVector by lazy {
        strokeIcon(
            "Log",
            strokePaths = listOf(
                "M5 4h14v16H5z",
                "M8 8h8",
                "M8 12h8",
                "M8 16h5"
            )
        )
    }

    val Power: ImageVector by lazy {
        strokeIcon(
            "Power",
            strokePaths = listOf(
                "M12 3v8",
                "M6.5 6.5a8 8 0 1 0 11 0"
            )
        )
    }

    val Info: ImageVector by lazy {
        strokeIcon(
            "Info",
            strokePaths = listOf(
                circlePath(12f, 12f, 8.5f),
                "M12 11v5",
                "M12 8v.5"
            )
        )
    }

    val Help: ImageVector by lazy {
        strokeIcon(
            "Help",
            strokePaths = listOf(
                circlePath(12f, 12f, 8.5f),
                "M9.6 9.7a2.5 2.5 0 0 1 4.9.5c0 1.6-2.5 1.9-2.5 3.3",
                "M12 17v.5"
            )
        )
    }

    val Location: ImageVector by lazy {
        strokeIcon(
            "Location",
            strokePaths = listOf(
                "M12 21s-6-5.5-6-11a6 6 0 0 1 12 0c0 5.5-6 11-6 11z",
                circlePath(12f, 10f, 2f)
            )
        )
    }

    val Send: ImageVector by lazy {
        strokeIcon("Send", strokePaths = listOf("M4 12l16-8-6 16-2-6z"))
    }

    val Check: ImageVector by lazy {
        strokeIcon("Check", strokePaths = listOf("M5 12.5l4.5 4.5L19 7"))
    }

    val DoubleCheck: ImageVector by lazy {
        strokeIcon(
            "DoubleCheck",
            strokePaths = listOf(
                "M3 12.5l4.5 4.5L14 10.5",
                "M10 12.5l4.5 4.5L21 10.5"
            )
        )
    }

    val Clock: ImageVector by lazy {
        strokeIcon("Clock", strokePaths = listOf(circlePath(12f, 12f, 8f), "M12 8v4l3 2"))
    }

    val Alert: ImageVector by lazy {
        strokeIcon(
            "Alert",
            strokePaths = listOf(
                "M12 4l9 16H3z",
                "M12 10v4",
                "M12 17v.5"
            )
        )
    }

    val Lock: ImageVector by lazy {
        strokeIcon(
            "Lock",
            strokePaths = listOf(
                rectPath(5f, 11f, 14f, 9f, 1.5f),
                "M8 11V8a4 4 0 0 1 8 0v3"
            )
        )
    }

    val Unlock: ImageVector by lazy {
        strokeIcon(
            "Unlock",
            strokePaths = listOf(
                rectPath(5f, 11f, 14f, 9f, 1.5f),
                "M8 11V8a4 4 0 0 1 7.46-2"
            )
        )
    }

    val Repeater: ImageVector by lazy {
        strokeIcon(
            "Repeater",
            strokePaths = listOf(
                "M8.5 21L12 10.5 15.5 21",
                "M9.2 5.2a4 4 0 0 0 0 5.6",
                "M14.8 5.2a4 4 0 0 1 0 5.6",
                "M6.7 2.7a7.5 7.5 0 0 0 0 10.6",
                "M17.3 2.7a7.5 7.5 0 0 1 0 10.6"
            ),
            fillPaths = listOf(circlePath(12f, 8f, 1.5f))
        )
    }

    val Room: ImageVector by lazy {
        strokeIcon(
            "Room",
            strokePaths = listOf(
                "M4 20V8l8-5 8 5v12z",
                "M10 20v-6h4v6"
            )
        )
    }

    val Sensor: ImageVector by lazy {
        strokeIcon(
            "Sensor",
            strokePaths = listOf(
                circlePath(12f, 12f, 3f),
                "M12 3v3", "M12 18v3", "M3 12h3", "M18 12h3"
            )
        )
    }

    val StarFilled: ImageVector by lazy {
        strokeIcon(
            "StarFilled",
            fillPaths = listOf("M12 3.5l2.6 5.4 5.9.8-4.3 4.1 1.1 5.9L12 16.9l-5.3 2.8 1.1-5.9-4.3-4.1 5.9-.8z")
        )
    }

    val Pin: ImageVector by lazy {
        strokeIcon(
            "Pin",
            strokePaths = listOf(
                "M9 3.5h6",
                "M10 3.5v5.2L7 12v1.5h10V12l-3-3.3V3.5",
                "M12 13.5v7"
            )
        )
    }

    val Copy: ImageVector by lazy {
        strokeIcon(
            "Copy",
            strokePaths = listOf(
                rectPath(8f, 8f, 12f, 12f, 2f),
                "M16 8V5a1 1 0 0 0-1-1H5a1 1 0 0 0-1 1v10a1 1 0 0 0 1 1h3"
            )
        )
    }

    val Refresh: ImageVector by lazy {
        strokeIcon(
            "Refresh",
            strokePaths = listOf(
                "M20 12a8 8 0 1 1-2.3-5.7",
                "M20 4v5h-5"
            )
        )
    }

    val Fit: ImageVector by lazy {
        strokeIcon(
            "Fit",
            strokePaths = listOf(
                "M4 9V4h5", "M20 9V4h-5", "M4 15v5h5", "M20 15v5h-5"
            )
        )
    }

    val Locate: ImageVector by lazy {
        strokeIcon(
            "Locate",
            strokePaths = listOf(
                circlePath(12f, 12f, 3.5f),
                "M12 2.5v4", "M12 17.5v4", "M2.5 12h4", "M17.5 12h4"
            )
        )
    }

    val Group: ImageVector by lazy {
        strokeIcon(
            "Group",
            strokePaths = listOf(
                circlePath(8f, 9f, 3f),
                circlePath(16f, 9f, 3f),
                circlePath(12f, 16.5f, 3f)
            )
        )
    }

    val Coverage: ImageVector by lazy {
        strokeIcon(
            "Coverage",
            strokePaths = listOf(
                "M13.25 7.67 10.75 12h-5l-2.5-4.33 2.5-4.33h5z",
                "M13.25 16.33 10.75 20.66h-5l-2.5-4.33L5.75 12h5z",
                "M20.75 12l-2.5 4.33h-5L10.75 12l2.5-4.33h5z"
            )
        )
    }

    val Trash: ImageVector by lazy {
        strokeIcon(
            "Trash",
            strokePaths = listOf(
                "M3 6h18",
                "M8 6V4h8v2",
                "M6 6l1 14a2 2 0 0 0 2 2h6a2 2 0 0 0 2-2l1-14",
                "M10 11v6",
                "M14 11v6"
            )
        )
    }

    val Reply: ImageVector by lazy {
        strokeIcon(
            "Reply",
            strokePaths = listOf(
                "M9.5 15L4 9.5 9.5 4",
                "M4 9.5h10a6 6 0 0 1 6 6V20"
            )
        )
    }

    val Share: ImageVector by lazy {
        strokeIcon(
            "Share",
            strokePaths = listOf(
                "M12 14.5v-11M8 7.5l4-4 4 4",
                "M7 10.5H5.5v10h13v-10H17"
            )
        )
    }

    val Select: ImageVector by lazy {
        strokeIcon(
            "Select",
            strokePaths = listOf(
                circlePath(12f, 12f, 8.5f),
                "M8.5 12.5l2.5 2.5 4.5-5"
            )
        )
    }

    val Block: ImageVector by lazy {
        strokeIcon(
            "Block",
            strokePaths = listOf(
                circlePath(12f, 12f, 8.5f),
                "M6 6l12 12"
            )
        )
    }

    val Star: ImageVector by lazy {
        strokeIcon(
            "Star",
            strokePaths = listOf(
                "M12 3.5l2.6 5.3 5.9.8-4.2 4.1 1 5.8L12 16.7l-5.3 2.8 1-5.8-4.2-4.1 5.9-.8z"
            )
        )
    }

    val More: ImageVector by lazy {
        strokeIcon(
            "More",
            fillPaths = listOf(
                circlePath(5.5f, 12f, 1.5f),
                circlePath(12f, 12f, 1.5f),
                circlePath(18.5f, 12f, 1.5f)
            )
        )
    }
}

/**
 * Exact Ommesh Chat tab icon (`ChatIcon` from `Icons.tsx`):
 * the speech bubble with the 3-node mesh inside. When [active] is true,
 * the top apex node turns green (`apexColor`), matching `.tabbar button.on .apex`.
 */
@Composable
fun OmmeshChatTabIcon(
    tint: Color,
    apexColor: Color,
    active: Boolean,
    size: Dp = 22.dp,
    modifier: Modifier = Modifier
) {
    val bubblePath = remember {
        PathParser().parsePathString(
            "M7.5 3h9a5 5 0 0 1 5 5v5.5a5 5 0 0 1-5 5H9.5l-6 3v-5a5 5 0 0 1-1-3V8a5 5 0 0 1 5-5Z"
        ).toPath()
    }
    val scaledBubble = remember { Path() }
    val scaleMatrix = remember { androidx.compose.ui.graphics.Matrix() }
    Canvas(modifier = modifier.size(size)) {
        val sx = this.size.width / 24f
        val sy = this.size.height / 24f
        scaledBubble.reset()
        scaledBubble.addPath(bubblePath)
        scaleMatrix.reset()
        scaleMatrix.scale(sx, sy)
        scaledBubble.transform(scaleMatrix)
        drawPath(
            path = scaledBubble,
            color = tint,
            style = Stroke(width = 1.75f * sx, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
        drawLine(
            color = tint,
            start = Offset(7.5f * sx, 13f * sy),
            end = Offset(12f * sx, 8.5f * sy),
            strokeWidth = 1.4f * sx,
            cap = StrokeCap.Round
        )
        drawLine(
            color = tint,
            start = Offset(12f * sx, 8.5f * sy),
            end = Offset(16.5f * sx, 13f * sy),
            strokeWidth = 1.4f * sx,
            cap = StrokeCap.Round
        )
        drawCircle(color = tint, radius = 1.75f * sx, center = Offset(7.5f * sx, 13f * sy))
        drawCircle(color = tint, radius = 1.75f * sx, center = Offset(16.5f * sx, 13f * sy))
        drawCircle(
            color = if (active) apexColor else tint,
            radius = 1.75f * sx,
            center = Offset(12f * sx, 8.5f * sy)
        )
    }
}

/**
 * Exact Ommesh app icon from `apps/web/public/icon.svg` (64x64 viewBox).
 */
@Composable
fun OmmeshAppIcon(
    size: Dp = 28.dp,
    modifier: Modifier = Modifier
) {
    val bubblePath = remember {
        PathParser().parsePathString(
            "M23 15h18a10 10 0 0 1 10 10v11a10 10 0 0 1-10 10H27L15 52V42a10 10 0 0 1-2-6V25a10 10 0 0 1 10-10Z"
        ).toPath()
    }
    val scaledBubble = remember { Path() }
    val scaleMatrix = remember { androidx.compose.ui.graphics.Matrix() }
    Canvas(modifier = modifier.size(size)) {
        val sx = this.size.width / 64f
        val sy = this.size.height / 64f
        drawRoundRect(
            color = Color(0xFF3B414D),
            topLeft = Offset.Zero,
            size = Size(this.size.width, this.size.height),
            cornerRadius = CornerRadius(14f * sx, 14f * sy)
        )
        scaledBubble.reset()
        scaledBubble.addPath(bubblePath)
        scaleMatrix.reset()
        scaleMatrix.scale(sx, sy)
        scaledBubble.transform(scaleMatrix)
        val blue = Color(0xFF74ADE8)
        val green = Color(0xFFA1C181)
        drawPath(
            path = scaledBubble,
            color = blue,
            style = Stroke(width = 3.5f * sx, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
        drawLine(
            color = blue,
            start = Offset(23f * sx, 34f * sy),
            end = Offset(32f * sx, 25f * sy),
            strokeWidth = 2.5f * sx,
            cap = StrokeCap.Round
        )
        drawLine(
            color = blue,
            start = Offset(32f * sx, 25f * sy),
            end = Offset(41f * sx, 34f * sy),
            strokeWidth = 2.5f * sx,
            cap = StrokeCap.Round
        )
        drawCircle(color = blue, radius = 3.5f * sx, center = Offset(23f * sx, 34f * sy))
        drawCircle(color = blue, radius = 3.5f * sx, center = Offset(41f * sx, 34f * sy))
        drawCircle(color = green, radius = 3.5f * sx, center = Offset(32f * sx, 25f * sy))
    }
}

@Composable
fun OmmeshIcon(
    imageVector: ImageVector,
    tint: Color,
    size: Dp = 18.dp,
    contentDescription: String? = null,
    modifier: Modifier = Modifier
) {
    Icon(
        imageVector = imageVector,
        contentDescription = contentDescription,
        tint = tint,
        modifier = modifier.size(size)
    )
}
