package io.github.zyvrae.aicam.engine.finish

import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/** One more photo of the same moment. [stops] is how much more light it got on purpose. Opened only while it is used. */
class Extra(val stops: Float, val use: ((Pixels) -> Unit) -> Unit)

/** What was done to a photo: photos in it, photos left out, its grain before and after, and which size holds all it shows. */
class Done(val merged: Int, val left: Int, val before: Float, val after: Float, val size: Float, val bright: Boolean, /** Grain of one photo by scale, and its brightness-independent middle. */ val single: FloatArray)

/** From several photos of one moment to one clean one, in place. Everything here happens before light, colour and sharpening. */
object Lab {
    fun develop(base: Pixels, more: List<Extra>, enlarged: Float, alive: () -> Boolean = { true }): Done {
        val before = Grain.guess(base)
        val merge = Merge(base)
        // Photos with the same light first: they tell how strong the grain is.
        for (e in more.filter { it.stops >= 0 }.sortedBy { it.stops }) { if (!alive()) break; e.use { merge.add(it, e.stops) } }
        val grain = merge.grain ?: before.times(Alone + .35f * ((before.total - 2.5f) / 2.5f).coerceIn(0f, 1f))
        // Cleaned before the bright parts come in, as those have a grain of their own.
        Clean.run(base, grain, merge::depth, enlarged, alive)
        var bright = false; var lost = 0
        for (e in more.filter { it.stops < 0 }) { if (!alive()) break; e.use { if (brights(base, it, e.stops)) bright = true else lost++ } }
        // Between two photos grain is measured, in one it is only told from calm places. Fine sand has none, so what is left is at most what is left after merging.
        val was = merge.grain?.total ?: before.total
        val rest = Grain.guess(base)
        val now = min(rest.total, was * sqrt(1 / merge.depth() + .03f))
        return Done(merge.used + if (bright) 1 else 0, merge.left, was, now, holds(base, min(rest.fine, grain.fine)), bright, FloatArray(grain.y.size) { s -> grain.y[s].sorted()[Merge.Bins / 2] })
    }

    /** A single photo tells its grain only roughly, and grass must not be taken for it. Where it is strong there is no doubt. */
    private const val Alone = .75f

    private val light = FloatArray(256) { v -> val x = v / 255f; if (x <= .04045f) x / 12.92f else ((x + .055f) / 1.055f).pow(2.4f) }
    private fun back(v: Float) = (if (v <= .0031308f) v * 12.92f else 1.055f * v.pow(1 / 2.4f) - .055f) * 255

