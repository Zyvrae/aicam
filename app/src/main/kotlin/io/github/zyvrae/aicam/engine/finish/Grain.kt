package io.github.zyvrae.aicam.engine.finish

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** One plane of a small part of a photo, and room for its work, so that nothing is made anew for each part. */
internal class Plane(val room: Int) {
    val v = FloatArray(room); var w = 0; var h = 0
    fun size(w: Int, h: Int): Plane { require(w * h <= room); this.w = w; this.h = h; return this }
}

/** Half the size, each value from 5 x 5 of the larger one. [line] is room for one row. */
internal fun half(a: Plane, to: Plane, line: FloatArray) {
    val w = a.w; val h = a.h; to.size((w + 1) / 2, (h + 1) / 2)
    val v = a.v; val o = to.v
    for (y in 0 until to.h) {
        val c = 2 * y
        val r0 = mirror(c - 2, h) * w; val r1 = mirror(c - 1, h) * w; val r2 = c * w; val r3 = mirror(c + 1, h) * w; val r4 = mirror(c + 2, h) * w
        for (x in 0 until w) line[x] = (v[r0 + x] + v[r4 + x] + 4 * (v[r1 + x] + v[r3 + x]) + 6 * v[r2 + x]) * .0625f
        val at = y * to.w
        for (x in 0 until to.w) {
            val i = 2 * x
            o[at + x] = if (i >= 2 && i + 2 < w) (line[i - 2] + line[i + 2] + 4 * (line[i - 1] + line[i + 1]) + 6 * line[i]) * .0625f
            else (line[mirror(i - 2, w)] + line[mirror(i + 2, w)] + 4 * (line[mirror(i - 1, w)] + line[mirror(i + 1, w)]) + 6 * line[i]) * .0625f
        }
    }
}

private fun mirror(i: Int, n: Int) = when { i < 0 -> min(-i, n - 1); i >= n -> max(0, 2 * n - 2 - i); else -> i }

/** Back to the double size: [use] gets every row with its values. */
internal inline fun twice(a: Plane, w: Int, h: Int, line: FloatArray, use: (Int, FloatArray) -> Unit) {
    val v = a.v; val aw = a.w; val ah = a.h
    for (y in 0 until h) {
        val m = y / 2; val even = y % 2 == 0
        val r = m.coerceAtMost(ah - 1) * aw; val up = max(0, m - 1) * aw; val dn = min(ah - 1, m + 1) * aw
        var l = 0f; var c = 0f; var n = 0f
        for (x in -1 until aw) {
            if (x >= 0) {
                l = c; c = n
            }
            val k = min(x + 1, aw - 1)
            n = if (even) (v[up + k] + 6 * v[r + k] + v[dn + k]) * .125f else (v[r + k] + v[dn + k]) * .5f
            if (x < 0) { c = n; continue }
            if (x == 0) l = c
            line[2 * x] = (l + 6 * c + n) * .125f
            if (2 * x + 1 < w) line[2 * x + 1] = (c + n) * .5f
        }
        use(y, line)
    }
}

/**
 * How strong a photo's grain is, for every scale (single pixels, then twice as coarse each time) and every brightness.
 * [y] is the light, [u] and [v] blue and red against it, which are looked at from half the size on.
 */
class Grain internal constructor(internal val y: Array<FloatArray>, internal val u: Array<FloatArray>, internal val v: Array<FloatArray>) {
    /** As one number, in steps of 255: all scales of the light at a middle brightness. */
    val total: Float get() = sqrt(y.sumOf { l -> l.sorted()[l.size / 2].let { (it * it).toDouble() } }).toFloat()
    /** The same for colour: all scales, at a middle brightness. */
    val colour: Float get() = sqrt((u + v).sumOf { l -> l.sorted()[l.size / 2].let { (it * it).toDouble() } }).toFloat()
    internal fun times(f: Float): Grain {
        fun m(a: Array<FloatArray>) = Array(a.size) { i -> FloatArray(a[i].size) { a[i][it] * f } }
        return Grain(m(y), m(u), m(v))
    }

