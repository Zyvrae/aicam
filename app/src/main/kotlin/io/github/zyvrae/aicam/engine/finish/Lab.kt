package io.github.zyvrae.aicam.engine.finish

import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/** One more photo of the same moment. [stops] is how much more light it got on purpose. Opened only while it is used. */
class Extra(val stops: Float, val use: ((Pixels) -> Unit) -> Unit)

/** What was done to a photo: photos in it, photos left out, its grain before and after, and [told], what each step did to it, for the phone report. */
class Done(val merged: Int, val left: Int, val before: Float, val after: Float, val bright: Boolean, val cleaned: Boolean, val told: String)

/** From several photos of one moment to one clean one, in place. Everything here happens before light, colour and sharpening. */
object Lab {
    /**
     * Every step has to earn its place in each photo: what is not clearly better than the first one is taken back. [again] writes
     * the first photo into a picture once more, for that. [spent] is told how long each step took, in milliseconds.
     */
    fun develop(base: Pixels, more: List<Extra>, enlarged: Float, alive: () -> Boolean = { true }, spent: (String, Long) -> Unit = { _, _ -> }, again: ((Pixels) -> Unit)? = null) =
        develop(base, more, enlarged, alive, spent, again, true, Clean.Light.Everywhere, null)

    private fun develop(base: Pixels, more: List<Extra>, enlarged: Float, alive: () -> Boolean, spent: (String, Long) -> Unit, again: ((Pixels) -> Unit)?, merges: Boolean, light: Clean.Light, known: Grain?): Done {
        fun <T> timed(name: String, work: () -> T): T { val t = System.nanoTime(); return work().also { spent(name, (System.nanoTime() - t) / 1_000_000) } }
        val before = Grain.guess(base)
        val proof = Proof(base)
        val merge = Merge(base)
        val same = more.filter { it.stops >= 0 }.sortedBy { it.stops }
        // Photos with the same light first: they tell how strong the grain is. A photo without grain has nothing to win.
        val worth = merges && before.total >= Little
        if (worth) timed("merge") { for (e in same) { if (!alive()) break; e.use { merge.add(it, e.stops) } } }
        // Two photos tell the grain far better than one, even if the second one is not used.
        val grain = merge.grain ?: known ?: before.times(Alone + .35f * ((before.total - 2.5f) / 2.5f).coerceIn(0f, 1f))
        val merged = proof.of(base, grain, merge::depth)
        // Grain hides in texture and is hard to tell from it, so a little less texture is only believed where little grain went.
        if (merge.used > 1 && merged.sure && again != null && alive() && (merged.detail < .94f || merged.grain > .98f || merged.texture < if (merged.grain < .7f) .78f else .88f)) {
            again(base)
            return develop(base, more, enlarged, alive, spent, again, false, light, merge.grain).let { Done(it.merged, same.size, it.before, it.after, it.bright, it.cleaned, "merge skipped $merged, ${it.told}") }
        }
        // Cleaned before the bright parts come in, as those have a grain of their own.
        val share = sqrt(1 / merge.depth() + .03f)
        val dirty = max(if (light != Clean.Light.Nowhere) grain.total else 0f, grain.colour) * share >= if (light != Clean.Light.Nowhere || merge.used > 1) Visible else Visible * 4f
        var told = if (merge.used > 1) "merge $merged" else "one photo"
        if (dirty && alive()) {
            timed("clean") { Clean.run(base, grain, merge::depth, enlarged, alive, light) }
            val clean = proof.of(base, grain, merge::depth, merged)
            told += when (light) { Clean.Light.Everywhere -> ", clean $clean"; Clean.Light.Flat -> ", flat places $clean"; else -> ", colour only" }
            // Taking out a little grain is not worth any detail. One photo alone cannot tell a flat place from a faint pattern. Then only flat places are cleaned, or only specks of colour go, which hold none.
            val little = clean.grain > merged.grain * .85f && (clean.detail < merged.detail - .015f || clean.texture < merged.texture - .04f)
            if (light != Clean.Light.Nowhere && merged.sure && again != null && alive() && (little || clean.detail < merged.detail - .05f || clean.texture < merged.texture - if (light == Clean.Light.Flat) .05f else if (clean.grain < merged.grain * .5f) .22f else .12f)) {
                again(base)
                return develop(base, more, enlarged, alive, spent, again, merges, if (light == Clean.Light.Everywhere && merge.used > 1) Clean.Light.Flat else Clean.Light.Nowhere, known ?: merge.grain).let { Done(it.merged, it.left, it.before, it.after, it.bright, it.cleaned, "$told skipped, ${it.told}") }
            }
        }
        var bright = false
        for (e in more.filter { it.stops < 0 }) { if (!alive()) break; e.use { if (brights(base, it, e.stops)) bright = true } }
        // Between two photos grain is measured, in one it is only told from calm places. Fine sand has none, so what is left is at most what is left after merging.
        val was = merge.grain?.total ?: before.total
        return Done(merge.used + if (bright) 1 else 0, merge.left, was, min(Grain.guess(base).total, was * share), bright, dirty, told)
    }

    /** Less grain than this nobody sees, in steps of 255: in one photo, and after merging. */
    private const val Little = 1f
    private const val Visible = .7f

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
}
