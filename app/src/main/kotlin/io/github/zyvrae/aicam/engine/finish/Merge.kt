package io.github.zyvrae.aicam.engine.finish

import java.util.stream.IntStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Pixels as 0xAARRGGBB, a few rows at a time. A full photo at once would not fit in the app's memory on a small phone. */
interface Pixels {
    val width: Int
    val height: Int
    fun read(y: Int, rows: Int, into: IntArray)
    fun write(y: Int, rows: Int, from: IntArray)
}

class ArrayPixels(override val width: Int, override val height: Int, val all: IntArray = IntArray(width * height)) : Pixels {
    override fun read(y: Int, rows: Int, into: IntArray) { System.arraycopy(all, y * width, into, 0, rows * width) }
    override fun write(y: Int, rows: Int, from: IntArray) { System.arraycopy(from, 0, all, y * width, rows * width) }
}

internal fun luma(c: Int) = ((c shr 16 and 255) * 77 + (c shr 8 and 255) * 150 + (c and 255) * 29) shr 8
internal inline fun parallel(n: Int, crossinline work: (Int) -> Unit) = IntStream.range(0, n).parallel().forEach { work(it) }

/**
 * Works on a photo in strips, in place and on all cores. [work] gets its rows with up to [margin] more above and below, as they
 * were before anything was written. Once [alive] says no, the rest is left: (top row, rows, first row it was given, the rows given) and returns the new rows.
 */
internal fun inStrips(p: Pixels, strip: Int, margin: Int, alive: () -> Boolean = { true }, work: (Int, Int, Int, IntArray) -> IntArray) {
    val w = p.width; val h = p.height
    val n = (h + strip - 1) / strip
    fun bounds(s: Int): IntArray { val top = s * strip; val end = min(h, top + strip); return intArrayOf(top, end, max(0, top - margin), min(h, end + margin)) }
    // The neighbours' rows are put aside first. Then every strip may write as soon as it is done.
    val above = Array(n) { s -> bounds(s).let { (top, _, from, _) -> IntArray((top - from) * w).also { if (top > from) p.read(from, top - from, it) } } }
    val below = Array(n) { s -> bounds(s).let { (_, end, _, to) -> IntArray((to - end) * w).also { if (to > end) p.read(end, to - end, it) } } }
    parallel(n) { s ->
        if (!alive()) return@parallel
        val (top, end, from, to) = bounds(s)
        val own = IntArray((end - top) * w).also { p.read(top, end - top, it) }
        val all = IntArray((to - from) * w)
        System.arraycopy(above[s], 0, all, 0, above[s].size)
        System.arraycopy(own, 0, all, above[s].size, own.size)
        System.arraycopy(below[s], 0, all, above[s].size + own.size, below[s].size)
        p.write(top, end - top, work(top, end - top, from, all))
    }
}

/** A small grey copy: every cell is the average of [by] x [by] pixels. */
internal class Grey(val w: Int, val h: Int, val v: FloatArray) {
    fun half(): Grey {
        val a = w / 2; val b = h / 2
        val out = FloatArray(a * b)
        for (y in 0 until b) for (x in 0 until a) { val i = 2 * y * w + 2 * x; out[y * a + x] = (v[i] + v[i + 1] + v[i + w] + v[i + w + 1]) / 4 }
        return Grey(a, b, out)
    }
    companion object {
        fun of(p: Pixels, by: Int): Grey {
            val w = p.width / by; val h = p.height / by
            val out = FloatArray(w * h)
            parallel(h) { y ->
                val rows = IntArray(p.width * by)
                p.read(y * by, by, rows)
                for (x in 0 until w) {
                    var s = 0
                    for (j in 0 until by) for (i in 0 until by) s += luma(rows[j * p.width + x * by + i])
                    out[y * w + x] = s.toFloat() / (by * by)
                }
            }
            return Grey(w, h, out)
        }
    }
}

/**
 * Lays photos of one moment over each other, so grain averages out and detail stays. Each part of a photo finds its
 * own place, as hands and people move. What still differs after that is left out, so nobody appears twice.
 */
object Merge {
    private const val Tile = 32
    /** Parts that differ by more than this much of the grain are taken as moved. */
    private const val Strict = .45f

