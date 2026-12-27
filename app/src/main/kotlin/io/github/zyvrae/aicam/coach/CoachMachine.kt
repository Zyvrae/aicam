package io.github.zyvrae.aicam.coach

import kotlin.math.abs

/**
 * One photo to take. [x] and [y] are the middle of the crop as shares of the picture the coach saw, and [zoom] is how
 * much closer than that picture it is. [good] means the view as it was is already that photo.
 */
data class CoachTarget(val x: Float, val y: Float, val zoom: Float, val subject: String?, val tip: String?, val good: Boolean = false,
    /** What the scan says the picture shows and how it feels. The phone picks Looks from these. */
    val scene: String? = null, val mood: String? = null,
    /** Why this is a good photo, in the service's own short words. */
    val reason: String? = null,
    /** Where the subject is and what it is, if the scan said so. */
    val thing: Thing? = null,
    /** The phone chose this framing itself, for a subject the scan found. */
    val own: Boolean = false,
)

/** What the coach can answer. */
sealed interface CoachResult {
    /** Best first, never empty. */
    data class Found(val ideas: List<CoachTarget>) : CoachResult
    data class NothingFound(val tip: String? = null) : CoachResult
    data object Offline : CoachResult
    /** [again] says in words when it works again, such as "tomorrow at 9:00". */
    data class LimitReached(val again: String) : CoachResult
    data object Failed : CoachResult
    data object TimedOut : CoachResult
    /** Too many scans in a minute. */
    data object SlowDown : CoachResult
    data object SwitchedOff : CoachResult
}

enum class CoachPhase {
    Idle, Scanning, Gathering, Guiding, Almost, Merged, Ready, Lost, NothingFound, Offline, LimitReached, Failed, TimedOut, SlowDown, SwitchedOff;

    /** The coach has a subject and follows it. */
    val tracking get() = this in Guiding..Lost
    /** The two frames are apart and shown as two. */
    val aligning get() = this == Guiding || this == Almost
    val merged get() = this == Merged || this == Ready
    /** An answer without a photo in it. Goes away by itself. */
    val message get() = this >= NothingFound
}

/** Distances are in dp as seen before the coach zooms in, so they mean the same in every phase. */
data class CoachTuning(
    val mergeAt: Float = 16f,
    /** How long the frames must stay within [mergeAt]. A shaking hand only passes through. */
    val holdMs: Long = 350,
    /** How far they may drift once merged. Larger than [mergeAt], so breathing does not undo the merge. */
    val apartAt: Float = 40f,
) {
    val almostAt get() = maxOf(48f, mergeAt * 2)
    /** Further out than [almostAt], so the words do not flicker at the border. */
    val almostLost get() = almostAt + 12f
}

data class CoachState(
    val phase: CoachPhase = CoachPhase.Idle, val ideas: List<CoachTarget> = emptyList(), val index: Int = 0,
    /** When the frames came together, while they still are. */
    val closeSince: Long? = null,
    /** The AI's advice when it found nothing, or when a used up limit is back. */
    val note: String? = null,
    /** From the people rules on this phone, not from a scan. */
    val local: Boolean = false,
) {
    val target get() = ideas.getOrNull(index)
    val active get() = phase != CoachPhase.Idle
}

sealed interface CoachEvent {
    data object Find : CoachEvent
    data object Cancel : CoachEvent
    data class Answered(val result: CoachResult) : CoachEvent
    data object Gathered : CoachEvent
    /** The AI's answer came after the phone had shown its own. */
    data class Better(val ideas: List<CoachTarget>) : CoachEvent
    /** Show the next idea from the same scan. After the last comes the first. */
    data object Next : CoachEvent
    /** Sent steadily while tracking. [inView] is whether the middle of the subject is on screen. */
    data class Distance(val dp: Float, val atMs: Long, val inView: Boolean = true) : CoachEvent
    data object Zoomed : CoachEvent
    /** The phone found a better photo of the people in view, or measured the one it shows again. Never disturbs a scan. */
    data class People(val ideas: List<CoachTarget>, val index: Int = 0) : CoachEvent
    data object Shot : CoachEvent
}

