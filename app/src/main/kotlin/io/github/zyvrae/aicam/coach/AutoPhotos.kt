package io.github.zyvrae.aicam.coach

import io.github.zyvrae.aicam.engine.LumaGrid
import io.github.zyvrae.aicam.engine.finish.Pixels
import kotlin.math.max
import kotlin.math.min

/** What "Auto photos" waits for. */
enum class Party(val title: String) { Fireworks("Fireworks"), People("People") }

/** Sees in the live picture that something lights up in the dark. Pure. */
class BurstWatch {
    private var base = -1f
    private var before = 0f
    private var restUntil = 0L

    /** True when photos should be taken now: light jumps up, or goes on being strong, as in a finale. */
    fun see(grid: LumaGrid, now: Long): Boolean {
        var sum = 0f
        for (c in grid.cells) sum += max(0, (c.toInt() and 255) - Dark)
        val light = sum / grid.cells.size / (255 - Dark)
        if (base < 0) { base = light; before = light; return false }
        val rising = light > before + .002f
        val go = now >= restUntil && (rising && light > base * 1.5f + .004f || light > .05f && light > base * 1.15f)
        // Lamps in the view are part of the usual light. A burst fades before it could become that.
        base += (light - base) * if (light < base) .3f else .02f
        before = light
        return go
    }
    fun rest(now: Long, ms: Long) { restUntil = now + ms }
    private companion object { const val Dark = 70 }
}

/** How good one photo is by itself, 0 to 100, and what it looks like. [group]: photos of one moment, of which only one stays. */
class Pick(val id: String, val score: Float, val view: SameView?, val group: Int)

/** The best few so far. Pure. */
class Best(private val most: Int) {
    private val all = ArrayList<Pick>()
    val size get() = all.size
    val top: Pick? get() = all.maxByOrNull { it.score }

    /** Whether a photo like this would stay. */
    fun wants(p: Pick): Boolean {
        val twin = twin(p)
        return if (twin != null) p.score > twin.score else all.size < most || p.score > all.minOf { it.score }
    }
    /** Takes it in. Gives the ids of those that have to go for it. */
    fun put(p: Pick): List<String> {
        val out = all.filter { it.group == p.group || p.view != null && it.view != null && it.view like p.view }.toMutableList()
        all.removeAll(out); all += p
        while (all.size > most) all.minBy { it.score }.let { all -= it; out += it }
        return out.map { it.id }
    }
    private fun twin(p: Pick) = all.filter { it.group == p.group || p.view != null && it.view != null && it.view like p.view }.maxByOrNull { it.score }
}

/**
 * How good a photo of fireworks is, from a small copy, or 0 if there are none in it. A big burst that fills much of a dark sky wins.
 * White smears, a lit ground alone and a sky full of smoke lose.
 */
fun fireworks(p: Pixels): Float {
    val w = p.width; val h = p.height; val all = IntArray(w * h).also { p.read(0, h, it) }
    val steps = IntArray(256)
    fun light(c: Int) = max(c shr 16 and 255, max(c shr 8 and 255, c and 255))
    for (c in all) steps[light(c)]++
    var n = 0; var sky = 0; while (sky < 255 && n + steps[sky] < all.size / 2) n += steps[sky++]
    if (sky > 110) return 0f
    val from = max(80, sky + 45)
    // Which parts of the view are lit: sparks reach far, a lamp does not.
    val side = 12; val lit = IntArray(side * side)
    var bright = 0; var white = 0; var colour = 0f
    for (y in 0 until h) for (x in 0 until w) {
        val c = all[y * w + x]; val v = light(c); if (v < from) continue
        val lo = min(c shr 16 and 255, min(c shr 8 and 255, c and 255))
        bright++; if (lo > 235) white++ else colour += (v - lo) / v.toFloat()
        lit[y * side / h * side + x * side / w]++
    }
    val share = bright.toFloat() / all.size
    if (share < .002f) return 0f
    // The lowest quarter is mostly ground, people and lamps.
    val cell = w * h / (side * side); val high = (0 until side * side * 3 / 4).count { lit[it] > cell / 120 }
    if (high < 3) return 0f
    val reach = high / (side * side * .75f)
    val burnt = white.toFloat() / bright
    return (55 * min(1f, reach * 1.8f) + 20 * min(1f, share / .08f) + 25 * min(1f, colour / bright * 1.6f) - 60 * max(0f, share - .4f) - 45 * max(0f, burnt - .35f) - sky * .15f).coerceIn(1f, 100f)
}

/**
 * How good a photo of people is, or 0 if it should go: nobody in it, blurred, or someone with closed eyes. [usual] holds how open eyes and
 * how crisp photos were so far, as both can only be compared.
 */
class PeoplePick {
    private val eyes = ArrayList<Float>(); private val crisp = ArrayList<Float>()
    fun score(faces: List<Face>, sharp: Float, rated: Int?): Float {
        val main = PeopleFraming.main(faces)
        if (main.isEmpty()) return 0f
        val seen = main.map { it.open }.filter { it >= 0 }
        val shut = seen.isNotEmpty() && eyes.size >= 3 && seen.min() < eyes.sorted()[eyes.size / 2] * .5f
        val blurred = crisp.size >= 3 && sharp < crisp.sorted()[crisp.size / 2] * .6f
        eyes += seen; crisp += sharp
        while (eyes.size > 60) eyes.removeAt(0)
        while (crisp.size > 30) crisp.removeAt(0)
        if (shut || blurred) return 0f
        val best = crisp.max().coerceAtLeast(1e-3f)
        // Everybody looking at the camera, more people, and a crisp picture.
        return 30 * (sharp / best) + 25 * (1 - main.map { kotlin.math.abs(it.turn) }.average().toFloat().coerceIn(0f, 1f)) + 5f * min(main.size, 4) + .25f * (rated ?: 60)
    }
}
