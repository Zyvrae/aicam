package io.github.zyvrae.aicam.engine.finish

import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Takes the grain out of a photo, before anything is sharpened. At every scale, only what is no stronger than the grain itself is
 * weakened: colour specks strongly, the light gently. Hair, leaves and letters stand out of the grain and stay. Nothing can be added.
 */
object Clean {
    /** How strongly the light is cleaned: [k] times the grain counts as grain, and [stays] of what was taken out comes back. */
    enum class Light(internal val k: Float, internal val stays: Float) { Strong(1.4f, .03f), Natural(1f, .2f), Soft(.8f, .3f), Half(.8f, .65f), Nowhere(0f, 1f) }

    /**
     * In place. [depth] is how many photos' worth of light a small square holds. [enlarged] is how much larger than a whole 4:3
     * photo people will see this one: grain that is seen larger is cleaned more. [light] says where more than specks of colour goes.
     */
    fun run(p: Pixels, grain: Grain, depth: (Int, Int, Int) -> Float, enlarged: Float = 1f, alive: () -> Boolean = { true }, light: Light = Light.Strong) {
        val w = p.width; val h = p.height
        val more = 1 + .3f * ln(enlarged.coerceIn(1f, 6f)) / ln(2f)
        val cw = (w + Cell - 1) / Cell; val ch = (h + Cell - 1) / Cell
        // Grain left after laying photos over each other. A little never averages out, being the same in all.
        val left = FloatArray(cw * ch).also { m -> parallel(ch) { y -> for (x in 0 until cw) m[y * cw + x] = sqrt(1 / max(1f, depth(x * Cell, y * Cell, Cell)) + .03f) * more } }.let { smooth(it, cw, ch) }
        val tables = Tables(grain)
        // The widest blotches of colour are only known for sure where several photos were laid over each other.
        val colours = if (left.average() < .85f * more) ColourHow else ColourHow.copyOf(4)
        val across = (w + Core - 1) / Core
        var above = IntArray(0)
        val lanes = java.util.concurrent.ConcurrentLinkedQueue<Lane>()
        var top = 0
        while (top < h && alive()) {
            val end = min(h, top + Core); val from = max(0, top - Margin); val to = min(h, end + Margin)
            // Rows above have been written already. They were put aside before.
            val rows = IntArray((to - from) * w)
            System.arraycopy(above, 0, rows, 0, above.size)
            IntArray((to - top) * w).also { p.read(top, to - top, it); System.arraycopy(it, 0, rows, above.size, it.size) }
            val out = IntArray((end - top) * w)
            parallel(across) { i ->
                val lane = lanes.poll() ?: Lane()
                lane.tile(rows, w, from, to, max(0, i * Core - Margin), min(w, (i + 1) * Core + Margin), i * Core, min(w, (i + 1) * Core), top, end, out, tables, light, colours, left, cw)
                lanes += lane
            }
            above = rows.copyOfRange((max(0, end - Margin) - from) * w, (end - from) * w)
            p.write(top, end - top, out)
            top = end
        }
    }

    private fun smooth(m: FloatArray, w: Int, h: Int) = FloatArray(m.size) { i ->
        val x = i % w; val y = i / w; var s = 0f; var n = 0
        for (b in max(0, y - 1)..min(h - 1, y + 1)) for (a in max(0, x - 1)..min(w - 1, x + 1)) { s += m[b * w + a]; n++ }
        s / n
    }

    /** The grain's strength for each of 256 brightnesses. */
    internal class Tables(g: Grain) {
        private fun each(a: Array<FloatArray>) = Array(a.size) { s -> FloatArray(256) { l -> val p = ((l + .5f) * Merge.Bins / 256 - .5f).coerceIn(0f, Merge.Bins - 1f); val i = min(p.toInt(), Merge.Bins - 2); a[s][i] + (a[s][i + 1] - a[s][i]) * (p - i) } }
        val y = each(g.y); val u = each(g.u); val v = each(g.v)
        /** How far apart, squared, two places of one colour may be by grain alone. */
        val specks = FloatArray(256) { l -> var q = 0f; for (s in u.indices) q += u[s][l] * u[s][l] + v[s][l] * v[s][l]; q * Alike }
    }

