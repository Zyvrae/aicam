package io.github.zyvrae.aicam.coach

import kotlin.math.abs

/** Where the photo is, in scene units. [subject] and [tip] are null when nothing may be named, as over a live camera. */
data class CoachTarget(val x: Float, val y: Float, val size: Float, val subject: String?, val tip: String?)

enum class CoachPhase { Idle, Scanning, Gathering, Guiding, Almost, Merged, Ready }

data class CoachState(val phase: CoachPhase = CoachPhase.Idle, val target: CoachTarget? = null) {
    val active get() = phase != CoachPhase.Idle
    /** The ghost is on screen and the user is moving towards it. */
    val aligning get() = phase == CoachPhase.Guiding || phase == CoachPhase.Almost
}

sealed interface CoachEvent {
    data object Find : CoachEvent
    data object Cancel : CoachEvent
    data class Found(val target: CoachTarget) : CoachEvent
    data object Gathered : CoachEvent
    /** Distance between the two frames, in dp. */
    data class Distance(val dp: Float) : CoachEvent
    data object Zoomed : CoachEvent
    data object Shot : CoachEvent
}

const val AlmostAt = 48f
/** Further out than [AlmostAt], so the state does not flicker at the border. */
const val AlmostLost = 60f
const val MergeAt = 10f

/** The whole coach. Pure, so it can be tested without a phone. An event that makes no sense in a state changes nothing. */
fun CoachState.on(event: CoachEvent): CoachState = when (event) {
    CoachEvent.Find -> if (phase == CoachPhase.Idle) CoachState(CoachPhase.Scanning) else this
    CoachEvent.Cancel, CoachEvent.Shot -> CoachState()
    is CoachEvent.Found -> if (phase == CoachPhase.Scanning) CoachState(CoachPhase.Gathering, event.target) else this
    CoachEvent.Gathered -> if (phase == CoachPhase.Gathering) copy(phase = CoachPhase.Guiding) else this
    is CoachEvent.Distance -> when {
        !aligning -> this
        event.dp <= MergeAt -> copy(phase = CoachPhase.Merged)
        event.dp <= AlmostAt -> copy(phase = CoachPhase.Almost)
        event.dp > AlmostLost -> copy(phase = CoachPhase.Guiding)
        else -> this
    }
    CoachEvent.Zoomed -> if (phase == CoachPhase.Merged) copy(phase = CoachPhase.Ready) else this
}

/** Which way to move the phone. [dx] and [dy] point from the fixed frame to the ghost, y down. */
fun directionWords(dx: Float, dy: Float): String {
    val side = if (dx > 0) "right" else "left"
    val height = if (dy > 0) "down" else "up"
    return when {
        abs(dy) < abs(dx) * .3f -> "Move $side"
        abs(dx) < abs(dy) * .3f -> "Move $height"
        else -> "Move $side and $height"
    }
}
