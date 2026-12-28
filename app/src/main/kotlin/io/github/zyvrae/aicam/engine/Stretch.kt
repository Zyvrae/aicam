package io.github.zyvrae.aicam.engine

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * How a photo lies on the live frame of the same moment: it covers [across] of the frame's width and [down] of its height.
 * [wide] is how much too wide the photo is beside the live frame: 1 if both have the same shapes in them.
 */
data class Fit(val wide: Float, val across: Float, val down: Float, val match: Float, val lead: Float) {
    /** So clear that no second photo is needed. */
    val clear get() = match >= .8f && lead >= .3f
}

/** Cameras squeeze a 16:9 cut into a 4:3 file or the other way round, so these are the usual ways. Any amount between is measured too. */
val Stretches = listOf(.75f, 1f, 4 / 3f)

/**
 * Lays [photo] over [live], both upright, and finds how much of the live frame it covers each way.
 * Null if the scene is too plain, moved too much, or fits in more than one way: then nobody can be sure.
 */
fun fit(photo: LumaGrid, live: LumaGrid): Fit? {
    val shape = photo.width.toFloat() / photo.height / (live.width.toFloat() / live.height)
    val p1 = Plane(photo); val l1 = Plane(live)
    if (p1.life < .12f || l1.life < .12f) return null
    // Stripes and rows look the same however wide they are pulled.
    if (p1.oneWay || l1.oneWay) return null
    val p = p1.even(); val l = l1.even()
    val p0 = Plane(photo, 3).even(); val l0 = Plane(live, 3).even()

    // Roughly first: every size from .6 to 1.6 each way.
    val sizes = FloatArray(24) { exp(ln(.6f) + it * .0427f) }
    val tries = ArrayList<Try>()
    val room = maxOf(2, l0.w / 14)
    for (a in sizes) for (b in sizes) {
        val wide = shape * b / a
        if (wide < .66f || wide > 1.52f) continue
        tries += l0.best(p0, a, b, 0f, 0f, room)
    }
    // Then closely, the best few of each kind, so that each kind gets its fair chance.
    // In a pattern that repeats the rough look can miss a fit that is as good, so the usual ways of each kind are always looked at too.
    val best = Stretches.map { s ->
        val usual = listOf(1f to s / shape, shape / s to 1f).flatMap { (a, b) -> listOf(-1f, 0f, 1f).flatMap { y -> listOf(-1f, 0f, 1f).map { x -> Try(a, b, x * 2, y * 2, 0f) } } }
            .filter { it.a in .55f..1.7f && it.b in .55f..1.7f }.map { l0.best(p0, it.a, it.b, it.x, it.y, 1).let { t -> l.best(p, t.a, t.b, t.x * 3, t.y * 3, 3) } }.sortedByDescending { it.score }.take(1).map { Try(it.a, it.b, it.x / 3, it.y / 3, it.score) }
        (usual + tries.filter { abs(ln(shape * it.b / it.a / s)) < .075f }.sortedByDescending { it.score }.take(3)).map { t -> closer(t, p, l, 3) { abs(ln(shape * it.b / it.a / s)) < .075f } }.maxByOrNull { it.score }
    }
    val first = best.indices.maxByOrNull { best[it]?.score ?: -1f } ?: return null
    var win = best[first] ?: return null
    fun wide(t: Try) = shape * t.b / t.a
    // The real amount may lie between the usual ones.
    val between = tries.filter { t -> Stretches.none { abs(ln(wide(t) / it)) < .075f } }.sortedByDescending { it.score }.take(3).map { t -> closer(t, p, l, 3) { wide(it) in .7f..1.43f } }.maxByOrNull { it.score }
    if (between != null && between.score > win.score + .01f) {
        val lead = between.score - best.filterNotNull().filter { abs(ln(wide(it) / wide(between))) > .11f }.maxOf { it.score }
        if (Stretches.any { abs(ln(wide(between) / it)) < .06f }) win = between
        // Nothing usual, so it takes the strongest proof.
        else return if (between.score < .85f || lead < .3f || abs(between.x) > l.w * .15f || abs(between.y) > l.h * .15f) null else Fit(wide(between), between.a, between.b, between.score, lead)
    }
    val lead = win.score - best.indices.filter { it != first }.maxOf { best[it]?.score ?: -1f }
    val wide = wide(win)
    if (abs(ln(wide / Stretches[first])) > .065f) return null
    // To call a photo stretched takes more: real ones match far above this, and a mistake would spoil a good photo.
    if (Stretches[first] == 1f) { if (win.score < .6f || lead < .2f) return null }
    else if (win.score < .72f || lead < .25f || abs(win.x) > l.w * .15f || abs(win.y) > l.h * .15f) return null
    return Fit(wide, win.a, win.b, win.score, lead)
}

private class Try(val a: Float, val b: Float, val x: Float, val y: Float, val score: Float)

/** Never leaves its own kind: a wrong shape would only drift towards the right one and look as good. */
private fun closer(from: Try, p: Plane, l: Plane, rounds: Int, own: (Try) -> Boolean): Try {
    var best = l.best(p, from.a, from.b, from.x * 3, from.y * 3, 3)
    var step = .03f
    repeat(rounds) {
        for ((i, j) in Around) {
            val t = l.best(p, best.a * (1 + i * step), best.b * (1 + j * step), best.x, best.y, 1)
            if (t.score > best.score && own(t)) best = t
        }
        step /= 2
    }
    return best
}

private val Around = listOf(-1 to 0, 1 to 0, 0 to -1, 0 to 1, -1 to -1, 1 to 1, -1 to 1, 1 to -1)