    /** Adds [others] to [base], in place. Returns how much of them could be used, 0 to 1. */
    fun into(base: Pixels, others: List<Pixels>): Float {
        val w = base.width; val h = base.height
        val by = 2
        val grey = Grey.of(base, by)
        val fields = others.map { Field(grey, Grey.of(it, by), by) }
        // How far two photos of the same thing lie apart is the grain. Movement would only make that larger, so take a low share.
        val grain = fields.map { it.grain }.average().toFloat().coerceIn(.6f, 14f)
        val strip = 64
        val used = FloatArray((h + strip - 1) / strip)
        inStrips(base, strip, 2) { top, rows, from, own ->
            val to = from + own.size / w
            val sumR = FloatArray(rows * w); val sumG = FloatArray(rows * w); val sumB = FloatArray(rows * w); val sum = FloatArray(rows * w)
            for (i in 0 until rows * w) { val c = own[(top - from) * w + i]; sumR[i] = (c shr 16 and 255).toFloat(); sumG[i] = (c shr 8 and 255).toFloat(); sumB[i] = (c and 255).toFloat(); sum[i] = 1f }
            var share = 0.0
            others.forEachIndexed { k, o ->
                val f = fields[k]
                val lo = max(0, from - f.reach); val hi = min(h, to + f.reach)
                val far = IntArray((hi - lo) * w).also { o.read(lo, hi - lo, it) }
                val moved = IntArray((to - from) * w)
                for (y in from until to) f.row(y, w, h) { x, sx, sy -> moved[(y - from) * w + x] = far[(sy.coerceIn(lo, hi - 1) - lo) * w + sx] }
                // Difference over 5 x 5 pixels, each colour for itself: grain cancels out there, a moved edge does not.
                val n = to - from
                val dr = FloatArray(n * w); val dg = FloatArray(n * w); val db = FloatArray(n * w)
                for (i in 0 until n * w) { val a = own[i]; val b = moved[i]; dr[i] = ((a shr 16 and 255) - (b shr 16 and 255)).toFloat(); dg[i] = ((a shr 8 and 255) - (b shr 8 and 255)).toFloat(); db[i] = ((a and 255) - (b and 255)).toFloat() }
                box5(dr, w, n); box5(dg, w, n); box5(db, w, n)
                val fine = grain * Strict + 1f
                for (y in 0 until rows) for (x in 0 until w) {
                    val i = y * w + x; val j = (y + top - from) * w + x
                    val d = max(abs(dr[j]), max(abs(dg[j]), abs(db[j])))
                    val weight = if (d <= fine) 1f else (1 - (d - fine) / fine).coerceAtLeast(0f)
                    if (weight <= 0f) continue
                    val c = moved[j]
                    sumR[i] += weight * (c shr 16 and 255); sumG[i] += weight * (c shr 8 and 255); sumB[i] += weight * (c and 255); sum[i] += weight
                    share += weight
                }
            }
            used[top / strip] = (share / (others.size * rows * w)).toFloat()
            IntArray(rows * w) { i -> val q = 1 / sum[i]; -0x1000000 or ((sumR[i] * q + .5f).toInt() shl 16) or ((sumG[i] * q + .5f).toInt() shl 8) or (sumB[i] * q + .5f).toInt() }
        }
        return used.average().toFloat()
    }

    private fun box5(v: FloatArray, w: Int, h: Int) {
        val line = FloatArray(max(w, h))
        for (y in 0 until h) {
            val o = y * w
            for (x in 0 until w) line[x] = v[o + x]
            for (x in 0 until w) v[o + x] = (line[max(0, x - 2)] + line[max(0, x - 1)] + line[x] + line[min(w - 1, x + 1)] + line[min(w - 1, x + 2)]) / 5
        }
        val a = Array(5) { FloatArray(w) }
        fun load(y: Int, to: FloatArray) = System.arraycopy(v, y.coerceIn(0, h - 1) * w, to, 0, w)
        for (k in 0 until 5) load(k - 2, a[k])
        val out = FloatArray(w)
        for (y in 0 until h) {
            for (x in 0 until w) out[x] = (a[0][x] + a[1][x] + a[2][x] + a[3][x] + a[4][x]) / 5
            // The row 3 below has not been changed yet.
            val old = a[0]; a[0] = a[1]; a[1] = a[2]; a[2] = a[3]; a[3] = a[4]; a[4] = old
            load(y + 3, old)
            System.arraycopy(out, 0, v, y * w, w)
        }
    }

    /** Where each part of the first photo lies in another one. */
    private class Field(a: Grey, b: Grey, private val by: Int) {
        private val nx = (a.w + Tile - 1) / Tile; private val ny = (a.h + Tile - 1) / Tile
        private val dx = FloatArray(nx * ny); private val dy = FloatArray(nx * ny)
        val reach: Int
        val grain: Float

