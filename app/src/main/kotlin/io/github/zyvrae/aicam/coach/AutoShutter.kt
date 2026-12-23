package io.github.zyvrae.aicam.coach

import kotlin.math.max

/** Everything the auto shutter looks at, at one moment. */
data class AutoMoment(
    /** The frames are merged, or the people are framed well already, and nothing else is going on. */
    val ready: Boolean,
    /** How fast the phone turns, in radians a second. */
    val speed: Float,
    /** The people followed now, empty for a photo without any. */
    val faces: List<Face> = emptyList(),
)

/** Fills for about a second while everything is right, then says so once. Movement starts it over. Pure. */
class AutoShutter(
    private val fillMs: Long = 1_000, private val calmMs: Long = 300,
    private val steady: Float = .07f, private val shaken: Float = .14f,
    /** Longest wait for open eyes and a sharp face. Dark glasses and small faces must not block the photo for ever. */
    private val patienceMs: Long = 4_000,
) {
    private class Best(var open: Float, var sharp: Float)
    private val best = HashMap<Int, Best>()
    private var calmSince = -1L
    private var fillSince = -1L
    private var waitSince = -1L
    private var restUntil = 0L

    /** 0 to 1, for the ring around the shutter. */
    var progress = 0f; private set

    /** True exactly once, when the photo should be taken. */
    fun update(m: AutoMoment, now: Long): Boolean {
        m.faces.forEach { f -> best.getOrPut(f.id) { Best(0f, 0f) }.let { it.open = max(it.open * .995f, f.open); it.sharp = max(it.sharp * .99f, f.sharp) } }
        if (best.size > 40) best.clear()
        if (!m.ready || now < restUntil) { stop(); return false }
        // A hand always moves a little. Once filling, it may move a little more.
        if (m.speed > if (fillSince >= 0) shaken else steady) { stop(); return false }
        if (calmSince < 0) calmSince = now
        if (now - calmSince < calmMs) return false
        if (fillSince < 0) fillSince = now
        progress = ((now - fillSince).toFloat() / fillMs).coerceIn(0f, 1f)
        if (progress < 1f) return false
        if (waitSince < 0) waitSince = now
        if (!m.faces.all(::looksGood) && now - waitSince < patienceMs) return false
        stop()
        return true
    }

    /** Someone blinks or moves if their eyes or face are clearly worse than they were a moment ago. */
    private fun looksGood(f: Face): Boolean {
        val b = best[f.id] ?: return true
        return (f.open < 0 || f.open >= b.open * .6f) && (f.sharp < 0 || f.sharp >= b.sharp * .5f)
    }

    /** A tap, or a photo just taken. */
    fun rest(now: Long, ms: Long = 2_500) { stop(); restUntil = now + ms }

    private fun stop() { calmSince = -1; fillSince = -1; waitSince = -1; progress = 0f }
}

/** Which photo of a burst to keep: everyone in it, most eyes open, then the sharpest faces. One list of faces per photo. */
fun bestOf(photos: List<List<Face>>): Int {
    val most = photos.maxOfOrNull { it.size } ?: return 0
    if (most == 0) return 0
    // The same person sits at nearly the same place in every photo of a burst.
    val people = photos.first { it.size == most }
    fun same(photo: List<Face>, person: Face) = photo.filter { abs2(it, person) < person.height * person.height }.minByOrNull { abs2(it, person) }
    val open = people.map { p -> photos.maxOf { same(it, p)?.open ?: 0f } }
    val sharp = people.map { p -> photos.maxOf { same(it, p)?.sharp ?: 0f } }
    val scores = photos.map { photo ->
        people.indices.sumOf { i ->
            val f = same(photo, people[i]) ?: return@sumOf -1.0
            val eyes = if (open[i] <= 0f) 1f else (f.open / open[i]).coerceIn(0f, 1f)
            val clear = if (sharp[i] <= 0f) 1f else (f.sharp / sharp[i]).coerceIn(0f, 1f)
            (if (eyes >= .75f) 1.0 else eyes * .5) + clear * .5
        }
    }
    // The first one on a tie: it is nearest to the moment.
    return scores.indices.maxBy { scores[it] }
}

private fun abs2(a: Face, b: Face) = (a.x - b.x) * (a.x - b.x) + (a.y - b.y) * (a.y - b.y)
