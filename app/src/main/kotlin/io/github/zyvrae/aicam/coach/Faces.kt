package io.github.zyvrae.aicam.coach

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * One face, as shares of the picture's width and height. It says where someone is and nothing about who:
 * faces are never identified, stored or sent as pictures.
 */
data class Face(
    val left: Float, val top: Float, val right: Float, val bottom: Float,
    /** How sure the finder is, 0 to 1. */
    val score: Float = 1f,
    /** Where they look, from -1 (left in the picture) to 1 (right). 0 is at the camera. */
    val turn: Float = 0f,
    /** Middle between the eyes, as a share of the picture's height. */
    val eyes: Float = top + (bottom - top) * .4f,
    /** Average brightness, 0 to 255. Negative if not measured. */
    val light: Float = -1f,
    /** How clearly open the eyes are and how sharp the face is. Only good for comparing the same person. */
    val open: Float = -1f, val sharp: Float = -1f,
    /** Stays the same while this face is followed. */
    val id: Int = 0,
) {
    val x get() = (left + right) / 2
    val y get() = (top + bottom) / 2
    val width get() = right - left
    val height get() = bottom - top
}

/** Follows faces from picture to picture: smooth, and a face that is missed once does not vanish. */
class FaceTracker(private val keepMs: Long = 700, private val smoothMs: Float = 90f) {
    private class Seen(var face: Face, var at: Long, var hits: Int)
    private val all = ArrayList<Seen>()
    private var next = 1
    private var last = 0L

    fun clear() { all.clear(); last = 0 }

    /** [dx] and [dy] are how far the scene moved in the picture since the last call, if that is known. */
    fun update(found: List<Face>, now: Long, dx: Float = 0f, dy: Float = 0f): List<Face> {
        if (dx != 0f || dy != 0f) all.forEach { s -> s.face = s.face.moved(dx, dy) }
        val mix = if (last == 0L) 1f else 1 - exp(-(now - last) / smoothMs)
        last = now
        val free = found.toMutableList()
        // The nearest pairs first, so two people side by side do not swap.
        val pairs = all.flatMap { s -> found.map { f -> Triple(s, f, apart(s.face, f)) } }.filter { it.third < 1f }.sortedBy { it.third }
        val done = HashSet<Seen>()
        for ((s, f, _) in pairs) {
            if (s in done || free.none { it === f }) continue
            done += s
            free.removeAll { it === f }
            s.face = blend(s.face, f, mix)
            s.at = now
            s.hits++
        }
        free.forEach { all += Seen(it.copy(id = next++), now, 1) }
        all.removeAll { now - it.at > if (it.hits < 2) 150 else keepMs }
        // Something seen only once may be a mistake. Only a very clear face counts at once.
        return all.filter { it.hits > 1 || it.face.score > .85f }.map { it.face }
    }

    /** Distance in face sizes. A very different size counts as far. */
    private fun apart(a: Face, b: Face): Float {
        val w = max(a.width, b.width).coerceAtLeast(1e-4f)
        val h = max(a.height, b.height).coerceAtLeast(1e-4f)
        val size = min(a.height, b.height) / h
        return if (size < .5f) 9f else max(abs(a.x - b.x) / w, abs(a.y - b.y) / h)
    }

    private fun blend(a: Face, b: Face, t: Float): Face {
        fun m(p: Float, q: Float) = if (p < 0 && q >= 0) q else p + (q - p) * t
        return b.copy(
            left = a.left + (b.left - a.left) * t, top = a.top + (b.top - a.top) * t, right = a.right + (b.right - a.right) * t, bottom = a.bottom + (b.bottom - a.bottom) * t,
            turn = a.turn + (b.turn - a.turn) * t, eyes = a.eyes + (b.eyes - a.eyes) * t, light = m(a.light, b.light), id = a.id,
        )
    }
}

fun Face.moved(dx: Float, dy: Float) = copy(left = left + dx, right = right + dx, top = top + dy, bottom = bottom + dy, eyes = eyes + dy)