        init {
            val pa = arrayListOf(a); val pb = arrayListOf(b)
            while (min(pa.last().w, pa.last().h) > 90) { pa += pa.last().half(); pb += pb.last().half() }
            var gx = 0; var gy = 0
            for (l in pa.indices.reversed()) {
                gx *= 2; gy *= 2
                val r = if (l == pa.size - 1) 8 else 1
                val (x, y) = best(pa[l], pb[l], 0, 0, pa[l].w, pa[l].h, gx, gy, r, if (l == 0) 3 else 1)
                gx = x; gy = y
            }
            parallel(ny) { j ->
                for (i in 0 until nx) {
                    // A little more than its own part, so that empty walls follow what is beside them.
                    val (x, y) = best(a, b, i * Tile - 8, j * Tile - 8, (i + 1) * Tile + 8, (j + 1) * Tile + 8, gx, gy, 3, 1)
                    val (fx, fy) = finer(a, b, i * Tile - 8, j * Tile - 8, (i + 1) * Tile + 8, (j + 1) * Tile + 8, x, y)
                    dx[j * nx + i] = (x + fx) * by; dy[j * nx + i] = (y + fy) * by
                }
            }
            reach = dy.maxOf { abs(it) }.roundToInt() + 2
            val far = ArrayList<Float>()
            for (j in 0 until ny) for (i in 0 until nx) {
                var s = 0f; var n = 0
                for (y in j * Tile until min(a.h, (j + 1) * Tile) step 2) for (x in i * Tile until min(a.w, (i + 1) * Tile) step 2) {
                    val u = x + (dx[j * nx + i] / by).roundToInt(); val v = y + (dy[j * nx + i] / by).roundToInt()
                    if (u in 0 until b.w && v in 0 until b.h) { s += abs(a.v[y * a.w + x] - b.v[v * b.w + u]); n++ }
                }
                if (n > 40) far += s / n
            }
            far.sort()
            // Averages of [by] x [by] pixels hide part of the grain.
            grain = (far.getOrElse(far.size * 2 / 5) { 1f }) * by * .8f
        }

        private fun apart(a: Grey, b: Grey, x0: Int, y0: Int, x1: Int, y1: Int, dx: Int, dy: Int, step: Int): Float {
            var s = 0f; var n = 0
            val l = max(max(0, x0), -dx); val r = min(min(a.w, x1), b.w - dx)
            var y = max(max(0, y0), -dy); val e = min(min(a.h, y1), b.h - dy)
            while (y < e) {
                var i = y * a.w + l; var j = (y + dy) * b.w + l + dx
                var x = l
                while (x < r) { s += abs(a.v[i] - b.v[j]); n++; x += step; i += step; j += step }
                y += step
            }
            return if (n == 0) 1e9f else s / n
        }

        private fun best(a: Grey, b: Grey, x0: Int, y0: Int, x1: Int, y1: Int, cx: Int, cy: Int, r: Int, step: Int): Pair<Int, Int> {
            var bx = cx; var by = cy
            // Staying put wins on a tie, so plain areas do not wander.
            var least = apart(a, b, x0, y0, x1, y1, cx, cy, step) * .97f
            for (y in cy - r..cy + r) for (x in cx - r..cx + r) { val d = apart(a, b, x0, y0, x1, y1, x, y, step); if (d < least) { least = d; bx = x; by = y } }
            return bx to by
        }

        /** Between two steps, from how the neighbours compare. */
        private fun finer(a: Grey, b: Grey, x0: Int, y0: Int, x1: Int, y1: Int, x: Int, y: Int): Pair<Float, Float> {
            val m = apart(a, b, x0, y0, x1, y1, x, y, 1)
            fun part(l: Float, r: Float): Float { val k = max(l, r) - m; return if (k < .15f) 0f else ((l - r) / (2 * k)).coerceIn(-.5f, .5f) }
            return part(apart(a, b, x0, y0, x1, y1, x - 1, y, 1), apart(a, b, x0, y0, x1, y1, x + 1, y, 1)) to part(apart(a, b, x0, y0, x1, y1, x, y - 1, 1), apart(a, b, x0, y0, x1, y1, x, y + 1, 1))
        }

        private fun mix(v: FloatArray, a: Int, b: Int, c: Int, d: Int, fx: Float, fy: Float) = (v[a] * (1 - fx) + v[b] * fx) * (1 - fy) + (v[c] * (1 - fx) + v[d] * fx) * fy

        /** For every pixel of row [y], the place it is found in the other photo. The parts' shifts blend into each other. */
        inline fun row(y: Int, w: Int, h: Int, put: (Int, Int, Int) -> Unit) {
            val t = Tile * by
            val v = ((y + .5f) / t - .5f).coerceIn(0f, ny - 1f); val j = min(v.toInt(), max(0, ny - 2)); val fy = v - j; val j1 = min(j + 1, ny - 1)
            for (x in 0 until w) {
                val u = ((x + .5f) / t - .5f).coerceIn(0f, nx - 1f); val i = min(u.toInt(), max(0, nx - 2)); val fx = u - i; val i1 = min(i + 1, nx - 1)
                val a = j * nx + i; val b = j * nx + i1; val c = j1 * nx + i; val d = j1 * nx + i1
                put(x, (x + Math.round(mix(dx, a, b, c, d, fx, fy))).coerceIn(0, w - 1), (y + Math.round(mix(dy, a, b, c, d, fx, fy))).coerceIn(0, h - 1))
            }
        }
    }
}
