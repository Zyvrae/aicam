package io.github.zyvrae.aicam.engine.finish

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/** What can be set for the whole picture or a part of it. */
enum class Knob(val title: String) { Light("Light"), Contrast("Contrast"), Highlights("Highlights"), Shadows("Shadows"), Warmth("Warmth"), Tint("Tint"), Colour("Colour") }
/** One part of the colour circle, by its hue in OKLab. */
enum class Hue(val title: String, val middle: Float, val width: Float) { Red("Red", 22f, 34f), Orange("Orange", 58f, 32f), Yellow("Yellow", 102f, 36f), Green("Green", 145f, 46f), Blue("Blue", 252f, 62f), Purple("Purple", 322f, 48f) }
enum class HueKnob(val title: String) { Shift("Shift"), Amount("Amount"), Light("Light") }
enum class Tone(val title: String) { Shadows("Dark"), Middle("Middle"), Highlights("Bright") }

/** Settings for light and colour, each from -1 to 1. Zero changes nothing. Only numbers, so it can be kept, undone and sent. */
data class Grade(val v: List<Float> = Zero) {
    init { require(v.size == Size) }
    val none get() = v.all { it == 0f }
    operator fun get(k: Knob) = v[k.ordinal]
    operator fun get(h: Hue, k: HueKnob) = v[7 + h.ordinal * 3 + k.ordinal]
    /** The wheel's point: right is warm red, up is green yellow, as in OKLab. */
    operator fun get(t: Tone) = v[25 + t.ordinal * 2] to v[26 + t.ordinal * 2]
    private fun with(at: Int, to: Float) = Grade(v.toMutableList().also { it[at] = to.coerceIn(-1f, 1f) })
    fun with(k: Knob, to: Float) = with(k.ordinal, to)
    fun with(h: Hue, k: HueKnob, to: Float) = with(7 + h.ordinal * 3 + k.ordinal, to)
    fun with(t: Tone, x: Float, y: Float): Grade { val far = max(1f, hypot(x, y)); return with(25 + t.ordinal * 2, x / far).with(26 + t.ordinal * 2, y / far) }

    /** What was set, in plain words. */
    fun told(): List<Pair<String, String>> = buildList {
        fun put(name: String, v: Float) { val n = (v * 100).toInt(); if (n != 0) add(name to "%+d".format(java.util.Locale.ROOT, n)) }
        Knob.entries.forEach { put(it.title, get(it)) }
        Hue.entries.forEach { h -> HueKnob.entries.forEach { put("${h.title}, ${it.title.lowercase()}", get(h, it)) } }
        Tone.entries.forEach { t -> get(t).let { (x, y) -> put("Tint, ${t.title.lowercase()} parts", hypot(x, y)) } }
    }

