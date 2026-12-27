package io.github.zyvrae.aicam.engine.finish

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Whether two photos of one press show the very same thing. If a hand, a bird or a face is elsewhere in the second, it may not
 * take the first one's place, however sharp it is.
 */
object Moment {
    /** Cells along the short side: coarse enough that a shaking hand's blur does not count, fine enough to see a finger move. */
    private const val Cells = 120
    private const val Part = 6
    /** So much may one part differ in brightness, in steps of 255, wherever it fits best. */
    private const val Alike = 7f

    fun same(a: Pixels, b: Pixels): Boolean {
        if (a.width != b.width || a.height != b.height) return false
        val by = max(1, min(a.width, a.height) / Cells)
        val x = soft(Grey.of(a, by)); val y = soft(Grey.of(b, by))
        val w = x.w; val h = x.h
        // The phone moved a little in between, and the light may have been measured anew.
        val gain = (x.v.average() / max(1.0, y.v.average())).toFloat()
        if (gain !in .75f..1.33f) return false
        for (i in y.v.indices) y.v[i] *= gain
        var dx = 0; var dy = 0; var least = Float.MAX_VALUE
        val most = 8
        for (j in -most..most) for (i in -most..most) {
            var s = 0f; var n = 0
            var v = most; while (v < h - most) { var u = most; while (u < w - most) { s += min(abs(x.v[v * w + u] - y.v[(v + j) * w + u + i]), 30f); n++; u += 2 }; v += 2 }
            if (n > 0 && s / n < least) { least = s / n; dx = i; dy = j }
        }
        fun at(u: Float, v: Float): Float {
            val p = u.coerceIn(0f, w - 1.001f); val q = v.coerceIn(0f, h - 1.001f); val i = q.toInt() * w + p.toInt(); val f = p - p.toInt(); val g = q - q.toInt()
            return (y.v[i] * (1 - f) + y.v[i + 1] * f) * (1 - g) + (y.v[i + w] * (1 - f) + y.v[i + w + 1] * f) * g
        }
        for (v in 0..h - Part step Part / 2) for (u in 0..w - Part step Part / 2) {
            // What only one of the two shows, at the edge, says nothing.
            if (u + dx < 0 || v + dy < 0 || u + dx + Part > w || v + dy + Part > h) continue
            var best = Float.MAX_VALUE
            for (j in -2..2) for (i in -2..2) {
                var s = 0f
                for (q in 0 until Part) for (p in 0 until Part) s += abs(x.v[(v + q) * w + u + p] - at(u + p + dx + i * .5f, v + q + dy + j * .5f))
                best = min(best, s / (Part * Part))
            }
            if (best > Alike) return false
        }
        return true
    }

    /** 3 x 3 cells to one, so that a blurred edge and a sharp one look alike. */
    private fun soft(g: Grey): Grey {
        val out = FloatArray(g.v.size)
        for (y in 0 until g.h) for (x in 0 until g.w) {
            var s = 0f
            for (j in -1..1) for (i in -1..1) s += g.v[(y + j).coerceIn(0, g.h - 1) * g.w + (x + i).coerceIn(0, g.w - 1)]
            out[y * g.w + x] = s / 9
        }
        return Grey(g.w, g.h, out)
    }
}
