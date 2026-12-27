package io.github.zyvrae.aicam.engine

import java.util.Locale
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
    /** What else can make a camera work in another way: "dim", "zoomed", or "16:9" for the sensor's own wide size. Each is measured by itself. */
    val way: String = "",
)

/** What is known about the shapes in one photo. */
data class Shape(
    /** How much too wide the photo is, as it is held. It is corrected by this. 1 leaves it as it is. */
    val stretch: Float = 1f,
    /** What was measured on this very photo, or null if that was not possible. */
    val measured: Float? = null,
    /** [stretch] comes from an earlier photo with the same lens. */
    val remembered: Boolean = false,
    val sizes: String? = null,
    /** The camera, setup and lens it was taken with, as [Shapes.name] says it. Null for photos from before build 10. */
    val from: String? = null,
    /** Nobody knows the shape yet: [stretch] is then no answer. */
    val waits: Boolean = false,
    /** The user chose [stretch]. Nothing measured may change it. */
    val chosen: Boolean = false,
)

/**
 * Whether photos come out in the right shape, by camera, setup and lens. Everything here was measured on this phone;
 * nothing depends on its maker or model. Kept in [kept] between two starts of the app is only what was measured: how wide photos are
 * beside the live picture, and how wide the live picture is by the turning of the phone. What follows from that is worked out anew each time.
 *
 * What goes wrong is always the same: a 16:9 cut of the sensor is squeezed into a 4:3 file. Held upright that makes a picture too
 * wide, never too tall. So a photo wider than the live picture is itself the stretched one, and a photo narrower than it proves
 * that the live picture is. If they are alike, both can be wrong, and only the turning of the phone tells.
 *
 * The amount is the measured one. Only what lies within the measuring error of a whole 16:9 cut, or of no stretch, counts as exactly that.
 *
 * What a photo clearly says about itself beats what is remembered from others: a camera may squeeze in daylight and not in the dark, or not
 * when zoomed. What the user chose for a camera and lens, in [own], beats all of this.
 */
class Shapes(private val kept: () -> String = { "" }, private val keep: (String) -> Unit = {}, own: () -> String = { "" }, private val keepOwn: (String) -> Unit = {}) {
    private val sure = read(kept())
    private val chosen = read(own())
    private fun read(text: String) = LinkedHashMap<String, Float>().apply {
        text.lineSequence().forEach { l -> l.substringAfterLast('=').toFloatOrNull()?.takeIf { it in .6f..1.67f }?.let { put(l.substringBeforeLast('='), it) } }
    }
    private fun text(m: Map<String, Float>) = m.entries.joinToString("\n") { "${it.key}=${it.value}" }

    /** What single photos said that is not enough yet. */
    private val hints = HashMap<String, Float>()

    fun name(s: Source) = "${s.camera}|${s.setup}|${s.lens}" + if (s.way.isEmpty()) "" else "~${s.way}"
    private fun liveKey(camera: String, setup: String) = "$camera|$setup|live"
    /** A choice counts in every light and zoom, but not for the sensor's other size, which comes out in another shape. */
    fun lensOf(name: String) = name.substringBefore('|') + "|" + name.substringAfterLast('|').let { l -> l.substringBefore('~') + if (Tall in l) "~$Tall" else "" }

    @Synchronized private fun learn(key: String, v: Float) {
        if (sure[key]?.let { like(it, v) } == true) return
        sure.remove(key); sure[key] = v
        while (sure.size > 60) sure.remove(sure.keys.first())
        keep(text(sure))
    }

    /** What the camera does to a photo held upright, if that is proven or was chosen. [name] as [name] says it. */
    @Synchronized fun proven(name: String): Float? = chosen[lensOf(name)] ?: sure[name]?.takeIf { v -> hints[name]?.let { like(it, v) } != false }?.let { follows(it, name) }
    /** The stretch of a photo that is [beside] times as wide as the live picture. */
    private fun follows(beside: Float, name: String): Float? = if (beside > 1) beside else if (beside < 1) 1f else live(name.substringBeforeLast('|'))
    fun proven(s: Source): Float? = proven(name(s))
    /** The same as the photo is held. */
    fun proven(name: String, upright: Boolean): Float? = proven(name)?.let { turned(it, upright) }

    /** Photos are as wide as the live picture, but nobody knows whether that is right. More photos would not tell. */
    @Synchronized fun alike(name: String) = proven(name) == null && sure[name] == 1f

    /** The live picture's own stretch, held upright: from the photos beside it, or else from the turning of the phone. */
    fun live(camera: String, setup: String): Float? = live("$camera|$setup")
    @Synchronized private fun live(setup: String): Float? {
        val told = sure.filter { (k, v) -> v != 1f && k.startsWith("$setup|") && !k.endsWith("|live") }.values.map { if (it > 1) 1f else 1 / it }
        return if (told.any { !like(it, told[0]) }) null else told.firstOrNull() ?: sure["$setup|live"]
    }

