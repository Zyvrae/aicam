package io.github.zyvrae.aicam.engine.finish

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/** A colour table with [side] points for each of red, green and blue. Red changes fastest. */
class Cube(val side: Int, val values: FloatArray) {
    /** Moves one colour, 0 to 1 each, by [much] of this table. */
    fun through(c: FloatArray, much: Float) {
        val m = side - 1
        val x = min((c[0] * m).toInt(), m - 1); val y = min((c[1] * m).toInt(), m - 1); val z = min((c[2] * m).toInt(), m - 1)
        val fx = c[0] * m - x; val fy = c[1] * m - y; val fz = c[2] * m - z
        for (k in 0..2) {
            var v = 0f
            for (i in 0..7) { val a = i and 1; val b = i shr 1 and 1; val d = i shr 2; v += values[(((z + d) * side + y + b) * side + x + a) * 3 + k] * (if (a == 1) fx else 1 - fx) * (if (b == 1) fy else 1 - fy) * (if (d == 1) fz else 1 - fz) }
            c[k] += (v - c[k]) * much
        }
    }
}

/** Our 50 Looks as colour tables, made by `scripts/looks.py`. The order is the file's, and the same as [LookBook.Names]. */
class Looks(file: ByteArray) {
    private val all = ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
    private val tables = arrayOfNulls<Cube>(Names.size)
    init { require(all.remaining() == Each * Names.size) { "not our Looks" } }
    fun table(name: String?): Cube? = Names.indexOf(name).takeIf { it >= 0 }?.let { i ->
        tables[i] ?: Cube(Side, FloatArray(Each) { (all.get(i * Each + it).toInt() and 0xFFFF) / 65535f }).also { tables[i] = it }
    }

    companion object {
        const val Side = 17
        private const val Each = Side * Side * Side * 3
        val Names get() = LookBook.Names
    }
}

/** What the user chose for a photo. [auto] and [strength] go from 0 to 1. */
data class Edit(val on: Boolean = true, val auto: Float = 1f, val look: String? = null, val strength: Float = .6f,
    /** The user's own light and colour for the whole photo, and for parts of it. */
    val grade: Grade? = null, val areas: List<Area> = emptyList(),
)

/** How much of each step a photo gets, decided from the photo itself. */
class Recipe internal constructor(
    /** Measured grain, in steps of 255. */
    val grain: Float,
    /** 0 to 1. */
    val noise: Float,
    /** In stops. */
    val exposure: Float,
    /** 0 to 1: dark parts lifted, bright parts held back. */
    val shadows: Float, val highlights: Float,
    /** What red and blue are multiplied with. */
    val red: Float, val blue: Float,
    /** Share cut off below, where a photo has no real black. */
    val black: Float,
    val contrast: Float, val colour: Float, val sharpen: Float,
    internal val base: Base,
    /** It was cleaned before, all scales of grain at once. Then nothing is softened here, and only what stands well out of the last grain is an edge. */
    private val clean: Boolean = false,
    /** Fireworks: nothing may be softened, sharpened or lifted. */
    private val sparks: Boolean = false,
) {
    /** The same decisions for the same photo in another size, where grain and edges are not the same. */
    fun with(grain: Float, crisp: Float, clean: Boolean = false, strain: Float = 0f) = if (sparks) this else Finish.noise(grain).let { n -> Recipe(grain, if (clean) 0f else n, exposure, shadows, highlights, red, blue, black, contrast, colour, Finish.sharpen(crisp, n) * Finish.calm(strain), base, clean) }

    /** How much edges are sharpened, and which differences are too small to be edges. */
    fun edges(edit: Edit) = Edges(sharpen * edit.auto.coerceIn(0f, 1f), maxOf(grain, .6f) / 255f * if (clean) 2f else 1.1f - .6f * noise * edit.auto.coerceIn(0f, 1f))

    /** Every step that really changes the photo, in the order it is done, in plain words. */
    fun told(edit: Edit): List<Pair<String, String>> = if (!edit.on) emptyList() else buildList {
        val k = edit.auto
        fun part(name: String, v: Float) { val n = (v * k * 100).toInt(); if (n >= 1) add(name to "$n%") }
        part("Less grain", noise)
        (exposure * k).let { if (abs(it) >= .05f) add("Brightness" to (if (it > 0) "+" else "−") + "%.1f EV".format(java.util.Locale.ROOT, abs(it))) }
        part("Shadows lifted", shadows)
        part("Bright parts held back", highlights)
        val shift = ((red / blue - 1) * 100 * k)
        if (abs(shift) >= 1) add((if (shift > 0) "Warmer" else "Cooler") to "${abs(shift).toInt()}%")
        part("Contrast", contrast + black)
        part("Colour", colour)
        edit.areas.filter { it.works }.forEach { a -> a.grade.told().forEach { (n, v) -> add("${a.kind.title}, ${n.lowercase()}" to v) } }
        edit.grade?.told()?.let(::addAll)
        if (edit.look != null && edit.strength > 0) add("Look, ${edit.look}" to "${(edit.strength * 100).toInt()}%")
        part("Sharper", sharpen)
    }
}