    /** One thread's room for its work. */
    private class Lane {
        private val full = Room * Room; private val halfRoom = (Room / 2 + 1) * (Room / 2 + 1)
        private val y = Plane(full); private val u = Plane(full); private val v = Plane(full)
        private val hy = Plane(halfRoom); private val hu = Plane(halfRoom); private val hv = Plane(halfRoom)
        private val done = Plane(full); private val doneU = Plane(halfRoom); private val doneV = Plane(halfRoom)
        private val steps = Array(5) { s -> Plane(((Room shr s) + 1) * ((Room shr s) + 1)) }; private val lights = Array(5) { s -> Plane(((Room shr s) + 1) * ((Room shr s) + 1)) }
        private val ready = Array(4) { s -> Plane(((Room shr s + 1) + 1) * ((Room shr s + 1) + 1)) }
        private val d = FloatArray(full); private val e = FloatArray(full); private val t = FloatArray(full); private val most = FloatArray(full); private val calm = FloatArray(full); private val line = FloatArray(Room + 4); private val sums = FloatArray(Room + 4)

        fun tile(rows: IntArray, w: Int, from: Int, to: Int, l: Int, r: Int, left: Int, right: Int, top: Int, end: Int, out: IntArray, tables: Tables, how: Light, colours: FloatArray, much: FloatArray, cw: Int) {
            // Colours are looked at in half the size, so both sides are even. What is missing at the edge is repeated.
            val tw = (r - l + 1) / 2 * 2; val th = (to - from + 1) / 2 * 2
            y.size(tw, th); u.size(tw, th); v.size(tw, th)
            for (j in 0 until th) { val row = min(j, to - from - 1) * w; for (i in 0 until tw) {
                val c = rows[row + min(l + i, r - 1)]; val k = j * tw + i; val b = Grain.bright(c)
                y.v[k] = b; u.v[k] = (c and 255) - b; v.v[k] = (c shr 16 and 255) - b
            } }
            halve(u, hu); halve(v, hv); halve(y, hy)
            if (how == Light.Nowhere) { done.size(tw, th); System.arraycopy(y.v, 0, done.v, 0, tw * th) } else alike(how, tables.y, much, cw, l, from)
            gentle(hu, hy, tables.u, colours, None, much, cw, l, from, 2, doneU); gentle(hv, hy, tables.v, colours, None, much, cw, l, from, 2, doneV)
            even(tables, much, cw, l, from)
            for (i in 0 until tw * th) done.v[i] -= y.v[i]
            for (i in 0 until hu.w * hu.h) { doneU.v[i] -= hu.v[i]; doneV.v[i] -= hv.v[i] }
            val hw = tw / 2
            for (j in top until end) {
                val a = (j - from) * tw - l; val c0 = (j - from) / 2; val c1 = min(c0 + 1, th / 2 - 1).let { if ((j - from) % 2 == 0) max(0, c0 - 1) else it }
                for (x in left until right) {
                    val i = a + x; val hx = (x - l) / 2; val nx = (if ((x - l) % 2 == 0) max(0, hx - 1) else min(hx + 1, hw - 1))
                    fun soft(v: FloatArray) = (v[c0 * hw + hx] * 3 + v[c0 * hw + nx]) * .1875f + (v[c1 * hw + hx] * 3 + v[c1 * hw + nx]) * .0625f
                    val dy = done.v[i]; val du = soft(doneU.v); val dv = soft(doneV.v)
                    // A trace of grain stays, alike everywhere, so nothing looks like plastic.
                    val ny = y.v[i] + dy * (1 - how.stays); val nr = ny + v.v[i] + dv; val nb = ny + u.v[i] + du
                    val ng = (ny - .299f * nr - .114f * nb) / .587f
                    out[(j - top) * w + x] = -0x1000000 or (step(nr) shl 16) or (step(ng) shl 8) or step(nb)
                }
            }
        }

        private val num = FloatArray(full); private val den = FloatArray(full); private val apart = FloatArray(full); private val band = Plane(full)