    /** What the turning of the phone says about the live picture. Too tall is not possible, so that is a mistake and says nothing. */
    fun liveIs(camera: String, setup: String, wide: Float) { if (wide != .75f) learn(liveKey(camera, setup), wide) }

    /** Photos in the sensor's own 16:9 size are worth a try: 4:3 ones came out stretched here, and 16:9 ones did not. */
    @Synchronized fun wantsTall(camera: String, lens: String): Boolean {
        val mine = "$camera|$lens"
        fun stretched(of: String) = chosen[of]?.let { it != 1f } ?: sure.any { (k, v) -> !k.endsWith("|live") && lensOf(k) == of && v > 1 }
        return stretched(mine) && !stretched("$mine~$Tall")
    }

    /** What the user chose for this camera and lens, held upright, or null. */
    @Synchronized fun chosen(name: String): Float? = chosen[lensOf(name)]
    /** [v] is how much too wide its photos are, held upright. Null takes the choice back. */
    @Synchronized fun choose(name: String, v: Float?) {
        if (v == null) chosen -= lensOf(name) else chosen[lensOf(name)] = v
        keepOwn(text(chosen))
    }

    /** What is known already about a photo from [s], without a look at it. */
    fun known(s: Source, upright: Boolean): Shape = name(s).let { n -> proven(n, upright).let { v -> Shape(v ?: 1f, null, v != null, s.sizes, n, v == null, chosen(n) != null) } }

    /** [photo] and [seen] are the photo and the live frame of the same moment, both upright. */
    fun judge(photo: LumaGrid?, seen: LumaGrid?, from: Source): Shape {
        val upright = (photo ?: seen)?.let { it.width < it.height } ?: true
        val name = name(from)
        val fit = if (photo != null && seen != null && (photo.width < photo.height) == (seen.width < seen.height)) fit(photo, seen) else null
        val beside = fit?.let { f -> turned(real(f.wide), upright) } ?: return known(from, upright)
        // Alone it changes nothing for others, but if it is clear it counts for itself.
        if (!counts(name, beside, fit.clear) && !fit.clear) return known(from, upright)
        val own = synchronized(this) { follows(beside, name) }?.let { turned(it, upright) }
        return known(from, upright).let { k -> if (own == null) k else if (k.chosen) k.copy(measured = own, remembered = false) else Shape(own, own, false, from.sizes, name) }
    }

    /** One very clear photo is enough, or two that say the same. What was measured before needs the same to be overturned. */
    @Synchronized private fun counts(key: String, v: Float, clear: Boolean): Boolean {
        if (sure[key]?.let { like(it, v) } == true) { hints -= key; return true }
        if (!(clear && sure[key] == null) && hints[key]?.let { like(it, v) } != true) { hints[key] = v; return false }
        hints -= key
        learn(key, v)
        return true
    }

    /** For the phone report. */
    @Synchronized fun lines(): List<String> {
        fun said(v: Float?) = if (v == null) "not proven" else if (v == 1f) "right" else "%.2f times too wide, held upright".format(Locale.ROOT, v)
        return sure.keys.filter { !it.endsWith("|live") }.map { k ->
            val (camera, setup, lens) = k.split('|')
            "Shape, $camera, $setup, lens $lens: photo " + said(proven(k)) + ", live view " + said(live(camera, setup)) + ". Photo beside live view: %.2f".format(Locale.ROOT, sure[k])
        } + sure.filterKeys { it.endsWith("|live") }.map { (k, v) -> "Shape, ${k.split('|')[0]}, live view by turning the phone: " + said(v) } +
            chosen.map { (k, v) -> "Shape, ${k.replace("|", ", lens ")}, chosen by the user: " + said(v) }
    }

    companion object {
        /** The sensor's own wide size, as a [Source.way]. */
        const val Tall = "16:9"
        /** Kept for a phone held upright. Held sideways, wide is tall. */
        fun turned(v: Float, upright: Boolean) = if (upright) v else 1 / v
        /** Measuring is a few percent off. */
        private fun like(a: Float, b: Float) = abs(ln(a / b)) < .045f
        private fun real(v: Float) = Stretches.firstOrNull { abs(ln(v / it)) < .035f } ?: v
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
        // Too tall is not possible, so this says only that something went wrong.
        return Stretches.firstOrNull { abs(ln(wide / it)) < .08f }
    }

    private fun middle(l: List<Float>): Float? {
        if (l.size < 20) return null
        val s = l.sorted(); val m = s[s.size / 2]
        val off = s.map { abs(it - m) }.sorted()[s.size / 2]
        return m.takeIf { off < m * .15f }
    }
}