class Edges(val sharp: Float, val core: Float)

/** A small, soft copy of the light in a photo that keeps its edges: value = a x light + b. No halos come from it. */
internal class Base(val w: Int, val h: Int, val a: FloatArray, val b: FloatArray)

/** Finishes photos on the phone: noise, light, colour, the Look, and sharpening last. */
object Finish {
    private const val R = 77 / 256f; private const val G = 150 / 256f; private const val B = 29 / 256f
    private fun linear(v: Float) = if (v <= .04045f) v / 12.92f else ((v + .055f) / 1.055f).pow(2.4f)

    /** Grain, and how crisp the edges are already: many phones sharpen by themselves. */
    fun texture(p: Pixels): Pair<Float, Float> {
        val n = 16; val side = 24
        val found = Array(n * n) { FloatArray(3) }
        parallel(n) { j ->
            val rows = IntArray(side * p.width)
            val top = ((j + .5f) / n * p.height).toInt().coerceIn(0, max(0, p.height - side))
            if (p.height < side || p.width < side) return@parallel
            p.read(top, side, rows)
            for (i in 0 until n) {
                val left = ((i + .5f) / n * p.width).toInt().coerceIn(0, p.width - side)
                val y = FloatArray(side * side) { k -> luma(rows[k / side * p.width + left + k % side]).toFloat() }
                var s = 0f; var lo = 255f; var hi = 0f; var mean = 0f
                for (v in y) { lo = min(lo, v); hi = max(hi, v); mean += v }
                mean /= y.size
                for (b in 1 until side - 1) for (a in 1 until side - 1) {
                    val k = b * side + a
                    s += abs(y[k - side - 1] - 2 * y[k - side] + y[k - side + 1] - 2 * y[k - 1] + 4 * y[k] - 2 * y[k + 1] + y[k + side - 1] - 2 * y[k + side] + y[k + side + 1])
                }
                s /= (side - 2) * (side - 2)
                found[j * n + i] = floatArrayOf(s * .209f, s / (hi - lo + 12), mean)
            }
        }
        // Black and white areas have their grain cut off.
        val fair = found.filter { it[2] in 12f..243f }.ifEmpty { return 0f to 0f }
        return fair.map { it[0] }.sorted()[fair.size / 5] to fair.map { it[1] }.sorted()[fair.size * 4 / 5]
    }