/** Brightness without its light: each place is measured against what is around it, so exposure and finish do not count. */
private class Plane(val w: Int, val h: Int, val v: FloatArray) {
    var life = 1f; private set
    /** All there is to see changes in one direction only. */
    var oneWay = false; private set

    constructor(g: LumaGrid, by: Int = 1) : this(g.width / by, g.height / by, FloatArray((g.width / by) * (g.height / by))) {
        for (y in 0 until h) for (x in 0 until w) {
            var s = 0
            for (j in 0 until by) for (i in 0 until by) s += g[x * by + i, y * by + j]
            v[y * w + x] = s.toFloat() / (by * by)
        }
        var lively = 0
        for (y in 0 until h - 1) for (x in 0 until w - 1) if (abs(v[y * w + x] - v[y * w + x + 1]) + abs(v[y * w + x] - v[(y + 1) * w + x]) > 8) lively++
        life = lively.toFloat() / (w * h)
        // Over a few cells, so that grain does not count.
        var side = 0f; var up = 0f; val k = 3
        fun mean(x: Int, y: Int): Float { var s = 0f; for (j in 0 until k) for (i in 0 until k) s += v[(y + j) * w + x + i]; return s / (k * k) }
        for (y in 0 until h - 2 * k step 2) for (x in 0 until w - 2 * k step 2) { val m = mean(x, y); side += abs(m - mean(x + k, y)); up += abs(m - mean(x, y + k)) }
        oneWay = minOf(side, up) < maxOf(side, up) * .2f
    }

    fun even(): Plane {
        val r = maxOf(2, w / 12)
        val mean = blur(v, r)
        val square = blur(FloatArray(v.size) { v[it] * v[it] }, r)
        return Plane(w, h, FloatArray(v.size) { (v[it] - mean[it]) / (sqrt(maxOf(0f, square[it] - mean[it] * mean[it])) + 6f) })
    }

    private fun blur(from: FloatArray, r: Int): FloatArray {
        val mid = FloatArray(from.size); val out = FloatArray(from.size)
        for (y in 0 until h) { var s = 0f; var n = 0
            for (x in -r until w) {
                if (x + r < w) { s += from[y * w + x + r]; n++ }
                if (x - r - 1 >= 0) { s -= from[y * w + x - r - 1]; n-- }
                if (x >= 0) mid[y * w + x] = s / n
            } }
        for (x in 0 until w) { var s = 0f; var n = 0
            for (y in -r until h) {
                if (y + r < h) { s += mid[(y + r) * w + x]; n++ }
                if (y - r - 1 >= 0) { s -= mid[(y - r - 1) * w + x]; n-- }
                if (y >= 0) out[y * w + x] = s / n
            } }
        return out
    }

    /** [p] made [a] x [b] of this size, its middle moved by [x], [y] cells and up to [room] cells more: the place where it matches best. */
    fun best(p: Plane, a: Float, b: Float, x: Float, y: Float, room: Int): Try {
        // The photo as it would look on this frame, with a margin to move in.
        val mw = w + 2 * room; val mh = h + 2 * room
        val on = Scratch.get()!!.of(mw * mh)
        val xs = IntArray(mw); val fx = FloatArray(mw)
        for (i in 0 until mw) { val u = ((i - room + .5f - w / 2f - x) / (a * w) + .5f) * p.w - .5f; xs[i] = if (u < 0 || u >= p.w - 1) -1 else u.toInt(); fx[i] = u - u.toInt() }
        for (j in 0 until mh) {
            val t = ((j - room + .5f - h / 2f - y) / (b * h) + .5f) * p.h - .5f
            if (t < 0 || t >= p.h - 1) { on.fill(Float.NaN, j * mw, j * mw + mw); continue }
            val r = t.toInt() * p.w; val f = t - t.toInt()
            for (i in 0 until mw) {
                val c = xs[i]
                on[j * mw + i] = if (c < 0) Float.NaN else {
                    val top = p.v[r + c] + (p.v[r + c + 1] - p.v[r + c]) * fx[i]
                    top + (p.v[r + p.w + c] + (p.v[r + p.w + c + 1] - p.v[r + p.w + c]) * fx[i] - top) * f
                }
            }
        }
        var top = -1f; var tx = 0; var ty = 0
        for (dy in -room..room) for (dx in -room..room) {
            var n = 0; var s = 0f; var t = 0f; var ss = 0f; var tt = 0f; var st = 0f
            for (j in 0 until h) {
                var q = (j + room - dy) * mw + room - dx; var o = j * w
                val end = o + w
                while (o < end) { val m = on[q++]; val k = v[o++]; if (m == m) { n++; s += m; t += k; ss += m * m; tt += k * k; st += m * k } }
            }
            if (n < w * h * .3f) continue
            val score = (st - s * t / n) / sqrt(maxOf(1e-3f, (ss - s * s / n) * (tt - t * t / n)))
            if (score > top) { top = score; tx = dx; ty = dy }
        }
        return Try(a, b, x + tx, y + ty, top)
    }

    private class Room { private var a = FloatArray(0); fun of(n: Int): FloatArray { if (a.size < n) a = FloatArray(n); return a } }
    private companion object { val Scratch: ThreadLocal<Room> = ThreadLocal.withInitial { Room() } }
}

/** Cells of the pictures that are compared, for a picture of this shape. Its short side has 96. */
fun compared(w: Int, h: Int): LumaGrid = if (w < h) LumaGrid(96, (96f * h / w).roundToInt()) else LumaGrid((96f * w / h).roundToInt(), 96)
