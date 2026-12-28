package io.github.zyvrae.aicam.engine.finish

import kotlin.math.min
import kotlin.math.sqrt

/**
 * Remembers small pieces of a photo as the camera gave it, to tell what a step did to it. What grain by itself adds to the
 * numbers is taken off, so that less grain does not pass for less detail.
 */
internal class Proof(p: Pixels) {
    /**
     * How much of the first photo is still there: [detail] of edges and letters, [texture] of leaves, cloth and walls, which smear first,
     * and [grain] of its grain. 1 is all of it. [sure]: there was enough in the photo to judge by.
     */
    class Seen(val detail: Float, val texture: Float, val grain: Float, val sure: Boolean, internal val held: Array<FloatArray>? = null, internal val parts: FloatArray? = null) {
        override fun toString() = "%.2f/%.2f/%.2f".format(java.util.Locale.ROOT, detail, texture, grain)
    }
    private val n = if (min(p.width, p.height) < Side * 4) 0 else 14
    private val light = FloatArray(n * n)
    private val before = pieces(p, light)
    private val power = FloatArray(before.size) { i -> square(before[i], before[i]) }

    /** [grain] is that of a single photo, [depth] how many photos' worth of light a place holds now, and [merged] what was seen before cleaning. */
    fun of(p: Pixels, grain: Grain, depth: (Int, Int, Int) -> Float = { _, _, _ -> 1f }, merged: Seen? = null): Seen {
        if (n == 0) return Seen(1f, 1f, 1f, false)
        val now = pieces(p, null)
        val own = FloatArray(power.size) { i -> val v = grain.y[0][(light[i] * Merge.Bins / 256).toInt().coerceIn(0, Merge.Bins - 1)]; v * v }
        // Places with hardly more than grain in them show what became of it.
        val calm = power.indices.sortedBy { power[it] / (own[it] + .05f) }.take(power.size / 8)
        val left = sqrt(calm.sumOf { square(now[it], now[it]).toDouble() } / calm.sumOf { power[it].toDouble() }.coerceAtLeast(1e-6)).toFloat()
        val cleaned = if (merged == null) 1f else left / merged.grain.coerceAtLeast(.01f)
        fun across(i: Int) = (p.width - Side) * (i % n) / (n - 1)
        fun down(i: Int) = (p.height - Side) * (i / n) / (n - 1)
        fun kept(i: Int): Float = (square(before[i], now[i]) - own[i] * cleaned / depth(across(i), down(i), Side)) / (power[i] - own[i])
        val busy = power.indices.filter { power[it] > own[it] * 9 + 4 }; val soft = power.indices.filter { power[it] > own[it] * 2 + 1 && power[it] <= own[it] * 9 + 4 }
        fun middle(l: List<Int>) = if (l.size < Few) 1f else l.map(::kept).sorted()[l.size / 2]
        if (merged?.held != null) {
            // Threads in dim light are fainter than the grain of one photo, and nothing told whether they were still there. After
            // merging they stand out, so what cleaning does is seen against that.
            val from = merged.held; val still = FloatArray(from.size) { i -> own[i] / depth(across(i), down(i), Side) + own[i] * .02f }
            val all = FloatArray(from.size) { i -> square(from[i], from[i]) }
            val seen = all.indices.filter { all[it] > still[it] * 2 + .5f }.map { i -> (square(from[i], now[i]) - still[i] * cleaned) / (all[i] - still[i]) }.sorted()
            if (seen.size >= Few) return Seen(middle(busy), min(middle(soft), merged.texture * seen[seen.size / 2]), left, true)
        }
        return Seen(middle(busy), middle(soft), left, busy.size >= Few || soft.size >= Few, if (merged == null) now else null, FloatArray(power.size) { if (power[it] > own[it] * 2 + 1) kept(it) else 1f })
    }

    /** For every part, how much of the other photos may still come in: none where they cost detail, all where they did not. */
    fun lost(s: Seen): FloatArray? = s.parts?.let { p -> FloatArray(p.size) { ((p[it] - .9f) / .1f).coerceIn(0f, 1f) } }

    private fun square(a: FloatArray, b: FloatArray): Float { var s = 0f; for (k in a.indices) s += a[k] * b[k]; return s / a.size }

    /** What pixels of half the size could not show, piece by piece. */
    private fun pieces(p: Pixels, light: FloatArray?): Array<FloatArray> {
        if (n == 0) return emptyArray()
        val out = Array(n * n) { FloatArray(Side * Side) }
        parallel(n) { j ->
            val top = (p.height - Side) * j / (n - 1); val rows = IntArray(Side * p.width).also { p.read(top, Side, it) }
            val a = Plane(Side * Side); val b = Plane(Side * Side); val line = FloatArray(Side + 2)
            for (i in 0 until n) {
                val left = (p.width - Side) * i / (n - 1); val to = out[j * n + i]; var sum = 0f
                a.size(Side, Side); for (y in 0 until Side) for (x in 0 until Side) { val v = Grain.bright(rows[y * p.width + left + x]); a.v[y * Side + x] = v; sum += v }
                light?.set(j * n + i, sum / (Side * Side))
                half(a, b, line)
                twice(b, Side, Side, line) { y, r -> for (x in 0 until Side) to[y * Side + x] = a.v[y * Side + x] - r[x] }
            }
        }
        return out
    }

    private companion object { const val Side = 48; const val Few = 8 }
}
