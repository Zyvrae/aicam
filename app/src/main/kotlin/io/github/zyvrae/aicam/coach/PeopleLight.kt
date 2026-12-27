package io.github.zyvrae.aicam.coach

import kotlin.math.abs

/**
 * Lifts the brightness for faces that are dark only because the light is behind them, a small step at a time, and
 * lowers it for faces that are washed out. A face is never brightened just for being dark: the surroundings must be
 * much brighter. Nobody's skin is corrected.
 */
class PeopleLight(private val stepEv: Float) {
    /** In the camera's own steps. */
    var steps = 0; private set
    private var next = 0L

    /** [around] is the brightness beside the faces and [burnt] the share of the picture that is pure white, 0 to 1. Brightness is 0 to 255. */
    fun update(faces: List<Face>, around: Float, burnt: Float, now: Long): Int {
        if (stepEv <= 0f || now < next) return steps
        next = now + 350
        val light = faces.map { it.light }.filter { it >= 0 }.let { if (it.isEmpty()) return relax() else it.average().toFloat() }
        val ev = steps * stepEv
        // Past this the sky is lost for little gain.
        val most = if (burnt > .3f) 1f else 1.7f
        when {
            light < 60 && around > 125 && ev + stepEv <= most + .01f -> steps++
            steps > 0 && (light > 105 || around < 95 || ev > most + .01f) -> steps--
            light > 215 && ev - stepEv >= -1.01f -> steps--
            steps < 0 && light < 180 -> steps++
        }
        return steps
    }

    private fun relax(): Int { if (steps != 0) steps -= if (steps > 0) 1 else -1; return steps }
    fun reset() { steps = 0; next = 0 }
}

/** What stands in the way of a good photo of these people, or null. One thing at a time, the most important first. */
fun peopleTip(
    faces: List<Face>,
    /** How far the phone leans to one side, in degrees. Null if it lies flat. */
    lean: Float?,
    /** How far the camera looks up, in radians. Negative looks down. */
    rise: Float? = null,
    /** Where the horizon runs through the view, 0 at the top, if one is seen there. */
    horizon: Float? = null,
    /** The brightness has been raised as far as it goes. */
    litUp: Boolean = false,
): String? = when {
    faces.isEmpty() -> null
    lean != null && abs(lean) in 4f..25f -> "Hold the phone level"
    // From above, heads grow large and legs short. Straight down is meant.
    rise != null && rise in -.95f..-.5f && faces.maxOf { it.height } > .1f -> "Go lower, to their eyes"
    // A line through the heads. From lower down they stand against the sky.
    horizon != null && faces.any { horizon in it.top - it.height * .2f..it.bottom } -> "Hold the phone lower"
    litUp && faces.all { it.light in 0f..45f } -> "Turn them towards the light"
    else -> null
}
