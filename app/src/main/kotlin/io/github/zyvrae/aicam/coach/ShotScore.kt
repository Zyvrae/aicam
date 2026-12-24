package io.github.zyvrae.aicam.coach

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** What a good photo is made of. [fix] is the one thing to do when it is missing. */
enum class Part(val title: String, val weight: Float, val fix: String) {
    Inside("Everybody inside", 2f, "Fit everyone in"),
    Framing("Framing", 3f, "Move until it lines up"),
    Level("Level", 1f, "Hold the phone level"),
    Light("Light on the face", 2f, "Turn them to the light"),
    Eyes("Eyes open", 2f, "Wait for open eyes"),
    Sharp("Face sharp", 2f, "Wait for a sharp face"),
    Steady("Phone steady", 1f, "Hold still"),
}

/** 0 to 100. Only parts that could be measured are in it. */
data class ShotScore(val total: Int, val parts: Map<Part, Int>) {
    val good get() = total >= Good
    /** The one thing that is missing most, or null for a good shot. */
    val missing: Part? get() = if (good) null else parts.minByOrNull { it.value }?.key

    companion object {
        const val Good = 80

        /** One bad part cannot be made up for by the others: closed eyes stay closed. */
        fun of(parts: Map<Part, Int>): ShotScore {
            if (parts.isEmpty()) return ShotScore(0, parts)
            val mean = exp(parts.entries.sumOf { (p, v) -> (p.weight * ln(max(v, 3) / 100f)).toDouble() } / parts.keys.sumOf { it.weight.toDouble() }) * 100
            return ShotScore(min(mean, parts.values.min() + 35.0).roundToInt().coerceIn(0, 100), parts)
        }
    }
}

/** 0 at [bad], 100 at [fine], straight between them. */
private fun grade(v: Float, bad: Float, fine: Float) = ((v - bad) / (fine - bad) * 100).coerceIn(0f, 100f).roundToInt()

/** Whether every face is whole, with a little air. */
internal fun insideOf(faces: List<Face>): Int = faces.minOf { f -> grade(minOf(f.left, 1 - f.right, f.top, 1 - f.bottom) / f.height, -.15f, .12f) }

/** Where people stand in the frame, from the rules' own ideas. */
fun framingOf(plan: PeoplePlan): Int = when {
    plan.ideas.isEmpty() -> if (plan.hint != null) 20 else 100
    plan.ideas.any { it.good } -> 100
    else -> plan.ideas.maxOf { 100 - hypot(it.x - .5f, it.y - .5f) * 250 - log2(max(1f, it.zoom)) * 45 }.coerceIn(0f, 100f).roundToInt()
}

/** Remembers how sharp each face was and how open its eyes were, because both only compare a person with themselves. Pure. */
class ShotJudge {
    private class Best(var open: Float, var sharp: Float)
    private val best = HashMap<Int, Best>()

    /**
     * @param faces the people the photo is about, empty for a thing
     * @param around how bright it is beside the faces, 0 to 255
     * @param lean how far the phone leans to one side, in degrees. Null if it lies flat or nobody knows
     * @param speed how fast the phone turns, in radians a second
     */
    fun score(faces: List<Face>, framing: Int?, around: Float, lean: Float?, speed: Float): ShotScore {
        faces.forEach { f -> best.getOrPut(f.id) { Best(0f, 0f) }.let { it.open = max(it.open * .995f, f.open); it.sharp = max(it.sharp * .99f, f.sharp) } }
        if (best.size > 40) best.clear()
        val parts = LinkedHashMap<Part, Int>()
        fun worst(part: Part, of: (Face) -> Int?) { faces.mapNotNull(of).minOrNull()?.let { parts[part] = it } }
        if (faces.isNotEmpty()) parts[Part.Inside] = insideOf(faces)
        if (framing != null) parts[Part.Framing] = framing
        // Leaning a lot is meant.
        if (lean != null && abs(lean) < 25) parts[Part.Level] = grade(abs(lean), 9f, 1.5f)
        worst(Part.Light) { lightOn(it.light, around) }
        // Dark glasses look like closed eyes all the time, so they only compare with themselves.
        worst(Part.Eyes) { f -> if (f.open < 0) null else grade(f.open / max(best[f.id]?.open ?: f.open, .01f), .35f, .75f) }
        worst(Part.Sharp) { f -> if (f.sharp < 0) null else min(grade(f.sharp, .008f, .026f), grade(f.sharp / max(best[f.id]?.sharp ?: f.sharp, .001f), .3f, .7f)) }
        parts[Part.Steady] = grade(speed, .13f, .03f)
        return ShotScore.of(parts)
    }

    fun clear() = best.clear()

    /** A dark face counts as badly lit only where the light is behind it. Dark skin is not bad light. */
    private fun lightOn(light: Float, around: Float): Int? = when {
        light < 0 -> null
        light > 215 -> grade(light, 255f, 215f)
        light >= 85 -> 100
        around > light * 1.6f && around > 100 -> grade(light, 25f, 85f)
        else -> grade(light, 10f, 60f)
    }
}
