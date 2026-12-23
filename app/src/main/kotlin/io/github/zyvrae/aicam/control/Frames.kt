package io.github.zyvrae.aicam.control

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import io.github.zyvrae.aicam.design.Ink

/** Draws the white frame and the coach's ghost. Holds its paths and strokes, so a frame of animation allocates almost nothing. */
class FramePainter(density: Float) {
    private val dp = density
    private val path = Path()
    private val inner = Path()
    private fun stroke(width: Float) = Stroke(width * dp, cap = StrokeCap.Round, join = StrokeJoin.Round)
    private val outline = stroke(6.6f)
    private val thin = stroke(1.6f)
    private val firm = stroke(2.2f)
    private val thinEdge = stroke(4.4f)
    private val firmEdge = stroke(5.6f)
    private val light = stroke(1.1f)
    private val solid = stroke(4.4f)
    /** From open dots to an almost closed line. */
    private val dotted = List(8) { i ->
        Stroke(4.4f * dp, cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(.1f, (6.8f - i * .4f) * dp)))
    }

    /** The user's frame. [closed] runs from corners (0) to one full line (1). */
    fun DrawScope.fixed(centre: Offset, size: Size, alpha: Float, closed: Float, faint: Boolean = false) {
        if (alpha <= 0f) return
        path.corners(centre, size, closed, 0f)
        drawPath(path, Ink.Black, alpha * .85f, if (faint) thinEdge else firmEdge)
        drawPath(path, Ink.White, alpha, if (faint) thin else firm)
    }

    /**
     * The coach's frame, in three layers: dark outline, orchid line, light inner edge. One of the three
     * always contrasts with what is behind it. [near] closes the dots into a line.
     */
    fun DrawScope.ghost(centre: Offset, size: Size, alpha: Float, near: Float) {
        if (alpha <= 0f) return
        path.corners(centre, size, near * .25f, 0f)
        inner.corners(centre, size, near * .25f, 2.9f * dp)
        drawPath(path, Color(0xFF16030F), alpha * .82f, outline)
        // A quiet line under the dots keeps the frame orchid from a distance, not just dotted dark.
        drawPath(path, Ink.Orchid, alpha * .5f, light)
        drawPath(path, Ink.Orchid, alpha, if (near >= .95f) solid else dotted[(near * 7.99f).toInt().coerceIn(0, 7)])
        drawPath(inner, Color(0xFFFFE3F1), alpha * .92f, light)
    }

    private fun Path.corners(c: Offset, s: Size, closed: Float, inset: Float) {
        rewind()
        val w = s.width / 2 - inset
        val h = s.height / 2 - inset
        val r = (18 * dp - inset).coerceAtMost(minOf(w, h))
        val arm = 28 * dp
        val ax = r + arm + (w - r - arm).coerceAtLeast(0f) * closed
        val ay = r + arm + (h - r - arm).coerceAtLeast(0f) * closed
        for (sx in -1..1 step 2) for (sy in -1..1 step 2) {
            val x = c.x + sx * w
            val y = c.y + sy * h
            moveTo(x, y - sy * ay)
            lineTo(x, y - sy * r)
            quadraticTo(x, y, x - sx * r, y)
            lineTo(x - sx * ax, y)
        }
    }
}