    /**
     * Looks at a photo and decides. [small] is a copy of about 400 pixels, [grain] and [crisp] come from [texture] of the photo in
     * the size it is finished in. [faces] is how bright each face is, 0 to 1. [left] is the grain that cleaning could not take out: lifting
     * dark parts would bring it up again.
     */
    fun study(small: Pixels, grain: Float, crisp: Float, faces: List<Float> = emptyList(), left: Float = 0f, strain: Float = 0f): Recipe {
        val w = small.width; val h = small.height; val n = w * h
        val all = IntArray(n).also { small.read(0, h, it) }
        val y = FloatArray(n) { luma(all[it]) / 255f }
        val sorted = y.sortedArray()
        fun at(share: Float) = sorted[((n - 1) * share).toInt()]
        val p1 = at(.01f); val p5 = at(.05f); val mid = at(.5f); val p95 = at(.95f); val p99 = at(.99f)
        val dark = y.count { it < .18f } / n.toFloat(); val bright = y.count { it > .88f } / n.toFloat(); val white = y.count { it > .985f } / n.toFloat()
        // Lamps in the dark. Night should stay night.
        val night = mid < .2f && dark > .5f
        val people = faces.isNotEmpty()
        val face = if (people) faces.average().toFloat() else 0f
        // A face much darker than what is around it stands against the light. A dark face in a dark picture does not.
        val against = people && face < .28f && mid > face * 2.2f

        val off = log2(linear(.45f) / linear(mid.coerceIn(.02f, .98f)))
        var ev = if (off > .35f) (off - .35f) * .5f else if (off < -.7f) (off + .7f) * .4f else 0f
        ev = if (night) ev.coerceIn(0f, .3f) else ev.coerceIn(-.4f, .75f)
        // Never at the price of what is bright already.
        if (ev > 0) ev = min(ev, .15f + max(0f, 1.02f - p95) * 2.6f)
        // Faces decide where they are: lit ones are not washed out, and a pale wall behind them does not darken them.
        if (people) ev = if (ev > 0) min(ev, max(0f, (.62f - face) * 2f)) else if (face > .72f) max(ev, -.25f) else 0f

        // Lifting the dark lifts its grain too, even what was cleaned. So only as far as the photos taken together can carry.
        val room = if (strain <= Carries) 1f else (Carries / strain).coerceAtLeast(.3f)
        if (ev > 0) ev *= room
        val shadows = room * if (night) .18f else if (against) .6f else (dark * 1.5f - .08f).coerceIn(0f, .55f) * (1 - .5f * noise(left))
        val highlights = ((bright - white * .6f) * 2.2f).coerceIn(0f, .6f)
        val black = if (night) 0f else ((p1 - .035f) * .8f).coerceIn(0f, .07f)
        val spread = p95 - p5
        val contrast = if (night) .05f else ((.86f - spread) * .55f + .05f).coerceIn(.04f, if (people) .15f else .22f)

        // White is judged on what is nearly grey. Warm light is part of an evening and mostly stays.
        var r = 0f; var g = 0f; var b = 0f; var near = 0; var vivid = 0f; var seen = 0
        for (i in 0 until n) {
            val c = all[i]; val cr = (c shr 16 and 255) / 255f; val cg = (c shr 8 and 255) / 255f; val cb = (c and 255) / 255f
            val hi = max(cr, max(cg, cb)); val lo = min(cr, min(cg, cb))
            if (hi < .12f) continue
            val sat = (hi - lo) / hi
            seen++; vivid += sat
            if (sat < .2f && y[i] in .25f.. .93f) { r += cr; g += cg; b += cb; near++ }
        }
        vivid = if (seen > 0) vivid / seen else 0f
        var red = 1f; var blue = 1f
        if (near > n * .04f && !night) {
            val k = if (r > b) .28f else .5f
            red = (g / r).pow(k).coerceIn(.95f, 1.05f); blue = (g / b).pow(k).coerceIn(.95f, 1.05f)
        }
        val grey = vivid < .03f
        val colour = if (grey) 0f else ((.42f - vivid) * .55f + .05f).coerceIn(.03f, .2f) * (if (people) .65f else 1f)
        val noise = noise(grain)
        return Recipe(grain, noise, ev, shadows, highlights, red, blue, black, contrast, colour, sharpen(crisp, noise), base(y, w, h))
    }

    /** For fireworks: the sky black, the colours strong, and every spark as it was. */
    fun sparks(small: Pixels): Recipe {
        val all = IntArray(small.width * small.height).also { small.read(0, small.height, it) }
        val sky = FloatArray(all.size) { luma(all[it]) / 255f }.apply { sort() }[all.size / 2]
        return Recipe(0f, 0f, 0f, 0f, 0f, 1f, 1f, (sky * 1.1f).coerceIn(.01f, .09f), .06f, .16f, 0f, study(small, 0f, 0f).base, clean = true, sparks = true)
    }