    /** One colour, 0 to 1 each, graded. Greys only change by warmth, tint and the wheels; black and white stay. */
    private fun through(r: Float, g: Float, b: Float, out: FloatArray) {
        val lr = linear(r); val lg = linear(g); val lb = linear(b)
        val l = cbrt(.4122214708f * lr + .5363325363f * lg + .0514459929f * lb); val m = cbrt(.2119034982f * lr + .6806995451f * lg + .1073969566f * lb); val s = cbrt(.0883024619f * lr + .2817188376f * lg + .6299787005f * lb)
        var y = (.2104542553f * l + .7936177850f * m - .0040720468f * s).coerceIn(0f, 1f)
        var u = 1.9779984951f * l - 2.4285922050f * m + .4505937099f * s; var w = .0259040371f * l + .7827717662f * m - .8086757660f * s
        var c = hypot(u, w); var h = atan2(w, u)
        val degrees = ((h * 180 / PI.toFloat()) + 360) % 360
        val strong = (c / .07f).coerceIn(0f, 1f)
        // Skin of every tone lies here. Colour and hue move it half as much.
        val skin = bump(degrees, 55f, 38f) * (1.6f - c / .11f).coerceIn(0f, 1f)
        var more = 1f
        for (part in Hue.entries) {
            val k = bump(degrees, part.middle, part.width) * strong
            if (k <= 0) continue
            val shift = get(part, HueKnob.Shift); val amount = get(part, HueKnob.Amount); val light = get(part, HueKnob.Light)
            h += shift * k * .5f; more *= 1 + amount * k; y += light * k * .14f * 4 * y * (1 - y)
        }
        val colour = get(Knob.Colour)
        more *= if (colour < 0) 1 + colour else 1 + colour * .8f * (1 - .5f * skin) / (1 + 3 * c)
        c *= more.coerceAtLeast(0f)
        // Each of these keeps black and white where they are, and never turns the order of greys round.
        y += get(Knob.Shadows) * .75f * y * (1 - y).pow(4)
        y += get(Knob.Highlights) * .75f * y.pow(4) * (1 - y)
        y += get(Knob.Light) * .55f * y * (1 - y)
        y += get(Knob.Contrast) * 1.5f * y * (1 - y) * (y - .52f)
        y = y.coerceIn(0f, 1f)
        u = c * cos(h); w = c * sin(h)
        // Colour that is added fades towards black and white.
        val room = min(1f, y / .15f) * min(1f, (1 - y) / .06f)
        w += get(Knob.Warmth) * .055f * room; u += (get(Knob.Warmth) * .012f + get(Knob.Tint) * .05f) * room
        for (t in Tone.entries) {
            val (x, z) = get(t); if (x == 0f && z == 0f) continue
            val k = room * .085f * when (t) { Tone.Shadows -> (1 - y) * (1 - y); Tone.Middle -> 4 * y * (1 - y) * .7f; Tone.Highlights -> y * y }
            u += x * k; w += z * k
        }
        val l2 = (y + .3963377774f * u + .2158037573f * w).pow3(); val m2 = (y - .1055613458f * u - .0638541728f * w).pow3(); val s2 = (y - .0894841775f * u - 1.2914855480f * w).pow3()
        val grey = y * y * y
        val r2 = 4.0767416621f * l2 - 3.3077115913f * m2 + .2309699292f * s2; val g2 = -1.2684380046f * l2 + 2.6097574011f * m2 - .3413193965f * s2; val b2 = -.0041960863f * l2 - .7034186147f * m2 + 1.7076147010f * s2
        // Colours no screen can show lose some colour, not their hue.
        var keep = 1f
        for (v in floatArrayOf(r2, g2, b2)) keep = min(keep, if (v > 1) (1 - grey) / max(v - grey, 1e-6f) else if (v < 0) grey / max(grey - v, 1e-6f) else 1f)
        out[0] = code(grey + (r2 - grey) * keep); out[1] = code(grey + (g2 - grey) * keep); out[2] = code(grey + (b2 - grey) * keep)
    }

    /** As a table, with a Look on top of it if there is one. */
    fun cube(look: Cube? = null, strength: Float = 1f): Cube {
        val n = Side; val values = FloatArray(n * n * n * 3)
        parallel(n) { b ->
            val out = FloatArray(3)
            for (g in 0 until n) for (r in 0 until n) {
                through(r / (n - 1f), g / (n - 1f), b / (n - 1f), out)
                if (look != null && strength > 0) look.through(out, strength.coerceIn(0f, 1f))
                val o = ((b * n + g) * n + r) * 3
                values[o] = out[0]; values[o + 1] = out[1]; values[o + 2] = out[2]
            }
        }
        return Cube(n, values)
    }

    companion object {
        const val Size = 31
        private const val Side = 33
        val Zero = List(Size) { 0f }
        fun of(text: String): Grade? = text.split(' ').mapNotNull { it.toFloatOrNull()?.takeIf(Float::isFinite) }.takeIf { it.size == Size }?.let { l -> Grade(l.map { it.coerceIn(-1f, 1f) }) }
        private fun bump(hue: Float, middle: Float, width: Float): Float { val d = abs((hue - middle + 540) % 360 - 180); return if (d < width) .5f + .5f * cos(PI.toFloat() * d / width) else 0f }
        private fun linear(v: Float) = if (v <= .04045f) v / 12.92f else ((v + .055f) / 1.055f).pow(2.4f)
        private fun code(v: Float) = (if (v <= .0031308f) v * 12.92f else 1.055f * v.pow(1 / 2.4f) - .055f).coerceIn(0f, 1f)
        private fun Float.pow3() = this * this * this
    }
    override fun toString() = v.joinToString(" ")
}

/** A place in the picture with a grade of its own. Places are shares of its width and height. */
data class Area(val kind: Kind, val grade: Grade = Grade(), val strokes: List<List<Float>> = emptyList(), val size: Float = .12f) {
    enum class Kind(val title: String) { Brush("Brush"), Gradient("Gradient") }
    /** A gradient's first point has all of it, its second none: x, y, x, y. */
    val works get() = !grade.none && strokes.any { it.size >= if (kind == Kind.Gradient) 4 else 2 }