        /**
         * The light, scale by scale: each place takes the mean of those near it that look the same but for grain. Threads, hair and
         * letters repeat and are found again, so they stay, and blotches of any width go. From coarse to fine.
         */
        private fun alike(how: Light, grain: Array<FloatArray>, much: FloatArray, cw: Int, l: Int, from: Int) {
            val n = Far.size
            fun g(s: Int) = if (s == 0) y else steps[s - 1]
            for (s in 0 until n) half(g(s), steps[s], line)
            // The grain of a scale and the coarser ones that can still be seen in it.
            for (s in n - 1 downTo 0) {
                val p = g(s); val w = p.w; val h = p.h; val v = p.v; val wide = 1 shl s
                val lut = FloatArray(256) { b -> var q = 0f; for (t in s until min(n, s + 3)) q += grain[t][b] * grain[t][b]; sqrt(q) * how.k }
                for (y in 0 until h) { val row = min((from + y * wide) / Cell, much.size / cw - 1) * cw; val o = y * w
                    for (x in 0 until w) most[o + x] = lut[v[o + x].toInt().coerceIn(0, 255)] * much[row + min((l + x * wide) / Cell, cw - 1)] }
                if (s < n - 1) dots(v, w, h)
                for (i in 0 until w * h) { num[i] = v[i]; den[i] = 1f; most[i] = 1 / (2 * most[i] * most[i] + .002f) }
                val near = Far[s]; for (k in near.indices step 2) pair(v, w, h, near[k], near[k + 1], Patch[s], 1 / Loose[s])
                band.size(w, h); for (i in 0 until w * h) band.v[i] = num[i] / den[i]
                val into = (if (s == 0) done else ready[s - 1]).size(w, h)
                half(band, lights[s], line)
                twice(lights[s], w, h, line) { y, r -> val o = y * w; for (x in 0 until w) d[o + x] = band.v[o + x] - r[x] }
                twice(if (s == n - 1) steps[s] else ready[s], w, h, line) { y, r -> val o = y * w; for (x in 0 until w) into.v[o + x] = r[x] + d[o + x] }
            }
        }

        /** A dot that stands alone within three pixels is pulled to what is around it. A line crosses the ring round it and stays, and so do strong lights. */
        private fun dots(v: FloatArray, w: Int, h: Int) {
            if (w < 8 || h < 8) return
            System.arraycopy(v, 0, t, 0, w * h)
            for (y in 3 until h - 3) for (i in y * w + 3 until y * w + w - 3) {
                val c = t[i]; var lo = t[i + 3]; var hi = lo
                // Most places lie between the first few, so the rest is rarely looked at.
                var k = 0; while (k < Ring.size) { val q = t[i + Ring[k] * w + Ring[k + 1]]; if (q < lo) lo = q else if (q > hi) hi = q; if (c in lo..hi) break; k += 2 }
                if (k < Ring.size) continue
                val to = if (c < lo) lo else hi
                if (kotlin.math.abs(to - c) < 6 * most[i]) v[i] = to
            }
        }

        /** All places against those [dx], [dy] away, both ways at once. */
        private fun pair(v: FloatArray, w: Int, h: Int, dx: Int, dy: Int, r: Int, loose: Float) {
            val x0 = max(0, -dx); val x1 = min(w, w - dx); val rows = h - dy; val cols = x1 - x0
            if (rows < 2 * r + 1 || cols < 2 * r + 1) return
            val q = 1f / ((2 * r + 1) * (2 * r + 1)); val to = dy * w + dx
            for (y in 0 until rows) { val o = y * w; for (x in x0 until x1) { val a = v[o + x] - v[o + x + to]; e[o + x] = a * a } }
            for (y in 0 until rows) {
                val o = y * w; var s = e[o + x0] * (r + 1); for (x in 1..r) s += e[o + x0 + x]
                for (x in x0 until x1) { apart[o + x] = s; s += e[o + min(x + r + 1, x1 - 1)] - e[o + max(x - r, x0)] }
            }
            for (x in x0 until x1) sums[x] = 0f
            for (y in -r..r) { val o = max(0, y) * w; for (x in x0 until x1) sums[x] += apart[o + x] }
            for (y in 0 until rows) {
                val o = y * w; val a = min(y + r + 1, rows - 1) * w; val b = max(y - r, 0) * w
                for (x in x0 until x1) {
                    val i = o + x; val j = i + to
                    val m = 1 - max(0f, sums[x] * q * most[i] - 1) * loose
                    if (m > 0) { val k = m * m; num[i] += k * v[j]; den[i] += k; num[j] += k * v[i]; den[j] += k }
                    sums[x] += apart[a + x] - apart[b + x]
                }
            }
        }