    /** Grain of one photo by the root of how many were merged, in steps of 255, that may be brightened as much as the scene asks for. */
    private const val Carries = .9f
    /** Where much grain was cleaned away, its last traces must not be drawn as edges. */
    internal fun calm(strain: Float) = (1 - (strain - Carries) / 2.5f).coerceIn(.3f, 1f)
    internal fun noise(grain: Float) = ((grain - 1.3f) / 4.5f).coerceIn(0f, 1f)
    internal fun sharpen(crisp: Float, noise: Float) = (.62f * (1 - (crisp - .16f) / .3f).coerceIn(.15f, 1f) * (1 - noise * .8f)).coerceIn(0f, .62f)

    /** Guided filter by the light itself (He, Sun and Tang), on the small copy. */
    private fun base(y: FloatArray, w: Int, h: Int): Base {
        val r = max(w, h) / 22
        val mean = blur(y, w, h, r)
        val square = blur(FloatArray(y.size) { y[it] * y[it] }, w, h, r)
        val a = FloatArray(y.size); val b = FloatArray(y.size)
        for (i in y.indices) { val v = square[i] - mean[i] * mean[i]; a[i] = v / (v + .012f); b[i] = mean[i] * (1 - a[i]) }
        return Base(w, h, blur(a, w, h, r), blur(b, w, h, r))
    }

    private fun blur(v: FloatArray, w: Int, h: Int, r: Int): FloatArray {
        val t = FloatArray(v.size); val out = FloatArray(v.size)
        for (y in 0 until h) {
            var s = 0.0; var n = 0; val o = y * w
            for (x in 0 until min(r, w)) { s += v[o + x]; n++ }
            for (x in 0 until w) { if (x + r < w) { s += v[o + x + r]; n++ }; if (x - r - 1 >= 0) { s -= v[o + x - r - 1]; n-- }; t[o + x] = (s / n).toFloat() }
        }
        for (x in 0 until w) {
            var s = 0.0; var n = 0
            for (y in 0 until min(r, h)) { s += t[y * w + x]; n++ }
            for (y in 0 until h) { if (y + r < h) { s += t[(y + r) * w + x]; n++ }; if (y - r - 1 >= 0) { s -= t[(y - r - 1) * w + x]; n-- }; out[y * w + x] = (s / n).toFloat() }
        }
        return out
    }

    private const val Steps = 1024

    /** Brightness, black and contrast in one curve. Black stays black and white stays white. */
    private fun curve(r: Recipe, k: Float): FloatArray {
        val p = 2f.pow(r.exposure * k / 2.2f)
        val black = r.black * k; val c = r.contrast * k
        return FloatArray(Steps + 2) { i ->
            var v = (i.toFloat() / Steps).coerceAtMost(1f)
            v = max(0f, (v - black) / (1 - black))
            v = if (p >= 1) 1 - (1 - v).pow(p) else v * p + (1 - p) * v * v * v
            v += c * 4 * v * (1 - v) * (v - .45f)
            v.coerceIn(0f, 1f)
        }
    }

    private const val Margin = 8

    /** Finishes [p] in place: everything up to the Look, then the Look and the edges. */
    fun apply(p: Pixels, r: Recipe, edit: Edit, look: Cube?) {
        if (!edit.on) return
        before(p, r, edit)
        areas(p, edit.areas)
        val (cube, much) = tone(edit, look)
        look(p, cube, much, r.edges(edit))
    }

    /** The grade and the Look as one table, and how much of it. */
    fun tone(edit: Edit, look: Cube?): Pair<Cube?, Float> {
        val grade = edit.grade?.takeIf { !it.none } ?: return look to edit.strength
        return grade.cube(look, edit.strength) to 1f
    }

    /** Parts of the photo with a grade of their own, in place. */
    fun areas(p: Pixels, areas: List<Area>, alive: () -> Boolean = { true }) {
        val w = p.width; val h = p.height
        for (a in areas) if (a.works) {
            val mask = a.mask(w, h); val cube = a.grade.cube()
            inStrips(p, 128, 0, alive) { top, rows, _, src ->
                val c = FloatArray(3)
                for (j in 0 until rows) {
                    val v = ((top + j + .5f) / h * mask.h - .5f).coerceIn(0f, mask.h - 1f); val v0 = v.toInt(); val v1 = min(v0 + 1, mask.h - 1); val fv = v - v0
                    for (x in 0 until w) {
                        val u = ((x + .5f) / w * mask.w - .5f).coerceIn(0f, mask.w - 1f); val u0 = u.toInt(); val u1 = min(u0 + 1, mask.w - 1); val fu = u - u0
                        val much = (mask.v[v0 * mask.w + u0] * (1 - fu) + mask.v[v0 * mask.w + u1] * fu) * (1 - fv) + (mask.v[v1 * mask.w + u0] * (1 - fu) + mask.v[v1 * mask.w + u1] * fu) * fv
                        if (much < .002f) continue
                        val i = j * w + x; val s = src[i]
                        c[0] = (s shr 16 and 255) / 255f; c[1] = (s shr 8 and 255) / 255f; c[2] = (s and 255) / 255f
                        cube.through(c, much)
                        src[i] = colour(c[0], c[1], c[2], dither(x, top + j, 0x2f3b1d))
                    }
                }
                src
            }
        }
    }