    companion object {
        internal const val Light = 5
        internal const val Colour = 5
        private const val Side = 128

        /** From two photos of the same thing: what differs is grain. */
        internal fun between(a: Pixels, b: Pixels, field: Merge.Field, tone: Merge.Tone): Grain = gather(a, .45f, 1 / sqrt(2f)) { top, rows -> field.fetch(b, top, top + rows).also { tone.apply(it) } }

        /** From one photo, where it is calmest. Grass and gravel can look like grain, so it says rather too little. */
        fun guess(p: Pixels): Grain = gather(p, .08f, 1.12f, null)

        private fun gather(a: Pixels, share: Float, times: Float, other: ((Int, Int) -> IntArray)?): Grain {
            val side = min(Side, min(a.width, a.height) / 16 * 16).coerceAtLeast(16)
            val down = (a.height / side).coerceIn(1, 9); val across = (a.width / side).coerceIn(1, 9)
            // For each part of the picture: scale, brightness, strength.
            val found = Array(3) { Array(Light) { Array(Merge.Bins) { ArrayList<Float>() } } }
            val lists = arrayOfNulls<ArrayList<FloatArray>>(down)
            parallel(down) { j ->
                val top = if (down == 1) 0 else (a.height - side) * j / (down - 1)
                val own = IntArray(side * a.width).also { a.read(top, side, it) }
                val far = other?.invoke(top, side)
                val list = ArrayList<FloatArray>()
                val n = side * side; val line = FloatArray(side + 2)
                val light = Plane(n); val next = Plane(n); val d = Plane(n); val e = Plane(n)
                for (i in 0 until across) {
                    val left = if (across == 1) 0 else (a.width - side) * i / (across - 1)
                    for (k in 0..2) {
                        light.size(side, side); d.size(side, side)
                        for (y in 0 until side) for (x in 0 until side) {
                            val at = y * a.width + left + x; val p = own[at]
                            light.v[y * side + x] = bright(p)
                            d.v[y * side + x] = (part(p, k) - (if (far == null) 0f else part(far[at], k)))
                        }
                        if (k > 0) { half(d, e, line); copy(e, d); half(light, next, line); copy(next, light) }
                        for (s in 0 until Light) {
                            if (min(d.w, d.h) < 8) break
                            half(d, e, line)
                            val b = if (s < 2) 8 else 4
                            val sums = FloatArray((d.w / b) * (d.h / b)); val lights = FloatArray(sums.size)
                            twice(e, d.w, d.h, line) { y, r -> if (y / b < d.h / b) for (x in 0 until d.w / b * b) { val q = d.v[y * d.w + x] - r[x]
                                val c = y / b * (d.w / b) + x / b; sums[c] += q * q; lights[c] += light.v[y * d.w + x] } }
                            for (c in sums.indices) list.add(floatArrayOf(k.toFloat(), s.toFloat(), lights[c] / (b * b), sums[c] / (b * b)))
                            copy(e, d); half(light, next, line); copy(next, light)
                        }
                    }
                }
                lists[j] = list
            }
            lists.forEach { l -> l!!.forEach { (k, s, l0, q) -> if (l0 in 3f..250f) found[k.toInt()][s.toInt()][(l0 * Merge.Bins / 256).toInt()] += q } }
            fun table(k: Int): Array<FloatArray> {
                val t = Array(Light) { s ->
                    val each = Array(Merge.Bins) { b -> found[k][s][b].takeIf { it.size >= 24 }?.sorted()?.let { sqrt(it[(it.size * share).toInt()]) * times } }
                    val known = each.indices.filter { each[it] != null }
                    // A brightness that does not occur gets what its neighbours have.
                    FloatArray(Merge.Bins) { b -> if (known.isEmpty()) 0f else {
                        val l = known.lastOrNull { it <= b } ?: known.first(); val r = known.firstOrNull { it >= b } ?: known.last()
                        if (l == r) each[l]!! else each[l]!! + (each[r]!! - each[l]!!) * (b - l) / (r - l)
                    } }
                }
                // What differs between two photos is grain at any scale: phones that clean their photos leave blotches several pixels wide,
                // as strong as the finest grain. In one photo what gets no weaker with every scale may be part of the picture.
                for (s in 1 until Light) for (b in 0 until Merge.Bins) t[s][b] = min(t[s][b], t[s - 1][b] * if (other != null) (if (s == 1) 1.6f else 1.1f) else if (s == 1) 1.3f else if (k == 0) .85f else .95f)
                return t
            }
            return Grain(table(0), table(1), table(2))
        }

        private fun copy(a: Plane, to: Plane) { to.size(a.w, a.h); System.arraycopy(a.v, 0, to.v, 0, a.w * a.h) }
        internal fun bright(c: Int) = (c shr 16 and 255) * .299f + (c shr 8 and 255) * .587f + (c and 255) * .114f
        private fun part(c: Int, k: Int) = when (k) { 0 -> bright(c); 1 -> (c and 255) - bright(c); else -> (c shr 16 and 255) - bright(c) }
    }
}