        /**
         * Specks of colour: each place takes the mean colour of those around it that have nearly the same one. Nothing crosses the
         * edge to another colour, and the light, which holds threads, hair and leaves, is not touched.
         */
        private fun even(tables: Tables, much: FloatArray, cw: Int, l: Int, from: Int) {
            val w = doneU.w; val h = doneU.h; val a = doneU.v; val b = doneV.v
            System.arraycopy(a, 0, d, 0, w * h); System.arraycopy(b, 0, e, 0, w * h)
            for (y in 0 until h) {
                val row = min((from + y * 2) / Cell, much.size / cw - 1) * cw
                val o = y * w
                for (x in 0 until w) {
                    val m = much[row + min((l + x * 2) / Cell, cw - 1)]
                    near[x] = 1 / (tables.specks[hy.v[o + x].toInt().coerceIn(0, 255)] * m * m + .5f)
                    su[x] = 0f; sv[x] = 0f; sn[x] = 1f
                }
                // One neighbour for the whole row, then the next: processors do several places at once that way.
                for (k in Around.indices step 2) {
                    val dx = Around[k]; val r = (y + Around[k + 1]).coerceIn(0, h - 1) * w
                    val x0 = max(0, -dx).coerceAtMost(w); val x1 = (w - max(0, dx)).coerceAtLeast(x0)
                    for (x in 0 until x0) add(o + x, r, x)
                    for (x in x1 until w) add(o + x, r + w - 1, x)
                    add(o, r + dx, x0, x1)
                }
                for (x in 0 until w) { a[o + x] = d[o + x] + su[x] / sn[x]; b[o + x] = e[o + x] + sv[x] / sn[x] }
            }
        }

        private val near = FloatArray(Room); private val su = FloatArray(Room); private val sv = FloatArray(Room); private val sn = FloatArray(Room)
        private fun add(i: Int, j: Int, x: Int) { val p = d[j] - d[i]; val q = e[j] - e[i]; val f = max(0f, 1 - (p * p + q * q) * near[x]); su[x] += p * f; sv[x] += q * f; sn[x] += f }
        private fun add(o: Int, r: Int, from: Int, to: Int) {
            val d = d; val e = e; val near = near; val su = su; val sv = sv; val sn = sn
            for (x in from until to) { val p = d[r + x] - d[o + x]; val q = e[r + x] - e[o + x]; val f = max(0f, 1 - (p * p + q * q) * near[x]); su[x] += p * f; sv[x] += q * f; sn[x] += f }
        }

        private fun step(v: Float) = (v + .5f).toInt().coerceIn(0, 255)

        private fun halve(a: Plane, to: Plane) { to.size(a.w / 2, a.h / 2); val v = a.v; val w = a.w
            for (y in 0 until to.h) for (x in 0 until to.w) { val i = 2 * y * w + 2 * x; to.v[y * to.w + x] = (v[i] + v[i + 1] + v[i + w] + v[i + w + 1]) * .25f } }

        /** Splits [a] into scales. In each, what is no stronger than the grain around it is taken out. */
        private fun gentle(a: Plane, light: Plane, grain: Array<FloatArray>, how: FloatArray, keep: FloatArray, much: FloatArray, cw: Int, l: Int, from: Int, by: Int, to: Plane) {
            val n = how.size
            fun g(s: Int) = if (s == 0) a else steps[s - 1]
            fun li(s: Int) = if (s == 0) light else if (light === a) steps[s - 1] else lights[s - 1]
            for (s in 0 until n) { half(g(s), steps[s], line); if (light !== a) half(li(s), lights[s], line) }
            // From coarse to fine, each measured against the untouched next one and put back onto the finished one.
            for (s in n - 1 downTo 0) {
                val p = g(s); val w = p.w; val h = p.h; val b = li(s).v; val lut = grain[min(s, grain.size - 1)]; val k = how[s]
                twice(steps[s], w, h, line) { y, r -> val o = y * w; for (x in 0 until w) { val q = p.v[o + x] - r[x]; d[o + x] = q; e[o + x] = q * q } }
                for (y in 0 until h) {
                    val row = min((from + y * by * (1 shl s)) / Cell, much.size / cw - 1) * cw; val o = y * w
                    // Neighbours share a cell, so it is looked up once for all of them.
                    val wide = by shl s; var x = 0
                    while (x < w) {
                        val c = (l + x * wide) / Cell; val end = min(w, ((c + 1) * Cell - l + wide - 1) / wide); val m = k * much[row + min(c, cw - 1)]
                        while (x < end) { most[o + x] = m * lut[b[o + x].toInt().coerceIn(0, 255)]; x++ }
                    }
                }
                // Over a wide place grain alone always adds up to the same. More than that is cloth, sand or skin, however faint.
                for (i in 0 until w * h) { val m = most[i] / k; calm[i] = min(e[i] / (m * m + .01f), Loud) }
                blur(calm, w, h, Wide[s])
                lone(w, h)
                blur(e, w, h, 2)
                for (y in 0 until h) {
                    val o = y * w
                    for (x in 0 until w) {
                        val m = most[o + x]; val c = calm[o + x]
                        // In a flat place even what sticks out by chance is grain.
                        val sure = if (c <= Flat) Surely else if (c >= Alive) 1f else 1 + (Surely - 1) * (Alive - c) / (Alive - Flat)
                        e[o + x] = max(0f, 1 - m * m * sure / (e[o + x] + .001f))
                    }
                }
                blur(e, w, h, 1)
                val into = (if (s == 0) to else ready[s - 1]).size(w, h)
                val stay = keep[s]
                twice(if (s == n - 1) steps[s] else ready[s], w, h, line) { y, r -> val o = y * w; for (x in 0 until w) {
                    val c = calm[o + x]; val keeps = if (c <= Flat) stay * Least else if (c >= Alive) stay else stay * (Least + (1 - Least) * (c - Flat) / (Alive - Flat))
                    into.v[o + x] = r[x] + d[o + x] * (keeps + (1 - keeps) * e[o + x])
                } }
            }
        }

