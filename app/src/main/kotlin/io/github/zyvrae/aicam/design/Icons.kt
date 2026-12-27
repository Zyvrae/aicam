package io.github.zyvrae.aicam.design

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Our icon set: 24 grid, 1.7 stroke, round caps, no fills. */
enum class Icon(data: String) {
    Flash("M13 3L6 13.5H11.5L10.5 21L18 10H12.4Z"),
    FlashOff("M13 3L10 7.5M8 10.5L6 13.5H11.5L10.5 21L14 16M16 13L18 10H12.4L13 3M4 4L20 20"),
    FlashAuto("M10 3L3 13.5H8.5L7.5 21L15 10H9.4ZM15.5 21L18.3 13.5L21 21M16.4 18.7H20.1"),
    Timer("M12 6A7.5 7.5 0 1 1 11.99 6M12 13.5V9.5M9.5 3H14.5"),
    Options("M4 8H20M4 16H20"),
    Flip("M4.7 10.2A7.5 7.5 0 0 1 18.8 8.8M19 4.6V8.9H14.7M19.3 13.8A7.5 7.5 0 0 1 5.2 15.2M5 19.4V15.1H9.3"),
    Frames("M7 3.5H12A3.5 3.5 0 0 1 15.5 7V12A3.5 3.5 0 0 1 12 15.5H7A3.5 3.5 0 0 1 3.5 12V7A3.5 3.5 0 0 1 7 3.5ZM19 8.9A3.4 3.4 0 0 1 20.5 11.8V17A3.5 3.5 0 0 1 17 20.5H11.8A3.4 3.4 0 0 1 8.9 19"),
    Close("M7 7L17 17M17 7L7 17"),
    More("M5.5 11.3A.7 .7 0 1 1 5.49 11.3M12 11.3A.7 .7 0 1 1 11.99 11.3M18.5 11.3A.7 .7 0 1 1 18.49 11.3"),
    Back("M10.5 6L4.5 12L10.5 18M5 12H19.5"),
    Add("M12 5.5V18.5M5.5 12H18.5"),
    Heart("M12 19.5L5 12.4A4.3 4.3 0 0 1 11.1 6.3L12 7.2L12.9 6.3A4.3 4.3 0 0 1 19 12.4Z"),
    Pause("M9 7V17M15 7V17"),
    Resume("M9 6.5L17.5 12L9 17.5Z"),
    Photo("M12 5A7 7 0 1 1 11.99 5"),
    Link("M10 13.5A4 4 0 0 0 15.7 13.9L18.6 11A4 4 0 0 0 13 5.4L11.8 6.6M14 10.5A4 4 0 0 0 8.3 10.1L5.4 13A4 4 0 0 0 11 18.6L12.2 17.4"),
    Mic("M12 3A3 3 0 0 1 15 6V11A3 3 0 0 1 9 11V6A3 3 0 0 1 12 3ZM5.5 11.5A6.5 6.5 0 0 0 18.5 11.5M12 18V21"),
    Lock("M7.5 11H16.5A2.5 2.5 0 0 1 19 13.5V18A2.5 2.5 0 0 1 16.5 20.5H7.5A2.5 2.5 0 0 1 5 18V13.5A2.5 2.5 0 0 1 7.5 11ZM8 11V8A4 4 0 0 1 16 8V11"),
    Unlock("M7.5 11H16.5A2.5 2.5 0 0 1 19 13.5V18A2.5 2.5 0 0 1 16.5 20.5H7.5A2.5 2.5 0 0 1 5 18V13.5A2.5 2.5 0 0 1 7.5 11ZM8 11V7.5A4 4 0 0 1 15.6 5.8"),
    Auto("M6 18.5L12 5.5L18 18.5M8.3 13.8H15.7"),
    Lamp("M12 3.5A6 6 0 0 1 15 14.7V17H9V14.7A6 6 0 0 1 12 3.5M10 20.5H14"),
    Tube("M4 8.5H20V13H4ZM7 16.5V18.5M12 16.5V19.5M17 16.5V18.5"),
    Sun("M12 8A4 4 0 1 1 11.99 8M12 2.8V4.6M12 19.4V21.2M2.8 12H4.6M19.4 12H21.2M5.5 5.5L6.8 6.8M17.2 17.2L18.5 18.5M18.5 5.5L17.2 6.8M6.8 17.2L5.5 18.5"),
    Cloud("M7.5 18.5A4 4 0 0 1 7 10.6A5.2 5.2 0 0 1 17 10A4.3 4.3 0 0 1 16.8 18.5Z"),
    Shade("M4 20.5V10.5L12 4L20 10.5V20.5M4 20.5L13.5 11M10 20.5L16.5 14M16 20.5L19 17.5"),
    ;

    internal val path by lazy { PathParser().parsePathString(data).toPath() }
}

private val stroke = Stroke(1.7f, cap = StrokeCap.Round, join = StrokeJoin.Round)

@Composable
fun Glyph(icon: Icon, modifier: Modifier = Modifier, color: Color = Ink.White, size: Dp = 24.dp) =
    Canvas(modifier.size(size)) {
        scale(this.size.width / 24f, pivot = Offset.Zero) { drawPath(icon.path, color, style = stroke) }
    }
