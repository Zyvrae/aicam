package io.github.zyvrae.aicam.engine.finish

import java.util.concurrent.ForkJoinPool
import java.util.concurrent.ForkJoinTask
import java.util.stream.IntStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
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
/** Our own threads, below everything the user sees: the live picture and the shutter always go first, and one core stays free for them. */
private val Crew = ForkJoinPool((Runtime.getRuntime().availableProcessors() - 1).coerceIn(2, 7), { pool -> ForkJoinPool.defaultForkJoinWorkerThreadFactory.newThread(pool).apply { priority = Thread.NORM_PRIORITY - 1 } }, null, false)
internal fun parallel(n: Int, work: (Int) -> Unit) {
    val all = Runnable { IntStream.range(0, n).parallel().forEach { work(it) } }
    if (ForkJoinTask.getPool() === Crew) all.run() else Crew.submit(all).join()
}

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
        /** [right] and [down]: how many pixels are left out before the first cell. */
        fun of(p: Pixels, by: Int, right: Int = 0, down: Int = 0): Grey {
            val w = (p.width - right) / by; val h = (p.height - down) / by
            val out = FloatArray(w * h)
            parallel(h) { y ->
                val rows = IntArray(p.width * by)
                p.read(y * by + down, by, rows)
                if (by == 2) {
                    var i = right; val o = y * w; val r = p.width
                    // The same as below in one sum, as this is done for every photo.
                    for (x in 0 until w) {
                        out[o + x] = (luma(rows[i]) + luma(rows[i + 1]) + luma(rows[i + r]) + luma(rows[i + r + 1])) * .25f
                        i += 2
                    }
                    return@parallel
                }
                for (x in 0 until w) {
                    var s = 0
                    for (j in 0 until by) for (i in 0 until by) s += luma(rows[j * p.width + right + x * by + i])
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
 * [hold]: for each part of a square grid, how much of the others may come in, where an earlier try cost detail.
 * [base] is changed in place, one more photo at a time, so only two photos are ever in memory.
 */
class Merge(private val base: Pixels, private val hold: FloatArray? = null) {
    private val w = base.width; private val h = base.height
    private val grey = Grey.of(base, By)
    private val crisp = sharpness(grey)
    /** Two by two pixels are one cell: enough to decide what fits, at a quarter of the work. */
    private val cw = (w + 1) / 2
    /** How much light went into each cell, in photos times [Unit]. */
    private val much = ByteArray(cw * ((h + 1) / 2)) { Unit.toByte() }
    /** Photos in the picture, this one included, and those that did not fit. */
    var used = 1; private set
    var left = 0; private set
    /** The grain of a single photo, measured between two of them. Null while there is only one. */
    var grain: Grain? = null; private set

    private val holds = hold?.let { kotlin.math.sqrt(it.size.toFloat()).roundToInt() } ?: 0
    private fun held(x: Int, y: Int): Float {
        val u = (x.toFloat() / w * holds - .5f).coerceIn(0f, holds - 1f); val v = (y.toFloat() / h * holds - .5f).coerceIn(0f, holds - 1f)
        val a = min(u.toInt(), holds - 2); val b = min(v.toInt(), holds - 2); val p = u - a; val q = v - b; val o = b * holds + a; val g = hold!!
        return (g[o] * (1 - p) + g[o + 1] * p) * (1 - q) + (g[o + holds] * (1 - p) + g[o + holds + 1] * p) * q
    }

    /** How many photos' worth of light the place holds, on average over a small square of [side]. */
    fun depth(x: Int, y: Int, side: Int): Float {
        var s = 0; var n = 0
        var j = y; while (j < min(h, y + side)) { var i = x; while (i < min(w, x + side)) { s += much[j / 2 * cw + i / 2].toInt() and 255; n++; i += 4 }; j += 4 }
        return if (n == 0) 1f else s.toFloat() / n / Unit
    }

    /** How many times less grain the whole has, as photos: 4 means as good as 4 photos. */
    fun depth(): Float { var s = 0L; var n = 0; var i = 0; while (i < much.size) { s += much[i].toInt() and 255; n++; i += 97 }; return s.toFloat() / n / Unit }

    /**
     * Adds one more. [stops] is how much more light it got on purpose; it then helps only where it is not white. False if it was left
     * out, being blurred or of something else.
     */
    fun add(other: Pixels, stops: Float = 0f): Boolean {
        val g = Grey.of(other, By)
        // A moved lamp or face cannot make a photo half as crisp. A shaking hand does.
        // Threads as fine as a cell look softer if they fall between two cells, so before a photo is left out the cells are moved by a pixel.
        if (stops == 0f && sharpness(g) < crisp * .72f && (1..3).none { sharpness(Grey.of(other, By, it and 1, it shr 1)) >= crisp * .72f }) { left++; return false }
        // Darker or brighter on purpose: about alike first, or nothing would seem to fit.
        if (stops != 0f) { val k = 2f.pow(-stops / 2.2f); for (i in g.v.indices) g.v[i] = min(g.v[i] * k, 255f) }
        if (stops != 0f && sharpness(g) < crisp * .6f) { left++; return false }
        val tone = Tone.between(base, other, Field(grey, g, By), stops != 0f)
        val field = tone.field
        val seen = differences(other, field, tone)
        if (seen.calm < .25f) { left++; return false }
        if (grain == null && stops == 0f) grain = Grain.between(base, other, field, tone)
        val gain = 2f.pow(stops)
        val strip = 64; val usual = seen.usual
        // What grain alone makes two single photos differ, squared, for every brightness.
        val noise = (grain ?: Grain.guess(base)).let { g -> FloatArray(256) { l -> val b = l * Bins / 256; var q = 0f; for (y in g.y) q += y[b] * y[b]; 2 * q + .15f } }
        val share = FloatArray((h + strip - 1) / strip)
        inStrips(base, strip, 2) { top, rows, from, own ->
            val n = own.size / w; val cn = (n + 1) / 2; val lead = (top - from) / 2
            val moved = field.fetch(other, from, from + n)
            tone.apply(moved)
            // Difference over 6 x 6 pixels, each colour for itself: grain cancels out there, a moved edge does not.
            val dr = IntArray(cn * cw); val dg = IntArray(cn * cw); val db = IntArray(cn * cw); val light = IntArray(cn * cw); val apart = IntArray(cn * cw)
            for (y in 0 until cn) {
                val r0 = 2 * y * w; val r1 = min(2 * y + 1, n - 1) * w; val o = y * cw
                for (x in 0 until cw) {
                    val x0 = 2 * x; val x1 = min(x0 + 1, w - 1)
                    val a = own[r0 + x0]; val b = own[r0 + x1]; val c = own[r1 + x0]; val d = own[r1 + x1]
                    val e = moved[r0 + x0]; val f = moved[r0 + x1]; val g = moved[r1 + x0]; val i = moved[r1 + x1]
                    val r = (a shr 16 and 255) + (b shr 16 and 255) + (c shr 16 and 255) + (d shr 16 and 255)
                    val q = (a shr 8 and 255) + (b shr 8 and 255) + (c shr 8 and 255) + (d shr 8 and 255)
                    val v = (a and 255) + (b and 255) + (c and 255) + (d and 255)
                    dr[o + x] = r - (e shr 16 and 255) - (f shr 16 and 255) - (g shr 16 and 255) - (i shr 16 and 255)
                    dg[o + x] = q - (e shr 8 and 255) - (f shr 8 and 255) - (g shr 8 and 255) - (i shr 8 and 255)
                    db[o + x] = v - (e and 255) - (f and 255) - (g and 255) - (i and 255)
                    // How far single pixels differ: detail that does not lie exactly on itself shows here, and only here.
                    apart[o + x] = off(a, e) + off(b, f) + off(c, g) + off(d, i)
                    light[o + x] = if ((e and f and g and i) ushr 24 == 255) (r * 77 + q * 150 + v * 29) shr 10 else -1
                }
            }
            box3(dr, cw, cn); box3(dg, cw, cn); box3(db, cw, cn); box3(apart, cw, cn)
            val out = IntArray(rows * w)
            var sum = 0.0
            for (y in 0 until (rows + 1) / 2) {
                val o = (y + lead) * cw; val m = (top / 2 + y) * cw
                val y0 = 2 * y; val two = y0 + 1 < rows
                for (x in 0 until cw) {
                    val l = light[o + x]
                    val x0 = 2 * x; val x1 = min(x0 + 1, w - 1)
                    val i0 = (y0 + top - from) * w; val j0 = y0 * w
                    var weight = 0f
                    if (l >= 0) {
                        val fine = usual[l]
                        val d = max(abs(dr[o + x]), max(abs(dg[o + x]), abs(db[o + x]))) * (1 / 36f)
                        weight = if (d <= fine) 1f else (1 - (d - fine) / fine).coerceAtLeast(0f)
                        if (weight > 0) { if (stops == 0f) weight *= field.fit(x0, top + y0) else if (stops > 0) weight *= gain * ((190 - l) / 110f).coerceIn(0f, 1f) }
                    }
                    // Grain gets less with every photo, fine detail gets softer. Only as much is taken as is won.
                    if (weight > 0) { val own2 = noise[l]; val more = apart[o + x] * (1 / (36f * 16f)) - own2 * 1.15f; if (more > 0) weight *= own2 / (own2 + Blur * more) }
                    if (hold != null && weight > 0) weight *= held(x0, top + y0)
                    sum += min(1f, weight)
                    val k = much[m + x].toInt() and 255
                    val add = min((weight * Unit + .5f).toInt(), 255 - k)
                    if (add <= 0) {
                        out[j0 + x0] = own[i0 + x0]; out[j0 + x1] = own[i0 + x1]
                        if (two) { out[j0 + w + x0] = own[i0 + w + x0]; out[j0 + w + x1] = own[i0 + w + x1] }
                        continue
                    }
                    // The mean of all so far. What is lost by rounding is far below the grain.
                    val q = (add * 256 + (k + add) / 2) / (k + add)
                    out[j0 + x0] = mix(own[i0 + x0], moved[i0 + x0], q); out[j0 + x1] = mix(own[i0 + x1], moved[i0 + x1], q)
                    if (two) { out[j0 + w + x0] = mix(own[i0 + w + x0], moved[i0 + w + x0], q); out[j0 + w + x1] = mix(own[i0 + w + x1], moved[i0 + w + x1], q) }
                    much[m + x] = (k + add).toByte()
                }
            }
            share[top / strip] = (sum / ((rows + 1) / 2 * cw)).toFloat()
            out
        }
        used++
        return share.average() > 0
    }

    /** How far the same calm place lies apart in two photos, for every brightness, and how much of the picture is calm. */
    private class Seen(val usual: FloatArray, val calm: Float)
    private fun differences(o: Pixels, field: Field, tone: Tone): Seen {
        val bins = Array(Bins) { ArrayList<Float>() }
        val rows = (h / 24).coerceIn(1, 160)
        val found = arrayOfNulls<ArrayList<Pair<Int, Float>>>(rows)
        parallel(rows) { r ->
            val y = ((r + .5f) / rows * (h - 6)).toInt().coerceAtLeast(0); val end = min(h, y + 5)
            val own = IntArray((end - y) * w).also { base.read(y, end - y, it) }
            val moved = field.fetch(o, y, end); tone.apply(moved)
            val list = ArrayList<Pair<Int, Float>>()
            var x = 2
            while (x + 5 < w) {
                val s = IntArray(3); var l = 0; val n = (end - y) * 5
                for (j in 0 until end - y) for (i in x until x + 5) { val a = own[j * w + i]; val b = moved[j * w + i]; l += luma(a); for (k in 0..2) s[k] += (a shr 16 - 8 * k and 255) - (b shr 16 - 8 * k and 255) }
                list += l / n to max(abs(s[0]), max(abs(s[1]), abs(s[2]))).toFloat() / n
                x += 23
            }
            found[r] = list
        }
        found.forEach { it!!.forEach { (l, d) -> bins[l * Bins / 256] += d } }
        val all = bins.flatMap { it }.sorted(); // From the calmest fifth, as someone moving may fill most of the picture.
        val typical = (all.getOrElse(all.size / 5) { 1f }) * Middle
        // Twice what is usual still is grain. Where hardly anything is this bright, the whole picture tells.
        val each = FloatArray(Bins) { b -> val v = bins[b]; if (v.size < 40) typical else { v.sort(); min(v[v.size / 5] * Middle, typical * 2f) } }
        val usual = FloatArray(256) { l -> val p = ((l + .5f) * Bins / 256 - .5f).coerceIn(0f, Bins - 1f); val i = min(p.toInt(), Bins - 2); (each[i] + (each[i + 1] - each[i]) * (p - i)).coerceIn(.35f, 9f) * 2.4f + .6f }
        return Seen(usual, all.count { it < typical * 5 + 3 && it < 24 } / all.size.coerceAtLeast(1).toFloat())
    }

    /** Between two photos of one moment the light can differ a little, or a lot if that was asked for. This makes them alike. */
    class Tone internal constructor(internal val field: Field, private val to: Array<IntArray>, private val same: Boolean) {
        internal fun apply(p: IntArray) { if (!same) for (i in p.indices) { val c = p[i]; p[i] = (c and -0x1000000) or (to[0][c shr 16 and 255] shl 16) or (to[1][c shr 8 and 255] shl 8) or to[2][c and 255] } }

        companion object {
            /** [changed]: the light was changed on purpose. Otherwise it is all but the same, and only a small step is believed. */
            internal fun between(base: Pixels, o: Pixels, field: Field, changed: Boolean): Tone {
                val w = base.width; val h = base.height
                val rows = (h / 32).coerceIn(1, 120); val side = 12
                val pairs = Array(3) { Array(16) { ArrayList<FloatArray>() } }
                val found = arrayOfNulls<ArrayList<FloatArray>>(rows)
                parallel(rows) { r ->
                    val y = ((r + .5f) / rows * (h - side)).toInt().coerceAtLeast(0); val end = min(h, y + side)
                    val a = IntArray((end - y) * w).also { base.read(y, end - y, it) }; val b = field.fetch(o, y, end)
                    val list = ArrayList<FloatArray>()
                    var x = 0
                    while (x + side < w) {
                        val s = FloatArray(6); val n = (end - y) * side
                        for (j in 0 until end - y) for (i in x until x + side) { val p = a[j * w + i]; val q = b[j * w + i]; for (k in 0..2) { s[k] += (p shr 16 - 8 * k and 255).toFloat(); s[3 + k] += (q shr 16 - 8 * k and 255).toFloat() } }
                        for (k in 0..5) s[k] /= n
                        list += s; x += 31
                    }
                    found[r] = list
                }
                // White tells nothing about how bright it was.
                found.forEach { l -> l!!.forEach { s -> for (k in 0..2) if (s[k] < 246 && s[3 + k] < 246) pairs[k][(s[3 + k] / 16).toInt()] += floatArrayOf(s[3 + k], s[k]) } }
                val to = Array(3) { k ->
                    val xs = arrayListOf(0f); val ys = arrayListOf(0f)
                    for (b in pairs[k]) if (b.size >= 25) {
                        val off = b.map { it[1] - it[0] }.sorted(); val m = b.map { it[0] }.average().toFloat()
                        val mid = off[off.size / 2]; val apart = off.map { abs(it - mid) }.sorted()[off.size / 2]
                        // Light changes a whole brightness alike. Where the places differ among themselves, something moved.
                        if (apart > 1.2f + abs(mid) * .12f) continue
                        xs += m; ys += max(ys.last(), m + mid)
                    }
                    // Beyond what was seen, by the same step, or the same factor if the light was changed on purpose.
                    val f = if (xs.last() > 8) ys.last() / xs.last() else 1f
                    // Less than a step or so is chance, not light.
                    if (xs.indices.all { abs(xs[it] - ys[it]) < 1.2f }) return@Array IntArray(256) { it }
                    IntArray(256) { v ->
                        val i = xs.indexOfFirst { it >= v }
                        val t = when { i == 0 -> ys[0]; i < 0 -> if (!changed) v + ys.last() - xs.last() else v * f; else -> ys[i - 1] + (ys[i] - ys[i - 1]) * (v - xs[i - 1]) / (xs[i] - xs[i - 1]).coerceAtLeast(.01f) }
                        val near = if (changed) t else t.coerceIn(v * .85f - 2, v * 1.15f + 2)
                        (near + .5f).toInt().coerceIn(0, 255)
                    }
                }
                return Tone(field, to, to.all { t -> t.indices.all { v -> abs(t[v] - v) <= 0 } })
            }
        }
    }

    companion object {
        private const val By = 2
        private const val Tile = 32
        private const val Unit = 20
        private const val Run = 8
        /** How much a difference in fine detail counts against a photo, compared with grain. */
        private const val Blur = 3f
        internal const val Bins = 12
        /** From the calmest fifth of pure grain to its middle. */
        private const val Middle = 1.35f

        /** How crisp a photo is, without being fooled by grain: the steepest edges of a small copy. */
        internal fun sharpness(half: Grey): Float {
            // Means of 2 x 2 at every place, not on a grid: threads would look crisp or soft by where they happen to fall on it.
            val w = half.w; val v = half.v; val steep = IntArray(1024); var n = 0
            val rows = Array(4) { FloatArray(max(0, w - 1)) }
            fun means(y: Int) { val o = y * w; val to = rows[y and 3]; for (x in 0 until w - 1) to[x] = (v[o + x] + v[o + x + 1] + v[o + w + x] + v[o + w + x + 1]) * .25f }
            if (half.h > 3) { means(0); means(1) }
            for (y in 0 until half.h - 3) {
                means(y + 2); val a = rows[y and 3]; val b = rows[y + 2 and 3]
                for (x in 0 until w - 3) { val d = abs(a[x] - a[x + 2]) + abs(a[x] - b[x]); steep[min(1023, (d * 2).toInt())]++; n++ }
            }
            // The mean of the steepest hundredth.
            var take = max(1, n / 100); var s = 0f; val all = take
            for (b in 1023 downTo 0) { val k = min(take, steep[b]); s += k * (b + .5f); take -= k; if (take == 0) break }
            return s / all / 2
        }
        fun sharpness(p: Pixels, by: Int = By) = sharpness(Grey.of(p, by))

        /** The square of the difference in light, times 16. */
        private fun off(a: Int, b: Int): Int { val v = (a shr 16 and 255) - (b shr 16 and 255) + 2 * ((a shr 8 and 255) - (b shr 8 and 255)) + (a and 255) - (b and 255); return v * v }

        /** The sums of 3 x 3. What is missing at an edge is repeated. */
        internal fun box3(v: IntArray, w: Int, h: Int) {
            val line = IntArray(w)
            var above = IntArray(w); var here = IntArray(w)
            for (y in 0 until h) {
                val o = y * w
                System.arraycopy(v, o, line, 0, w)
                v[o] = line[0] * 2 + line[min(1, w - 1)]
                for (x in 1 until w - 1) v[o + x] = line[x - 1] + line[x] + line[x + 1]
                if (w > 1) v[o + w - 1] = line[w - 2] + line[w - 1] * 2
            }
            System.arraycopy(v, 0, above, 0, w)
            for (y in 0 until h) {
                val o = y * w; val n = min(y + 1, h - 1) * w
                System.arraycopy(v, o, here, 0, w)
                // The row below has not been changed yet.
                if (n == o) for (x in 0 until w) v[o + x] = above[x] + here[x] * 2 else for (x in 0 until w) v[o + x] = above[x] + here[x] + v[n + x]
                val t = above; above = here; here = t
            }
        }

        /** [q] of 256 parts of [b] into [a], red and blue in one go. */
        private fun mix(a: Int, b: Int, q: Int): Int {
            val p = 256 - q
            return -0x1000000 or (((a and 0xFF00FF) * p + (b and 0xFF00FF) * q + 0x800080) ushr 8 and 0xFF00FF) or (((a and 0xFF00) * p + (b and 0xFF00) * q + 0x8000) ushr 8 and 0xFF00)
        }
    }

    /** Where each part of the first photo lies in another one. */
    internal class Field(a: Grey, b: Grey, private val by: Int) {
        private val nx = (a.w + Tile - 1) / Tile; private val ny = (a.h + Tile - 1) / Tile
        private val dx = FloatArray(nx * ny); private val dy = FloatArray(nx * ny)
        /** How well each part was found: 1 is well, 0 is not at all. */
        private val fits = FloatArray(nx * ny)
        val reach: Int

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
            // On cloth and tiles many places fit alike, and grain picks a far one. A hand hardly moves within a moment, so the near one wins.
            if (abs(gx) > 2 || abs(gy) > 2) {
                val (x, y) = best(a, b, 0, 0, a.w, a.h, 0, 0, 2, 3)
                if (apart(a, b, 0, 0, a.w, a.h, x, y, 3) < apart(a, b, 0, 0, a.w, a.h, gx, gy, 3) * 1.02f) { gx = x; gy = y }
            }
            // For each part: how far beyond the step it lies, across and down, and how surely that is known.
            val near = FloatArray(nx * ny * 3)
            val own = FloatArray(nx * ny); val rough = FloatArray(nx * ny)
            parallel(ny) { j ->
                for (i in 0 until nx) {
                    // Each part may have gone its own way, so it is looked for widely in small copies, then closer. It takes in
                    // a little more than itself, so that empty walls follow what is beside them.
                    var x = gx; var y = gy
                    for (l in min(2, pa.size - 1) downTo 0) {
                        val x0 = (i * Tile - 8) shr l; val y0 = (j * Tile - 8) shr l; val x1 = ((i + 1) * Tile + 8) shr l; val y1 = ((j + 1) * Tile + 8) shr l
                        val spot = if (l == 2) best(pa[l], pb[l], x0, y0, x1, y1, Math.round(gx / 4f), Math.round(gy / 4f), 5, 1) else best(pa[l], pb[l], x0, y0, x1, y1, if (l == min(2, pa.size - 1)) gx shr l else x * 2, if (l == min(2, pa.size - 1)) gy shr l else y * 2, 1, 1)
                        x = spot.first; y = spot.second
                    }
                    val k = j * nx + i
                    val x0 = i * Tile - 8; val y0 = j * Tile - 8; val x1 = (i + 1) * Tile + 8; val y1 = (j + 1) * Tile + 8
                    // The way of the whole wins where it fits about as well.
                    if ((x != gx || y != gy) && apart(a, b, x0, y0, x1, y1, gx, gy, 1) < apart(a, b, x0, y0, x1, y1, x, y, 1) * 1.15f + .15f) { x = gx; y = gy }
                    finer(a, b, x0, y0, x1, y1, x, y, near, k * 3)
                    dx[k] = x + near[k * 3]; dy[k] = y + near[k * 3 + 1]
                    rough[k] = steps(a, i * Tile, j * Tile)
                }
            }
            // A hand that shakes moves, turns and nears the whole picture. That is known far better from all parts together than from
            // one, where grain alone moves the best place by a pixel, and thread by thread cloth would be smeared. So a part goes
            // its own way only if it fits clearly better there.
            var all = way(dx, near, gx.toFloat()); var down = way(dy, near, gy.toFloat())
            if (all == null || down == null) {
                // The parts do not agree, as on cloth, where each finds another thread. Then the picture as a whole says where it went.
                val p = FloatArray(3); finer(a, b, 0, 0, a.w, a.h, gx, gy, p, 0)
                all = floatArrayOf(gx + p[0], 0f, 0f); down = floatArrayOf(gy + p[1], 0f, 0f)
            }
            parallel(ny) { j ->
                for (i in 0 until nx) {
                    val k = j * nx + i
                    run {
                        val mx = all[0] + all[1] * i + all[2] * j; val my = down[0] + down[1] * i + down[2] * j
                        val x0 = i * Tile - 8; val y0 = j * Tile - 8; val x1 = (i + 1) * Tile + 8; val y1 = (j + 1) * Tile + 8
                        if (abs(mx - dx[k]) < .75f && abs(my - dy[k]) < .75f || apart(a, b, x0, y0, x1, y1, mx.roundToInt(), my.roundToInt(), 1) < apart(a, b, x0, y0, x1, y1, dx[k].roundToInt(), dy[k].roundToInt(), 1) * 1.15f + .15f) { dx[k] = mx; dy[k] = my }
                    }
                    own[k] = apart(a, b, i * Tile, j * Tile, (i + 1) * Tile, (j + 1) * Tile, dx[k].roundToInt(), dy[k].roundToInt(), 1)
                    dx[k] *= by; dy[k] *= by
                }
            }
            // What differs in the calmest parts is grain. Elsewhere a little more is fine where there is much to see, as nothing lies exactly on a pixel.
            val calm = own.sorted()[own.size / 5]; val level = rough.sorted()[rough.size / 5]
            for (k in fits.indices) { val most = calm * 1.35f + .5f + .4f * max(0f, rough[k] - level); fits[k] = (1 - (own[k] - most) / (most * .5f)).coerceIn(0f, 1f) }
            reach = dy.maxOf { abs(it) }.roundToInt() + 2
        }

        /** How much there is to see in a part: the mean step between neighbours. */
        private fun steps(a: Grey, x0: Int, y0: Int): Float {
            var s = 0f; var n = 0
            for (y in y0 until min(a.h - 1, y0 + Tile)) for (x in x0 until min(a.w - 1, x0 + Tile)) { val i = y * a.w + x; s += abs(a.v[i] - a.v[i + 1]) + abs(a.v[i] - a.v[i + a.w]); n++ }
            return if (n == 0) 0f else s / n / 2
        }

        /** [fits] at a pixel, soft between the parts. */
        fun fit(x: Int, y: Int): Float {
            val t = Tile * by
            val v = ((y + .5f) / t - .5f).coerceIn(0f, ny - 1f); val j = min(v.toInt(), max(0, ny - 2)); val j1 = min(j + 1, ny - 1)
            val u = ((x + .5f) / t - .5f).coerceIn(0f, nx - 1f); val i = min(u.toInt(), max(0, nx - 2)); val i1 = min(i + 1, nx - 1)
            return mix(fits, j * nx + i, j * nx + i1, j1 * nx + i, j1 * nx + i1, u - i, v - j)
        }

        private fun apart(a: Grey, b: Grey, x0: Int, y0: Int, x1: Int, y1: Int, dx: Int, dy: Int, step: Int, most: Float = Float.MAX_VALUE, all: Boolean = false): Float {
            // Half the rows say as much, at half the work. They are 1, 2 and 3 apart in turn: with even gaps threads, tiles and
            // blinds would be seen at some places only, and the wrong thread would seem to fit best.
            val some = y1 - y0 >= 40 && !all && step < 3; var gap = 0
            var s = 0f; var n = 0
            val l = max(max(0, x0), -dx); val r = min(min(a.w, x1), b.w - dx)
            var y = max(max(0, y0), -dy); val e = min(min(a.h, y1), b.h - dy)
            val cells = max(1, ((r - l + step - 1) / step) * (if (some) (e - y + 1) / 2 else (e - y + step - 1) / step)).toFloat()
            while (y < e) {
                var i = y * a.w + l; var j = (y + dy) * b.w + l + dx
                var x = l
                while (x < r) { s += abs(a.v[i] - b.v[j]); n++; x += step; i += step; j += step }
                // It cannot win any more.
                if (s > most * cells) return 1e9f
                if (some) { y += gap + 1; gap = (gap + 1) % 3 } else y += step
            }
            return if (n == 0) 1e9f else s / n
        }

        private fun best(a: Grey, b: Grey, x0: Int, y0: Int, x1: Int, y1: Int, cx: Int, cy: Int, r: Int, step: Int): Pair<Int, Int> {
            var bx = cx; var by = cy
            // Staying put wins on a tie, so plain areas do not wander.
            var least = apart(a, b, x0, y0, x1, y1, cx, cy, step) * .97f
            for (y in cy - r..cy + r) for (x in cx - r..cx + r) { if (x == cx && y == cy) continue; val d = apart(a, b, x0, y0, x1, y1, x, y, step, least); if (d < least) { least = d; bx = x; by = y } }
            return bx to by
        }

        /** Between two steps, from how the neighbours compare, and how sharply they do. */
        private fun finer(a: Grey, b: Grey, x0: Int, y0: Int, x1: Int, y1: Int, x: Int, y: Int, to: FloatArray, o: Int) {
            fun at(i: Int, j: Int) = apart(a, b, x0, y0, x1, y1, i, j, 1, all = true)
            val m = at(x, y); var sure = Float.MAX_VALUE
            fun part(l: Float, r: Float): Float { val k = max(l, r) - m; sure = min(sure, k); return if (k < .15f || k > 1e8f) 0f else ((l - r) / (2 * k)).coerceIn(-.5f, .5f) }
            to[o] = part(at(x - 1, y), at(x + 1, y)); to[o + 1] = part(at(x, y - 1), at(x, y + 1))
            to[o + 2] = if (sure > 1e8f) 0f else sure.coerceIn(0f, 8f)
        }

        /** The one movement most parts share, as start, change across and change down. Null if there is none. */
        private fun way(v: FloatArray, near: FloatArray, whole: Float): FloatArray? = way(v, near, whole, true) ?: way(v, near, whole, false)

        /** Looked for around the way of the [whole] picture first, else around the middle one. */
        private fun way(v: FloatArray, near: FloatArray, whole: Float, there: Boolean): FloatArray? {
            if (nx < 3 || ny < 3) return null
            fun sure(k: Int) = near[k * 3 + 2]
            // From the middle one, then without those that go elsewhere.
            val known = v.indices.filter { sure(it) > .15f }; if (known.size < 9) return null
            val sorted = known.sortedBy { v[it] }; val total = known.sumOf { sure(it).toDouble() }; var sum = 0.0
            var p = floatArrayOf(v[sorted.first { k -> sum += sure(k); sum >= total / 2 }], 0f, 0f)
            if (there) p = floatArrayOf(whole, 0f, 0f)
            for (reach in floatArrayOf(4f, 2f, 1f, 1f)) {
                val m = Array(3) { DoubleArray(4) }; var held = 0.0
                for (k in known) {
                    val x = k % nx; val y = k / nx; if (abs(v[k] - p[0] - p[1] * x - p[2] * y) > reach) continue
                    val w = sure(k).toDouble(); held += w; val r = doubleArrayOf(1.0, x.toDouble(), y.toDouble(), v[k].toDouble())
                    for (i in 0..2) for (j in 0..3) m[i][j] += w * r[i] * r[j]
                }
                if (held < total * .4) return null
                for (i in 0..2) { if (abs(m[i][i]) < 1e-6) return null; for (r in 0..2) if (r != i) { val f = m[r][i] / m[i][i]; for (c in i..3) m[r][c] -= f * m[i][c] } }
                p = FloatArray(3) { (m[it][3] / m[it][it]).toFloat() }
            }
            return p
        }

        private fun mix(v: FloatArray, a: Int, b: Int, c: Int, d: Int, fx: Float, fy: Float) = (v[a] * (1 - fx) + v[b] * fx) * (1 - fy) + (v[c] * (1 - fx) + v[d] * fx) * fy

        /** Rows [from] until [to] as they are found in the other photo. What lies beyond its edge is see-through, with the colour of the edge. */
        fun fetch(o: Pixels, from: Int, to: Int): IntArray {
            val w = o.width; val h = o.height
            val lo = max(0, from - reach); val hi = min(h, to + reach)
            val far = IntArray((hi - lo) * w).also { o.read(lo, hi - lo, it) }
            val out = IntArray((to - from) * w)
            for (y in from until to) runs(y, w) { x0, x1, mx, my ->
                val sy = y + my; val at = (y - from) * w; val row = (sy.coerceIn(lo, hi - 1) - lo) * w
                if (sy in 0 until h && x0 + mx >= 0 && x1 + mx <= w) System.arraycopy(far, row + x0 + mx, out, at + x0, x1 - x0)
                else for (x in x0 until x1) { val sx = x + mx; val c = far[row + sx.coerceIn(0, w - 1)]; out[at + x] = if (sx in 0 until w && sy in 0 until h) c else c and 0xFFFFFF }
            }
            return out
        }

        /** For every few pixels of row [y], how far off they are in the other photo. The parts' shifts blend into each other. */
        private inline fun runs(y: Int, w: Int, put: (Int, Int, Int, Int) -> Unit) {
            val t = Tile * by
            val v = ((y + .5f) / t - .5f).coerceIn(0f, ny - 1f); val j = min(v.toInt(), max(0, ny - 2)); val fy = v - j; val j1 = min(j + 1, ny - 1)
            var x = 0; var from = 0; var mx = 0; var my = 0
            while (x < w) {
                val u = ((x + Run / 2) / t.toFloat() - .5f).coerceIn(0f, nx - 1f); val i = min(u.toInt(), max(0, nx - 2)); val fx = u - i; val i1 = min(i + 1, nx - 1)
                val a = j * nx + i; val b = j * nx + i1; val c = j1 * nx + i; val d = j1 * nx + i1
                val px = Math.round(mix(dx, a, b, c, d, fx, fy)); val py = Math.round(mix(dy, a, b, c, d, fx, fy))
                if (x > 0 && (px != mx || py != my)) { put(from, x, mx, my); from = x }
                mx = px; my = py; x += Run
            }
            put(from, w, mx, my)
        }
    }
}