    /** How much of it each place gets, on a small copy whose own softness makes soft edges. */
    fun mask(w: Int, h: Int): Mask {
        val k = MaskSide / max(w, h).toFloat(); val mw = max(2, (w * k).toInt()); val mh = max(2, (h * k).toInt()); val v = FloatArray(mw * mh)
        if (kind == Kind.Gradient) strokes.lastOrNull { it.size >= 4 }?.let { p ->
            val x0 = p[0] * mw; val y0 = p[1] * mh; val dx = p[2] * mw - x0; val dy = p[3] * mh - y0; val all = max(1f, dx * dx + dy * dy)
            for (y in 0 until mh) for (x in 0 until mw) v[y * mw + x] = soft(1 - ((x + .5f - x0) * dx + (y + .5f - y0) * dy) / all)
        } else {
            val r = size * min(mw, mh)
            for (s in strokes) for (i in 0 until s.size / 2) {
                val ax = s[i * 2] * mw; val ay = s[i * 2 + 1] * mh; val j = min(i + 1, s.size / 2 - 1); val dx = s[j * 2] * mw - ax; val dy = s[j * 2 + 1] * mh - ay; val all = max(1e-6f, dx * dx + dy * dy)
                for (y in max(0, (min(ay, ay + dy) - r).toInt())..min(mh - 1, (max(ay, ay + dy) + r).toInt())) for (x in max(0, (min(ax, ax + dx) - r).toInt())..min(mw - 1, (max(ax, ax + dx) + r).toInt())) {
                    val t = (((x + .5f - ax) * dx + (y + .5f - ay) * dy) / all).coerceIn(0f, 1f)
                    val far = hypot(x + .5f - ax - dx * t, y + .5f - ay - dy * t) / r
                    if (far < 1) v[y * mw + x] = max(v[y * mw + x], soft((1 - far) * 2f))
                }
            }
        }
        return Mask(mw, mh, v)
    }
    private fun soft(t: Float): Float { val s = t.coerceIn(0f, 1f); return s * s * (3 - 2 * s) }
    private companion object { const val MaskSide = 384f }
}
class Mask(val w: Int, val h: Int, val v: FloatArray)

/** A grade someone suggests, with the feeling it gives. */
data class Suggestion(val name: String, val grade: Grade)

/** Three different grades from what this phone sees in the photo. Works without the internet. */
fun suggest(s: Sight): List<Suggestion> {
    val k = if (s.people) .6f else 1f
    fun g(light: Float = 0f, contrast: Float = 0f, high: Float = 0f, low: Float = 0f, warm: Float = 0f, colour: Float = 0f) =
        Grade().with(Knob.Light, light).with(Knob.Contrast, contrast).with(Knob.Highlights, high).with(Knob.Shadows, low).with(Knob.Warmth, warm * k).with(Knob.Colour, colour * k)
    // What the photo lacks: light where it is dark, contrast where it is flat, colour where it is dull.
    val lift = if (s.night) 0f else ((.45f - s.middle) * .7f).coerceIn(-.15f, .25f); val more = ((.8f - s.spread) * .6f).coerceIn(.05f, .3f); val vivid = ((.4f - s.vivid) * .7f).coerceIn(.05f, .25f)
    val clear = Suggestion("Clear", g(lift, more, -.15f, if (s.night) 0f else .15f, 0f, vivid))
    if (s.night) return listOf(clear,
        Suggestion("Warm lights", g(0f, .15f, -.25f, 0f, .15f, .15f).with(Tone.Shadows, -.05f, -.35f * k).with(Tone.Highlights, .15f * k, .3f * k)),
        Suggestion("Deep blue", g(-.08f, .25f, 0f, -.15f, -.2f, .05f).with(Tone.Shadows, -.1f * k, -.45f * k)))
    val warm = Suggestion("Golden", g(lift * .6f, more * .6f, -.1f, .1f, .35f, .1f).with(Tone.Highlights, .1f * k, .3f * k).with(Tone.Shadows, 0f, -.12f * k))
    val cool = Suggestion("Cool and calm", g(lift * .6f, more * .5f, -.1f, .15f, -.28f, -.12f).with(Tone.Shadows, -.1f * k, -.25f * k))
    val moody = Suggestion("Moody", g(-.18f, .28f, -.3f, -.05f, .05f, -.25f).with(Tone.Shadows, -.18f * k, -.15f * k).with(Tone.Highlights, .1f * k, .22f * k))
    return listOf(clear, if (s.warm >= s.blue) warm else cool, moody)
}
