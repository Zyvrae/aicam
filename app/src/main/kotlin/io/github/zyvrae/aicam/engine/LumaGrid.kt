package io.github.zyvrae.aicam.engine

import java.nio.ByteBuffer
import kotlin.math.abs

/** A small upright copy of the camera picture's brightness. Everything that looks at the live picture works on this. */
class LumaGrid(val width: Int, val height: Int) {
    val cells = ByteArray(width * height)
    /** When the picture was taken, as in [Glimpse]. */
    var at = 0L
    operator fun get(x: Int, y: Int): Int = cells[y * width + x].toInt() and 255

    /** Samples a camera Y plane. [rotation] is how far to turn it clockwise to stand upright; [mirror] is for selfies. */
    fun fill(y: ByteBuffer, stride: Int, w: Int, h: Int, rotation: Int, mirror: Boolean) {
        for (j in 0 until height) for (i in 0 until width) {
            val u = ((if (mirror) width - 1 - i else i) + .5f) / width
            val v = (j + .5f) / height
            val (sx, sy) = when (rotation) {
                90 -> v to 1 - u
                180 -> 1 - u to 1 - v
                270 -> 1 - v to u
                else -> u to v
            }
            val px = (sx * w).toInt().coerceIn(0, w - 1)
            val py = (sy * h).toInt().coerceIn(0, h - 1)
            cells[j * width + i] = y.get(py * stride + px)
        }
    }

    /** Share of the picture in each of [bins] brightness steps, scaled so the tallest is 1. */
    fun histogram(bins: Int): FloatArray {
        val out = FloatArray(bins)
        for (c in cells) out[(c.toInt() and 255) * bins / 256]++
        // One blown or black spike must not flatten the rest.
        val top = out.sortedDescending().getOrElse(1) { 1f }.coerceAtLeast(1f)
        for (i in out.indices) out[i] = (out[i] / top).coerceAtMost(1f)
        return out
    }
}

/**
 * Follows the picture without a gyroscope: squeezes each frame to one row and one column of averages and finds the
 * shift that lines them up with the frame before. Cheap, and good enough for slow aiming.
 */
class PictureMotion {
    private var lastX: FloatArray? = null
    private var lastY: FloatArray? = null

    fun reset() { lastX = null; lastY = null }

    /** How far the scene moved since the last call, as a share of the picture's width and height. */
    fun follow(g: LumaGrid): Pair<Float, Float> {
        val x = FloatArray(g.width)
        val y = FloatArray(g.height)
        for (j in 0 until g.height) for (i in 0 until g.width) { val v = g[i, j]; x[i] += v; y[j] += v }
        for (i in x.indices) x[i] /= g.height.toFloat()
        for (j in y.indices) y[j] /= g.width.toFloat()
        val out = (lastX?.let { shift(it, x) } ?: 0f) / g.width to (lastY?.let { shift(it, y) } ?: 0f) / g.height
        lastX = x; lastY = y
        return out
    }

    private fun shift(a: FloatArray, b: FloatArray): Float {
        val reach = a.size / 6
        // Compare the change along the line, so a jump in exposure is not taken for movement.
        fun cost(s: Int): Float {
            var sum = 0f; var n = 0
            for (i in maxOf(1, 1 - s) until minOf(a.size, a.size - s)) { sum += abs((a[i] - a[i - 1]) - (b[i + s] - b[i + s - 1])); n++ }
            return sum / n
        }
        val costs = FloatArray(reach * 2 + 1) { cost(it - reach) }
        val best = costs.indices.minBy { costs[it] }
        // A flat wall or a blurred frame has no clear answer: say nothing moved.
        if (costs.average() - costs[best] < .25 || costs[best] > costs.average() * .8) return 0f
        if (best == 0 || best == costs.lastIndex) return (best - reach).toFloat()
        val l = costs[best - 1]; val m = costs[best]; val r = costs[best + 1]
        val bend = l - 2 * m + r
        return best - reach + if (bend > 1e-6f) (.5f * (l - r) / bend).coerceIn(-.5f, .5f) else 0f
    }
}