        /** A speck stands alone, a line or an edge has neighbours. So a speck must not pass for something to see. Very strong ones are lights or stars. */
        private fun lone(w: Int, h: Int) {
            for (y in 1 until h - 1) for (i in y * w + 1 until y * w + w - 1) {
                val q = e[i]; val m = most[i] * most[i]
                if (q <= m || q > 49 * m) { continue }
                var s = -q
                for (a in i - w..i + w step w) s += d[a - 1] * d[a - 1] + d[a] * d[a] + d[a + 1] * d[a + 1]
                if (s * .4f < q) e[i] = s * .4f
            }
        }

        private fun blur(v: FloatArray, w: Int, h: Int, r: Int) {
            val q = 1f / (2 * r + 1)
            for (y in 0 until h) {
                val o = y * w; var s = v[o] * (r + 1); for (x in 1..r) s += v[o + min(x, w - 1)]
                for (x in 0 until w) { t[o + x] = s * q; s += v[o + min(x + r + 1, w - 1)] - v[o + max(x - r, 0)] }
            }
            java.util.Arrays.fill(sums, 0, w, 0f)
            for (y in -r..r) { val o = y.coerceIn(0, h - 1) * w; for (x in 0 until w) sums[x] += t[o + x] }
            for (y in 0 until h) {
                val o = y * w; val a = min(y + r + 1, h - 1) * w; val b = max(y - r, 0) * w
                for (x in 0 until w) { v[o + x] = max(0f, sums[x] * q); sums[x] += t[a + x] - t[b + x] }
            }
        }
    }

    private const val Cell = 16
    private const val Core = 640; private const val Margin = 96
    private const val Room = Core + 2 * Margin
    private const val Alike = 8f
    /** Steps across and down, in pairs of pixels: near ones and far ones, as blotches are wide. */
    private val Around = intArrayOf(1, 0, -1, 0, 0, 1, 0, -1, 3, 1, -3, -1, -1, 3, 1, -3, 5, -2, -5, 2, 2, 5, -2, -5, 8, 3, -8, -3, -3, 8, 3, -8, 5, 6, -5, -6, 6, -5, -6, 5)
    /** Energy of a wide place, in times the grain's own: up to [Flat] there is nothing but grain, from [Alive] on there is something to keep. */
    private const val Flat = 1.35f; private const val Alive = 1.9f; private const val Loud = 5f
    /** Of what usually stays of the grain, this much stays in a flat place. */
    private const val Least = .06f
    private const val Surely = 2f
    private val Wide = intArrayOf(12, 9, 6, 4, 3)
    /** Steps to look at, one half of all round, as each pair counts both ways. */
    private fun round(r: Int, every: Boolean) = (0..r).flatMap { y -> (-r..r).filter { x -> (y > 0 || x > 0) && (every || (x + y) % 2 == 0) }.flatMap { x -> listOf(x, y) } }.toIntArray()
    private val Far = arrayOf(round(3, false), round(4, false), round(5, false), round(5, true), round(4, true))
    private val Patch = intArrayOf(3, 3, 2, 2, 2)
    /** How far beyond the grain two places may differ. Coarse scales have few pixels to tell by. */
    private val Loose = floatArrayOf(1f, 1.3f, 2f, 3f, 4f)
    private val Ring = intArrayOf(0, 3, 0, -3, 3, 0, -3, 0, 2, 2, -2, -2, 2, -2, -2, 2, 1, 3, -1, -3, 3, -1, -3, 1, -1, 3, 1, -3, 3, 1, -3, -1)
    private val None = FloatArray(5)
    private val ColourHow = floatArrayOf(1.4f, 1.4f, 1.3f, 1.2f, 1.1f)
}
