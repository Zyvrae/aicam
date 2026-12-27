package io.github.zyvrae.aicam.coach

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** How to photograph the people in view. [ideas] may be empty: then [hint] says what to do first, if anything. */
data class PeoplePlan(val ideas: List<CoachTarget>, val hint: String? = null) {
    /** Nothing to improve. */
    val good get() = ideas.firstOrNull()?.good == true
    companion object { val None = PeoplePlan(emptyList()) }
}

/**
 * The rules for people, on the phone and without any AI service. Pure maths on face boxes.
 * Everything is a share of the view: 0,0 is its top left and 1,1 its bottom right.
 */
const val StepCloser = "Step closer"

object PeopleFraming {
    /** Someone this much smaller than the largest person is background. */
    private const val Main = .5f
    /** A face smaller than this has a lot around it. Then the surroundings are part of the photo. */
    const val Small = .085f
    private const val LeastZoom = 1.3f
    private const val Edge = .03f
    /** A move smaller than this is not worth a ghost frame. */
    private const val Near = .05f

    /** What a face says about the person below it, with hair, hat and shoulders. */
    private class Body(f: Face) {
        val left = f.x - f.width * 1.6f
        val right = f.x + f.width * 1.6f
        val head = f.top - f.height * .45f
        val chest = f.bottom + f.height * 1.7f
        val feet = f.bottom + f.height * 5.6f
    }

    fun main(faces: List<Face>, subject: Int? = null): List<Face> {
        faces.firstOrNull { it.id == subject && subject != null }?.let { return listOf(it) }
        val most = faces.maxOfOrNull { it.height } ?: return emptyList()
        return faces.filter { it.height >= most * Main }
    }

    /**
     * @param shape width / height of the view
     * @param allow how much closer the camera may go for a wish, with a photo that is still good
     * @param subject the face the user tapped, if any. It wins over all others
     * @param busier which half has more going on: -1 left, 1 right, 0 neither
     * @param settled the photo is lined up already: small drifts do not count
     */
    fun plan(faces: List<Face>, shape: Float, allow: (Float) -> Float, subject: Int? = null, busier: Float = 0f, settled: Boolean = false): PeoplePlan {
        val people = main(faces, subject)
        if (people.isEmpty()) return PeoplePlan.None
        val bodies = people.map(::Body)
        val one = people.size == 1
        val tall = people.maxOf { it.height }
        val left = bodies.minOf { it.left }; val right = bodies.maxOf { it.right }
        val head = bodies.minOf { it.head }; val chest = bodies.maxOf { it.chest }; val feet = bodies.maxOf { it.feet }
        val eyes = people.map { it.eyes }.average().toFloat()
        val ease = if (settled) 1.7f else 1f

        // Someone half out of the view. A shoulder may leave it, half a face may not.
        val outLeft = people.any { it.x - it.width * .6f < 0 }
        val outRight = people.any { it.x + it.width * .6f > 1 }
        val outTop = people.any { it.top < -.01f }
        if (outLeft && outRight || tall > .75f) return PeoplePlan(emptyList(), "Step back a little")

        /** The view moved, without any zoom, and only as far as needed. [from] and [to] are where the middle may be. */
        fun wide(name: String, from: Float, to: Float, eyeFrom: Float, eyeTo: Float): CoachTarget {
            val middle = if (one) people[0].x else (left + right) / 2
            var x = if (middle < from) middle - from else if (middle > to) middle - to else 0f
            // Everyone stays inside, with some space. Where they fill the view there is nothing to gain.
            val side = if (tall > .38f) .65f else 1.1f
            val lo = people.maxOf { it.x + it.width * side } + Edge - 1; val hi = people.minOf { it.x - it.width * side } - Edge
            x = if (lo <= hi) x.coerceIn(lo, hi) else if (outLeft) hi.coerceAtLeast(-.2f) else if (outRight) lo.coerceAtMost(.2f) else 0f
            var y = if (eyes < eyeFrom) eyes - eyeFrom else if (eyes > eyeTo) eyes - eyeTo else 0f
            // A little room above the hair.
            y = min(y, max(head, people.minOf { it.top } - .06f))
            // Feet that are in the picture stay in it.
            if (feet <= 1) y = max(y, feet - 1)
            if (outTop) y = min(y, -.12f)
            val cut = outLeft || outRight || outTop
            val fine = !cut && abs(x) <= Near * ease && abs(y) <= Near * ease
            return if (fine) CoachTarget(.5f, .5f, 1f, name, null, good = true)
            else CoachTarget(.5f + x.coerceIn(-.32f, .32f), .5f + y.coerceIn(-.3f, .3f), 1f, if (cut) if (one) "The face is cut off" else "Someone is cut off" else name, null)
        }

        /** Closer, inside what the view shows. Null if that is not worth it. */
        fun close(name: String): CoachTarget? {
            val ideal = if (shape < .9f) .155f else if (shape < 1.15f) .18f else .22f
            // Arms, head and chest all have to fit.
            val arms = people.maxOf { it.width } * if (one) .9f else .5f
            val l = left - arms; val r = right + arms
            val fit = min(1 / (r - l), 1 / ((chest - head) * 1.08f))
            val want = min(ideal / tall, fit)
            val zoom = min(want, allow(want))
            if (zoom < LeastZoom && want < LeastZoom || zoom < 1.12f || outLeft || outRight || outTop) return null
            val k = 1 / zoom
            // Room in front of a face that looks to one side.
            val seat = if (one && abs(people[0].turn) > .35f) .5f - people[0].turn * .14f else .5f
            val middle = if (one) people[0].x else (left + right) / 2
            var x = middle - seat * k
            x = x.coerceIn(min(r - k, l), max(r - k, l)).coerceIn(0f, 1 - k)
            var y = eyes - (if (one) .34f else .4f) * k
            y = min(y, head - Edge * k).coerceIn(0f, 1 - k)
            // The camera cannot do the rest without spoiling the photo. The user can.
            return CoachTarget(x + k / 2, y + k / 2, zoom, name, if (want > zoom * 1.25f) StepCloser else null)
        }

        if (tall < Small) {
            // A small group in the very middle hides what they came to see. The busier half stays free.
            val centred = right - left < .4f && abs((left + right) / 2 - .5f) < .1f
            val away = if (centred && abs(busier) > .2f) (if (busier > 0) .36f else .64f) else null
            val view = wide(if (one) "With the view" else "Family and view", away ?: .2f, away ?: .8f, .24f, .76f)
            return PeoplePlan(listOfNotNull(view, close("Closer")))
        }
        // Anywhere from third to third is fine. Someone who looks to one side needs room there.
        val turn = if (one) people[0].turn else 0f
        val from = if (turn > .35f) .2f else if (one) .3f else .36f
        val to = if (turn < -.35f) .8f else if (one) .7f else .64f
        val whole = wide(if (one) "One person" else "Everyone", from, if (turn > .6f) .6f else to, .2f, if (one) .5f else .56f)
        // Someone seen from head to toe stays whole. Closer is then the other idea.
        // Once lined up, a little more zoom is not worth starting again.
        val near = if (settled && whole.good) null else close(if (one) "Closer" else "Everyone, closer")
        return PeoplePlan(if (feet < 1.03f) listOfNotNull(whole, near) else listOfNotNull(near, whole))
    }
}