    /**
     * Brings back what is white in [base] from a photo that got less light. Only where the two agree, so nothing that moved
     * appears twice, and only if there is something to bring back. The rest of the photo stays as it is.
     */
    internal fun brights(base: Pixels, short: Pixels, stops: Float): Boolean {
        val w = base.width; val h = base.height
        val a = Grey.of(base, 2); val b = Grey.of(short, 2)
        val k = 2f.pow(-stops / 2.2f); for (i in b.v.indices) b.v[i] = min(b.v[i] * k, 255f)
        val field = Merge.Field(a, b, 2)
        // How much brighter, colour by colour, measured where neither is white.
        val rows = (h / 16).coerceIn(1, 200)
        val found = arrayOfNulls<Array<ArrayList<Float>>>(rows); val whites = IntArray(rows); val most = Array(rows) { ArrayList<Float>() }
        val guess = 2f.pow(-stops)
        parallel(rows) { r ->
            val y = ((r + .5f) / rows * (h - 4)).toInt().coerceAtLeast(0); val n = min(4, h - y)
            val own = IntArray(n * w).also { base.read(y, n, it) }; val far = field.fetch(short, y, y + n)
            val list = Array(3) { ArrayList<Float>() }
            for (x in 0 until w - 4 step 7) {
                for (c in 0..2) {
                    val s = 16 - 8 * c; var p = 0f; var q = 0f; var top = 0
                    for (j in 0 until n) for (i in x until x + 4) { val v = own[j * w + i] shr s and 255; top = max(top, v); p += light[v]; q += light[far[j * w + i] shr s and 255] }
                    p /= n * 4; q /= n * 4
                    if (top < 238 && p > .12f && q > .004f) list[c] += p / q
                    if (c == 1 && p > .955f) { whites[r]++; most[r] += q }
                }
            }
            found[r] = list
        }
        val gain = FloatArray(3) { c -> found.flatMap { it!![c] }.sorted().let { l -> if (l.size < 60) return false; l[l.size / 2] } }
        // The camera did not do what it was asked to, or this is another scene.
        if (gain.any { it < guess * .4f || it > guess * 2.5f || it < 1.3f }) return false
        if (whites.sum() < rows * (w / 7) * .004f) return false
        val peak = most.flatMap { it }.sorted().let { l -> l[(l.size * .97f).toInt().coerceAtMost(l.size - 1)] } * gain[1]
        if (peak < 1.12f) return false
        // Above the knee the light is bent, softly, so that [peak] just reaches white.
        val knee = .5f; val room = 1 - knee
        val far = min(peak, 8f)
        // room * (1 - e^(-s (x - knee))) scaled to end at 1 for x = far, and as steep as before at the knee if there is little to hold.
        val s = steep((far - knee) / room)
        fun bend(x: Float) = if (x <= knee) x else knee + room * ((1 - exp(-s * (x - knee) / room)) / (1 - exp(-s * (far - knee) / room))).coerceAtMost(1f)
        inStrips(base, 64, 0) { top, n, _, own ->
            val moved = field.fetch(short, top, top + n)
            val out = IntArray(n * w)
            for (i in out.indices) {
                val p = own[i]; val q = moved[i]
                val pr = p shr 16 and 255; val pg = p shr 8 and 255; val pb = p and 255
                val hi = max(pr, max(pg, pb))
                var r = light[pr]; var g = light[pg]; var c = light[pb]
                val m = ((hi - 222) / 26f).coerceIn(0f, 1f)
                if (m > 0 && q ushr 24 != 0) {
                    val r2 = light[q shr 16 and 255] * gain[0]; val g2 = light[q shr 8 and 255] * gain[1]; val b2 = light[q and 255] * gain[2]
                    // White here must have been at least nearly as bright there. If not, something moved.
                    val fits = ((max(r2, max(g2, b2)) / max(r, max(g, c)) - .72f) / .16f).coerceIn(0f, 1f)
                    val t = m * m * (3 - 2 * m) * fits
                    r += (r2 - r) * t; g += (g2 - g) * t; c += (b2 - c) * t
                }
                val y = max(.2126f * r + .7152f * g + .0722f * c, max(r, max(g, c)) * .8f)
                if (y <= knee) { out[i] = p; continue }
                val f = bend(y) / y
                // Very bright colours turn a little paler, as they do on film.
                r *= f; g *= f; c *= f
                val over = max(r, max(g, c))
                if (over > 1) { val u = (1 - bend(y).coerceAtMost(.995f)) / (over - bend(y).coerceAtMost(.995f)); val z = bend(y).coerceAtMost(.995f); r = z + (r - z) * u; g = z + (g - z) * u; c = z + (c - z) * u }
                out[i] = -0x1000000 or (step(back(r)) shl 16) or (step(back(g)) shl 8) or step(back(c))
            }
            out
        }
        return true
    }

    /** The bend that leaves the knee with the slope 1. */
    private fun steep(x: Float): Float {
        if (x <= 1.02f) return .05f
        var lo = .01f; var hi = 12f
        repeat(24) { val m = (lo + hi) / 2; if (m / (1 - exp(-m * x)) < 1f) lo = m else hi = m }
        return (lo + hi) / 2
    }

    private fun step(v: Float) = (v + .5f).toInt().coerceIn(0, 255)

    /** The smallest size, as a share of this one, that still shows everything the photo really holds. 1 if every pixel counts. [grain]: what is left of it in single pixels, which is nothing to keep. */
    internal fun holds(p: Pixels, grain: Float = 0f): Float {
        val side = 64; if (p.width < side * 4 || p.height < side * 4) return 1f
        val n = 14; val found = arrayOfNulls<ArrayList<Float>>(n)
        parallel(n) { j ->
            val top = (p.height - side) * j / (n - 1); val rows = IntArray(side * p.width).also { p.read(top, side, it) }
            val a = Plane(side * side); val b = Plane(side * side); val line = FloatArray(side + 2); val list = ArrayList<Float>()
            for (i in 0 until n) {
                val left = (p.width - side) * i / (n - 1)
                a.size(side, side); for (y in 0 until side) for (x in 0 until side) a.v[y * side + x] = Grain.bright(rows[y * p.width + left + x])
                half(a, b, line)
                var fine = 0f
                twice(b, side, side, line) { y, r -> for (x in 0 until side) { val d = a.v[y * side + x] - r[x]; fine += d * d } }
                list += sqrt(fine / (side * side))
            }
            found[j] = list
        }
        // What a photo of half the size could not show, where there is most to see. About one step of 255 is what nobody sees.
        val lost = sqrt(max(0f, found.flatMap { it!! }.sorted()[n * n * 19 / 20].let { it * it } - grain * grain))
        val size = if (lost < 1.1f) .5f else if (lost < 1.9f) .71f else 1f
        // Never smaller than a large screen shows.
        return max(size, min(1f, 2400f / max(p.width, p.height)))
    }
}