    /** Noise, light and colour. The result does not depend on the Look, so it is kept while Looks are tried. */
    fun before(p: Pixels, r: Recipe, edit: Edit, alive: () -> Boolean = { true }) {
        val k = edit.auto.coerceIn(0f, 1f)
        val curve = curve(r, k)
        val w = p.width; val h = p.height
        val red = 1 + (r.red - 1) * k; val blue = 1 + (r.blue - 1) * k
        val lift = r.shadows * k * 1.9f; val hold = r.highlights * k * 1.2f; val vivid = r.colour * k
        val noise = r.noise * k
        val base = r.base
        inStrips(p, 128, Margin, alive) { top, rows, from, src ->
            val n = src.size; val tall = n / w
            val cr = FloatArray(n); val cg = FloatArray(n); val cb = FloatArray(n)
            for (i in 0 until n) { val c = src[i]; cr[i] = (c shr 16 and 255) / 255f; cg[i] = (c shr 8 and 255) / 255f; cb[i] = (c and 255) / 255f }
            if (noise > 0) quiet(cr, cg, cb, w, tall, r.grain / 255f, noise)
            for (j in 0 until tall) {
                val v = ((from + j + .5f) / h * base.h - .5f).coerceIn(0f, base.h - 1f); val v0 = v.toInt(); val v1 = min(v0 + 1, base.h - 1); val fv = v - v0
                for (x in 0 until w) {
                    val i = j * w + x
                    var a = cr[i] * red; var b = cg[i]; var c = cb[i] * blue
                    val y = R * a + G * b + B * c
                    if (y > .002f) {
                        val u = ((x + .5f) / w * base.w - .5f).coerceIn(0f, base.w - 1f); val u0 = u.toInt(); val u1 = min(u0 + 1, base.w - 1); val fu = u - u0
                        val q = v0 * base.w; val s = v1 * base.w
                        val ka = (base.a[q + u0] * (1 - fu) + base.a[q + u1] * fu) * (1 - fv) + (base.a[s + u0] * (1 - fu) + base.a[s + u1] * fu) * fv
                        val kb = (base.b[q + u0] * (1 - fu) + base.b[q + u1] * fu) * (1 - fv) + (base.b[s + u0] * (1 - fu) + base.b[s + u1] * fu) * fv
                        val l = (ka * y + kb).coerceIn(.02f, 1f)
                        val d = 1 - l; val e = max(0f, l - .6f)
                        val gain = 1 + lift * d * d * d - hold * e * e * (1.15f - l) / (.55f * l)
                        val f = (y * gain).coerceIn(0f, 1f) * Steps; val f0 = f.toInt(); val ft = f - f0
                        val to = curve[f0] * (1 - ft) + curve[f0 + 1] * ft
                        val m = to / y
                        a *= m; b *= m; c *= m
                        if (vivid > 0) {
                            val hi = max(a, max(b, c)); val lo = min(a, min(b, c))
                            if (hi > lo) {
                                // Dull colours gain most, strong ones little, and skin the least.
                                val tone = (a - b) / (hi - lo)
                                val skin = if (a >= b && b >= c && tone > .15f && tone < .85f) .35f else 1f
                                val g = 1 + vivid * (1 - (hi - lo) / hi) * skin * 1.4f
                                a = to + (a - to) * g; b = to + (b - to) * g; c = to + (c - to) * g
                            }
                        }
                        val hi = max(a, max(b, c))
                        if (hi > 1) { val t = if (hi - to > 1e-4f) ((1 - to) / (hi - to)).coerceIn(0f, 1f) else 0f; a = to + (a - to) * t; b = to + (b - to) * t; c = to + (c - to) * t }
                    }
                    cr[i] = a.coerceIn(0f, 1f); cg[i] = b.coerceIn(0f, 1f); cb[i] = c.coerceIn(0f, 1f)
                }
            }
            val out = IntArray(rows * w)
            val skip = top - from
            for (j in 0 until rows) for (x in 0 until w) { val i = (j + skip) * w + x; out[j * w + x] = colour(cr[i], cg[i], cb[i], dither(x, top + j, 0x5bd1e995)) }
            out
        }
    }

