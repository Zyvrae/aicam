package io.github.zyvrae.aicam.coach

import kotlin.math.abs

/** Where the photo is, in scene units. [subject] and [tip] are null when nothing may be named, as over a live camera. */
data class CoachTarget(val x: Float, val y: Float, val size: Float, val subject: String?, val tip: String?)

/** What the coach can answer. */
sealed interface CoachResult {
    data class Found(val target: CoachTarget) : CoachResult
    data object NothingFound : CoachResult
    data object Offline : CoachResult
    /** [again] says in words when it works again, such as "tomorrow at 9:00". */
    data class LimitReached(val again: String) : CoachResult
    data object Failed : CoachResult
}

enum class CoachPhase {
    Idle, Scanning, Gathering, Guiding, Almost, Merged, Ready, Lost, NothingFound, Offline, LimitReached, Failed;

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
    val phase: CoachPhase = CoachPhase.Idle, val target: CoachTarget? = null,
    /** When the frames came together, while they still are. */
    val closeSince: Long? = null,
    val again: String? = null,
) {
    val active get() = phase != CoachPhase.Idle
}

sealed interface CoachEvent {
    data object Find : CoachEvent
    data object Cancel : CoachEvent
    data class Answered(val result: CoachResult) : CoachEvent
    data object Gathered : CoachEvent
    /** Sent steadily while tracking. [inView] is whether the middle of the subject is on screen. */
    data class Distance(val dp: Float, val atMs: Long, val inView: Boolean = true) : CoachEvent
    data object Zoomed : CoachEvent
    data object Shot : CoachEvent
}

/** The whole coach. Pure, so it can be tested without a phone. An event that makes no sense in a state changes nothing. */
fun CoachState.on(event: CoachEvent, tuning: CoachTuning = CoachTuning()): CoachState = when (event) {
    CoachEvent.Find -> if (phase == CoachPhase.Idle || phase == CoachPhase.Ready || phase.message) CoachState(CoachPhase.Scanning) else this
    CoachEvent.Cancel, CoachEvent.Shot -> if (active) CoachState() else this
    is CoachEvent.Answered -> if (phase != CoachPhase.Scanning) this else when (val r = event.result) {
        is CoachResult.Found -> CoachState(CoachPhase.Gathering, r.target)
        CoachResult.NothingFound -> CoachState(CoachPhase.NothingFound)
        CoachResult.Offline -> CoachState(CoachPhase.Offline)
        is CoachResult.LimitReached -> CoachState(CoachPhase.LimitReached, again = r.again)
        CoachResult.Failed -> CoachState(CoachPhase.Failed)
    }
    CoachEvent.Gathered -> if (phase == CoachPhase.Gathering) copy(phase = CoachPhase.Guiding) else this
    is CoachEvent.Distance -> moved(event, tuning)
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
