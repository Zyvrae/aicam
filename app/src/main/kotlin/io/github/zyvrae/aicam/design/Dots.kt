package io.github.zyvrae.aicam.design

import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Collects dots of one size and colour, then draws them in a single call. Reused, so drawing allocates nothing. */
class DotBatch(capacity: Int) {
    private val points = FloatArray(capacity * 2)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private var n = 0

    fun add(x: Float, y: Float) {
        if (n + 1 < points.size) { points[n++] = x; points[n++] = y }
    }

    fun draw(canvas: Canvas, radius: Float, color: Color, alpha: Float = 1f, clear: Boolean = true) {
        paint.color = color.toArgb()
        paint.alpha = (color.alpha * alpha.coerceIn(0f, 1f) * 255).toInt()
        paint.strokeWidth = radius * 2
        if (n > 0) canvas.drawPoints(points, 0, n, paint)
        if (clear) n = 0
    }
}

private const val Rows = 7
private val glyphs = mapOf(
    '0' to "01110100011000110001100011000101110", '1' to "00100011000010000100001000010001110",
    '2' to "01110100010000100010001000100011111", '3' to "11110000010000101110000010000111110",
    '4' to "00010001100101010010111110001000010", '5' to "11111100001111000001000011000101110",
    '6' to "00110010001000011110100011000101110", '7' to "11111000010001000100010000100001000",
    '8' to "01110100011000101110100011000101110", '9' to "01110100011000101111000010001001100",
    '.' to "0000001", ':' to "0010100",
    '+' to "00000001000010011111001000010000000", '-' to "00000000000000011111000000000000000",
    'x' to "00000000001000101010001000101010001", '/' to "00001000010001000100010001000010000",
    's' to "00000000000111110000011100000111110",
)

/** The lit cells of a dot-matrix number, 7 rows high. */
internal class DotLayout(val text: String) {
    private val widths = text.map { glyphs.getValue(it).length / Rows }
    val columns = widths.sum() + (text.length - 1).coerceAtLeast(0)
    val lit = BooleanArray(columns * Rows).also { cells ->
        var x = 0
        text.forEachIndexed { k, ch ->
            glyphs.getValue(ch).forEachIndexed { i, bit -> if (bit == '1') cells[i / widths[k] * columns + x + i % widths[k]] = true }
            x += widths[k] + 1
        }
    }
}

/** Spreads dot changes over the 120 ms so they flip one by one, in a fixed shuffled order. */
private fun turn(cell: Int) = (cell * 37 % 101) / 101f

/**
 * A number drawn from round dots. TalkBack hears [spoken].
 * With [instant] the dots switch at once, for values that follow a finger.
 */
@Composable
fun DotNumber(
    value: String, spoken: String, modifier: Modifier = Modifier,
    pitch: Dp = 4.dp, color: Color = Ink.White, edge: Boolean = false, instant: () -> Boolean = { false },
) {
    var old by remember { mutableStateOf(DotLayout(value)) }
    var now by remember { mutableStateOf(old) }
    val flip = remember { Animatable(1f) }
    LaunchedEffect(value) {
        if (value != now.text) {
            old = now
            val next = DotLayout(value)
            if (instant() || next.columns != old.columns) { flip.snapTo(1f); now = next }
            else { flip.snapTo(0f); now = next; flip.animateTo(1f, tween(120, easing = LinearEasing)) }
        }
    }
    val batch = remember(now.columns) { DotBatch(now.columns * Rows) }
    Canvas(modifier.size(pitch * now.columns, pitch * Rows).semantics { contentDescription = spoken }) {
        val p = pitch.toPx()
        val t = flip.value
        for (i in now.lit.indices) {
            val source = if (t < 1f && turn(i) > t) old else now
            if (i < source.lit.size && source.lit[i]) batch.add((i % now.columns + .5f) * p, (i / now.columns + .5f) * p)
        }
        drawIntoCanvas {
            if (edge) batch.draw(it.nativeCanvas, p * .41f + 1.5.dp.toPx(), Ink.Edge, clear = false)
            batch.draw(it.nativeCanvas, p * .41f, color)
        }
    }
}

/** The very faint grid on empty black areas. */
@Composable
fun Modifier.dotGrid(): Modifier {
    val batch = remember { DotBatch(6000) }
    return drawBehind {
        val step = 9.dp.toPx()
        var y = step / 2
        while (y < size.height) {
            var x = step / 2
            while (x < size.width) { batch.add(x, y); x += step }
            y += step
        }
        drawIntoCanvas { batch.draw(it.nativeCanvas, .55.dp.toPx(), Ink.White, .08f) }
    }
}