    /** The Look, and crisp edges last. `assets/look.frag` does the same on the graphics chip: change both or none. */
    fun look(p: Pixels, look: Cube?, strength: Float, edges: Edges, alive: () -> Boolean = { true }) {
        val much = if (look == null) 0f else strength.coerceIn(0f, 1f)
        val w = p.width
        if (much <= 0 && edges.sharp <= .01f) return
        inStrips(p, 128, 2, alive) { top, rows, from, src ->
            val n = src.size; val tall = n / w
            val cr = FloatArray(n); val cg = FloatArray(n); val cb = FloatArray(n)
            for (i in 0 until n) { val c = src[i]; cr[i] = (c shr 16 and 255) / 255f; cg[i] = (c shr 8 and 255) / 255f; cb[i] = (c and 255) / 255f }
            if (look != null && much > 0) through(look, much, cr, cg, cb)
            val out = IntArray(rows * w)
            val skip = top - from
            val y = if (edges.sharp > .01f) FloatArray(n) { R * cr[it] + G * cg[it] + B * cb[it] } else null
            for (j in 0 until rows) for (x in 0 until w) {
                val i = (j + skip) * w + x
                val more = if (y == null) 0f else crisper(y, i, x, j + skip, w, tall, edges.sharp, edges.core)
                out[j * w + x] = colour(cr[i] + more, cg[i] + more, cb[i] + more, dither(x, top + j, 0))
            }
            out
        }
    }

    /** A trace of grain smaller than one step keeps smooth skies from showing bands. It depends on the place only, so every way to draw a photo gives the same. */
    private fun dither(x: Int, y: Int, salt: Int): Float {
        var h = x * 374761393 + y * 668265263 + salt
        h = (h xor (h ushr 13)) * 1274126177
        h = h xor (h ushr 16)
        return .5f + ((h and 1023) - (h ushr 10 and 1023)) / 1023f * .5f
    }

    private fun colour(r: Float, g: Float, b: Float, d: Float) =
        -0x1000000 or ((r * 255 + d).toInt().coerceIn(0, 255) shl 16) or ((g * 255 + d).toInt().coerceIn(0, 255) shl 8) or (b * 255 + d).toInt().coerceIn(0, 255)

    /** What to add for a crisper edge. Never past the brightest and darkest neighbour by more than a hair, so no halo appears. */
    private fun crisper(y: FloatArray, i: Int, x: Int, j: Int, w: Int, h: Int, much: Float, core: Float): Float {
        if (x < 2 || j < 2 || x >= w - 2 || j >= h - 2) return 0f
        val u = i - w; val d = i + w
        val edge = y[u - 1] + y[u + 1] + y[d - 1] + y[d + 1]; val side = y[u] + y[d] + y[i - 1] + y[i + 1]
        val far = y[i - 2] + y[i + 2] + y[i - 2 * w] + y[i + 2 * w]
        val v = y[i]
        val soft = (4 * v + 2 * side + edge + .5f * far) / 18
        var more = v - soft
        more = if (more > core) more - core else if (more < -core) more + core else return 0f
        val hi = max(max(max(y[u], y[d]), max(y[i - 1], y[i + 1])), max(max(y[u - 1], y[u + 1]), max(y[d - 1], y[d + 1])))
        val lo = min(min(min(y[u], y[d]), min(y[i - 1], y[i + 1])), min(min(y[u - 1], y[u + 1]), min(y[d - 1], y[d + 1])))
        val to = (v + more * much * 2.4f).coerceIn(min(v, lo) - .012f, max(v, hi) + .012f)
        return to - v
    }

