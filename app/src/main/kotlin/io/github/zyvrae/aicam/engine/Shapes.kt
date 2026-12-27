package io.github.zyvrae.aicam.engine

import kotlin.math.abs
import kotlin.math.ln

/** Where a photo came from: enough to know the next one like it. */
data class Source(
    /** Which camera and which of its ways of working, such as "back" or "front hdr". */
    val camera: String,
    /** The sizes that were asked for. */
    val setup: String,
    val lens: String,
    /** The sizes that came, in words. */
    val sizes: String,
    /** Long side by short side of the sensor, or null if the phone does not say. */
    val sensor: Float?,
)

/** What is known about the shapes in one photo. */
data class Shape(
    /** How much too wide the photo is, held upright. It is corrected by this. 1 leaves it as it is. */
    val stretch: Float = 1f,
    /** What was measured on this very photo, or null if that was not possible. */
    val measured: Float? = null,
    /** [stretch] comes from an earlier photo with the same lens. */
    val remembered: Boolean = false,
    val sizes: String? = null,
    /** Nobody knows the shape yet: [stretch] is then no answer. This names the camera, setup and lens it waits for. */
    val waits: String? = null,
)

/**
 * Whether photos come out in the right shape, by camera, setup and lens. Everything here was measured on this phone;
 * nothing depends on its maker or model. Something counts as proven once a photo says so very clearly, or two agree. Only that
 * is kept, in [kept] between two starts of the app. What is not proven is never taken for right.
 */
class Shapes(private val kept: () -> String = { "" }, private val keep: (String) -> Unit = {}) {
    private val sure = LinkedHashMap<String, Float>().apply {
        kept().lineSequence().forEach { l -> l.substringAfterLast('=').toFloatOrNull()?.takeIf { it in Stretches }?.let { put(l.substringBeforeLast('='), it) } }
    }

    /** What single photos said that is not enough yet. */
    private val hints = HashMap<String, Float>()

    private fun key(s: Source, upright: Boolean) = "${s.camera}|${s.setup}|${s.lens}|${if (upright) "u" else "s"}"
    private fun liveKey(camera: String, setup: String) = "$camera|$setup|live"

    /** Kept for a phone held upright. Held sideways, wide is tall. */
    private fun turned(v: Float, upright: Boolean) = if (upright) v else Stretches[2 - Stretches.indexOf(v)]

    @Synchronized private fun learn(key: String, v: Float) {
        if (sure[key] == v) return
        sure.remove(key); sure[key] = v
        while (sure.size > 60) sure.remove(sure.keys.first())
        keep(sure.entries.joinToString("\n") { "${it.key}=${it.value}" })
    }

    /** What [s] does to a photo held upright, if that is proven. */
    @Synchronized fun proven(s: Source): Float? = sure[key(s, true)]
    /** The same for what a photo [Shape.waits] for. [upright] is how that photo is held. */
    @Synchronized fun proven(waits: String, upright: Boolean): Float? = sure[waits]?.let { turned(it, upright) }

    /** The live picture's own stretch, measured against the turning of the phone. */
    @Synchronized fun live(camera: String, setup: String): Float? = sure[liveKey(camera, setup)]
    /** What was called right beside a live picture that is itself stretched was not proven after all. */
    @Synchronized fun liveIs(camera: String, setup: String, wide: Float) {
        if (wide != 1f && sure[liveKey(camera, setup)] != wide) { sure.keys.filter { it.startsWith("$camera|$setup|") }.forEach { sure -= it }; hints.clear() }
        learn(liveKey(camera, setup), wide)
    }

    /** [photo] and [seen] are the photo and the live frame of the same moment, both upright. */
    fun judge(photo: LumaGrid?, seen: LumaGrid?, from: Source): Shape {
        val upright = (photo ?: seen)?.let { it.width < it.height } ?: true
        val key = key(from, true)
        val fit = if (photo != null && seen != null && (photo.width < photo.height) == (seen.width < seen.height)) fit(photo, seen) else null
        val own = fit?.let { truth(it, live(from.camera, from.setup)?.let { v -> turned(v, upright) }, from.sensor) }
        if (own != null && counts(key, turned(own.first, upright), fit.clear)) {
            // The photo is right and the live picture is not. That shows here even without a gyroscope.
            own.second?.let { learn(liveKey(from.camera, from.setup), turned(it, upright)) }
            return Shape(own.first, fit.wide * (own.second ?: live(from.camera, from.setup)?.let { turned(it, upright) } ?: 1f), false, from.sizes)
        }
        val before = synchronized(this) { sure[key] }
        return Shape(before?.let { turned(it, upright) } ?: 1f, null, before != null, from.sizes, key.takeIf { before == null })
    }

    /** One very clear photo is enough, or two that say the same. What was proven before needs the same to be overturned. */
    @Synchronized private fun counts(key: String, v: Float, clear: Boolean): Boolean {
        if (sure[key] == v) { hints -= key; return true }
        if (!(clear && sure[key] == null) && hints[key] != v) { hints[key] = v; return false }
        hints -= key
        learn(key, v)
        return true
    }