/** The whole coach. Pure, so it can be tested without a phone. An event that makes no sense in a state changes nothing. */
fun CoachState.on(event: CoachEvent, tuning: CoachTuning = CoachTuning()): CoachState = when (event) {
    CoachEvent.Find -> if (phase == CoachPhase.Idle || phase == CoachPhase.Ready || phase.message || local) CoachState(CoachPhase.Scanning) else this
    CoachEvent.Cancel, CoachEvent.Shot -> if (active) CoachState() else this
    is CoachEvent.Answered -> if (phase != CoachPhase.Scanning) this else when (val r = event.result) {
        is CoachResult.Found -> if (r.ideas.isEmpty()) CoachState(CoachPhase.Failed) else CoachState(CoachPhase.Gathering, r.ideas)
        is CoachResult.NothingFound -> CoachState(CoachPhase.NothingFound, note = r.tip)
        CoachResult.Offline -> CoachState(CoachPhase.Offline)
        is CoachResult.LimitReached -> CoachState(CoachPhase.LimitReached, note = r.again)
        CoachResult.Failed -> CoachState(CoachPhase.Failed)
        CoachResult.TimedOut -> CoachState(CoachPhase.TimedOut)
        CoachResult.SlowDown -> CoachState(CoachPhase.SlowDown)
        CoachResult.SwitchedOff -> CoachState(CoachPhase.SwitchedOff)
    }
    // A view that is already good needs no guiding.
    CoachEvent.Gathered -> if (phase == CoachPhase.Gathering) copy(phase = if (target?.good == true) CoachPhase.Merged else CoachPhase.Guiding) else this
    is CoachEvent.Better -> when {
        event.ideas.isEmpty() || local -> this
        phase == CoachPhase.Gathering -> copy(ideas = event.ideas)
        !phase.tracking -> this
        // The same photo again: nothing jumps.
        target?.let { it.good == event.ideas[0].good && abs(it.x - event.ideas[0].x) + abs(it.y - event.ideas[0].y) < .06f && it.zoom / event.ideas[0].zoom in .9f..1.1f } == true -> copy(ideas = event.ideas, index = 0)
        // The user has just lined this one up. The others wait behind it.
        phase.merged && target?.good == false -> copy(ideas = listOf(target!!) + event.ideas.take(2), index = 0)
        else -> CoachState(CoachPhase.Gathering, event.ideas)
    }
    CoachEvent.Next -> if (phase.tracking && ideas.size > 1) CoachState(CoachPhase.Guiding, ideas, (index + 1) % ideas.size, local = local) else this
    is CoachEvent.Distance -> moved(event, tuning)
    is CoachEvent.People -> when {
        event.ideas.isEmpty() -> this
        // After a scan without an answer, the phone's own framing is better than nothing.
        phase == CoachPhase.Idle || phase.message || local && phase.merged -> CoachState(CoachPhase.Guiding, event.ideas, event.index, local = true)
        local -> copy(ideas = event.ideas, index = event.index.coerceIn(event.ideas.indices))
        else -> this
    }
    CoachEvent.Zoomed -> if (phase == CoachPhase.Merged) copy(phase = CoachPhase.Ready) else this
}

private fun CoachState.moved(e: CoachEvent.Distance, t: CoachTuning): CoachState {
    fun to(next: CoachPhase, since: Long? = null) = if (phase == next && closeSince == since) this else copy(phase = next, closeSince = since)
    return when {
        !phase.tracking -> this
        !e.inView -> to(CoachPhase.Lost)
        phase.merged -> if (e.dp > t.apartAt) to(CoachPhase.Guiding) else this
        phase == CoachPhase.Lost -> to(CoachPhase.Guiding)
        e.dp <= t.mergeAt -> {
            val since = closeSince ?: e.atMs
            if (e.atMs - since >= t.holdMs) to(CoachPhase.Merged) else to(CoachPhase.Almost, since)
        }
        e.dp <= t.almostAt -> to(CoachPhase.Almost)
        e.dp > t.almostLost -> to(CoachPhase.Guiding)
        else -> to(phase)
    }
}

/** Which way to move the phone. [dx] and [dy] point from the fixed frame to the ghost, y down. */
fun directionWords(dx: Float, dy: Float, verb: String = "Move"): String {
    val side = if (dx > 0) "right" else "left"
    val height = if (dy > 0) "down" else "up"
    return when {
        abs(dy) < abs(dx) * .3f -> "$verb $side"
        abs(dx) < abs(dy) * .3f -> "$verb $height"
        else -> "$verb $side and $height"
    }
}