    /** Grain in the light is softened among like neighbours. Coloured blotches are larger, so colour is looked at more widely. */
    private fun quiet(r: FloatArray, g: FloatArray, b: FloatArray, w: Int, h: Int, grain: Float, much: Float) {
        val n = r.size
        val y = FloatArray(n) { R * r[it] + G * g[it] + B * b[it] }
        val u = FloatArray(n) { r[it] - y[it] }; val v = FloatArray(n) { b[it] - y[it] }
        val wide = 1 / (2 * (grain * 2.2f) * (grain * 2.2f)); val tint = 1 / (2 * (grain * 3f + .02f) * (grain * 3f + .02f))
        val keep = 1 - (.45f + .45f * much)
        for (j in 0 until h) for (x in 0 until w) {
            val i = j * w + x
            val c = y[i]; val cu = u[i]; val cv = v[i]
            var s = 0f; var t = 0f
            for (dj in -2..2) {
                val jj = j + dj; if (jj < 0 || jj >= h) continue
                for (dx in -2..2) {
                    val xx = x + dx; if (xx < 0 || xx >= w) continue
                    val d = y[jj * w + xx] - c; val q = d * d * wide
                    // Close to exp(-q), and much faster.
                    val k = 1 / (1 + q + q * q * .5f + q * q * q * .167f) / (1 + (dj * dj + dx * dx) * .18f)
                    s += k; t += k * y[jj * w + xx]
                }
            }
            val light = t / s + (c - t / s) * keep
            var su = 0f; var sv = 0f; var sw = 0f
            var dj = -6
            while (dj <= 6) {
                val jj = j + dj
                if (jj in 0 until h) {
                    var dx = -6
                    while (dx <= 6) {
                        val xx = x + dx
                        if (xx in 0 until w) {
                            val m = jj * w + xx
                            val dy = y[m] - c; val du = u[m] - cu; val dv = v[m] - cv
                            val q = dy * dy * wide * .35f + (du * du + dv * dv) * tint
                            val k = 1 / (1 + q + q * q * .5f + q * q * q * .167f)
                            sw += k; su += k * u[m]; sv += k * v[m]
                        }
                        dx += 3
                    }
                }
                dj += 3
            }
            val nu = cu + (su / sw - cu) * (.5f + .5f * much); val nv = cv + (sv / sw - cv) * (.5f + .5f * much)
            r[i] = light + nu; b[i] = light + nv
            g[i] = (light - R * r[i] - B * b[i]) / G
        }
        for (i in 0 until n) { r[i] = r[i].coerceIn(0f, 1f); g[i] = g[i].coerceIn(0f, 1f); b[i] = b[i].coerceIn(0f, 1f) }
    }

    /** The Look: every colour is found between eight of the table's. */
    private fun through(cube: Cube, much: Float, r: FloatArray, g: FloatArray, b: FloatArray) {
        val t = cube.values; val m = cube.side - 1; val sy = cube.side * 3; val sz = cube.side * sy
        for (i in r.indices) {
            val x = r[i] * m; val y = g[i] * m; val z = b[i] * m
            val x0 = min(x.toInt(), m - 1); val y0 = min(y.toInt(), m - 1); val z0 = min(z.toInt(), m - 1)
            val fx = x - x0; val fy = y - y0; val fz = z - z0
            val o = z0 * sz + y0 * sy + x0 * 3
            val a = (1 - fy) * (1 - fz); val c = fy * (1 - fz); val d = (1 - fy) * fz; val e = fy * fz
            var k = 0
            var nr = 0f; var ng = 0f; var nb = 0f
            while (k < 3) {
                val p = o + k
                val v = (t[p] * (1 - fx) + t[p + 3] * fx) * a + (t[p + sy] * (1 - fx) + t[p + sy + 3] * fx) * c + (t[p + sz] * (1 - fx) + t[p + sz + 3] * fx) * d + (t[p + sz + sy] * (1 - fx) + t[p + sz + sy + 3] * fx) * e
                if (k == 0) nr = v else if (k == 1) ng = v else nb = v
                k++
            }
            r[i] += (nr - r[i]) * much; g[i] += (ng - g[i]) * much; b[i] += (nb - b[i]) * much
        }
    }
}