    /** The photo's own stretch, and that of the live frame if this photo proves it. Null if it is not clear which of the two is wrong. */
    private fun truth(f: Fit, live: Float?, sensor: Float?): Pair<Float, Float?>? {
        val beside = Stretches.minBy { abs(ln(f.wide / it)) }
        if (live != null) return Stretches.firstOrNull { abs(ln(it / (beside * live))) < .02f }?.let { it to null }
        if (beside == 1f) return 1f to null
        // One of them is a 16:9 cut squeezed into 4:3. On a 4:3 sensor that cut shows less than a right picture. On a 16:9 sensor it shows more.
        val less = f.across * f.down
        val cutShowsLess = when { sensor == null -> null; sensor < 1.45f -> true; sensor > 1.65f -> false; else -> null } ?: return null
        return when {
            less < .87f -> if (cutShowsLess) beside to null else 1f to 1 / beside
            less > 1.15f -> if (cutShowsLess) 1f to 1 / beside else beside to null
            else -> null
        }?.let { (p, l) -> p to l?.let { v -> Stretches.minBy { abs(ln(v / it)) } } }
    }

    /**
     * The setup to use out of [setups], best first: one that is proven right. Without one, the first with nothing against it, which
     * then has to be proven. If each is wrong for some lens, the best one, and photos get corrected.
     */
    @Synchronized fun choose(camera: String, setups: List<String>): String =
        setups.firstOrNull { right(camera, it) } ?: setups.firstOrNull { !bad(camera, it) } ?: setups.first()

    @Synchronized fun hopeless(camera: String, setups: List<String>) = setups.isNotEmpty() && setups.all { bad(camera, it) }

    private fun right(camera: String, setup: String) = !bad(camera, setup) && sure.any { (k, v) -> v == 1f && k.startsWith("$camera|$setup|") && !k.endsWith("|live") }
    private fun bad(camera: String, setup: String) = sure.any { (k, v) -> v != 1f && k.startsWith("$camera|$setup|") }

    /** For the phone report. */
    @Synchronized fun lines(): List<String> = sure.map { (k, v) ->
        val (camera, setup, lens) = k.split('|')
        "Shape, $camera, $setup, ${if (lens == "live") "live view" else "lens $lens"}: " + if (v == 1f) "right" else "%.2f times too wide, held upright".format(java.util.Locale.ROOT, v)
    }
}

/**
 * Checks the live picture against the turning of the phone, as nothing in a picture alone tells whether it is stretched.
 * Turning by the same angle must move the picture equally far to the side and up. Feed it until [wide] answers.
 */
class LiveShape {
    private val times = LongArray(256); private val yaws = FloatArray(256); private val pitches = FloatArray(256)
    private var n = 0
    private val motion = PictureMotion()
    private var last = 0L
    private val waiting = ArrayDeque<Triple<Long, Long, FloatArray>>()
    private val side = ArrayList<Float>(); private val up = ArrayList<Float>()

    /** The phone turned by [yaw] and [pitch] since the last call, in radians. */
    @Synchronized fun turned(yaw: Float, pitch: Float, at: Long) {
        val i = n % times.size; val b = (n - 1).mod(times.size)
        times[i] = at; yaws[i] = (if (n > 0) yaws[b] else 0f) + yaw; pitches[i] = (if (n > 0) pitches[b] else 0f) + pitch
        n++
        while (waiting.isNotEmpty() && waiting.first().second <= at) {
            val (from, to, by) = waiting.removeFirst()
            val a = angle(from) ?: continue; val z = angle(to) ?: continue
            val dy = z.first - a.first; val dp = z.second - a.second
            // One way at a time: moving both ways at once blurs the answer.
            if (abs(dy) > .012f && abs(dy) > abs(dp) * 2 && abs(by[0]) > .5f) keep(side, by[0] / dy)
            if (abs(dp) > .012f && abs(dp) > abs(dy) * 2 && abs(by[1]) > .5f) keep(up, by[1] / dp)
        }
    }

    private fun keep(to: ArrayList<Float>, v: Float) { to += abs(v); if (to.size > 60) to.removeAt(0) }

    private fun angle(at: Long): Pair<Float, Float>? {
        for (k in n - 1 downTo maxOf(1, n - times.size + 1)) {
            val i = k % times.size; val b = (k - 1) % times.size
            if (times[b] <= at && at <= times[i]) { val f = if (times[i] == times[b]) 0f else (at - times[b]).toFloat() / (times[i] - times[b]); return yaws[b] + (yaws[i] - yaws[b]) * f to pitches[b] + (pitches[i] - pitches[b]) * f }
        }
        return null
    }

    @Synchronized fun frame(g: LumaGrid) {
        val (x, y) = motion.follow(g)
        // In cells, which are square if the picture is not stretched.
        if (last != 0L && g.at - last in 1..400_000_000L && waiting.size < 20) waiting += Triple(last, g.at, floatArrayOf(x * g.width, y * g.height))
        last = g.at
    }

    @Synchronized fun reset() { motion.reset(); last = 0; waiting.clear(); side.clear(); up.clear() }

    /** How much too wide the live picture is, or null while that is not clear. */
    @Synchronized fun wide(): Float? {
        val s = middle(side) ?: return null; val u = middle(up) ?: return null
        val wide = s / u
        return Stretches.firstOrNull { abs(ln(wide / it)) < .08f }
    }

    private fun middle(l: List<Float>): Float? {
        if (l.size < 20) return null
        val s = l.sorted(); val m = s[s.size / 2]
        val off = s.map { abs(it - m) }.sorted()[s.size / 2]
        return m.takeIf { off < m * .15f }
    }
}
