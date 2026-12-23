package io.github.zyvrae.aicam

import io.github.zyvrae.aicam.coach.CoachEvent
import io.github.zyvrae.aicam.coach.CoachPhase
import io.github.zyvrae.aicam.coach.CoachState
import io.github.zyvrae.aicam.coach.CoachTarget
import io.github.zyvrae.aicam.coach.directionWords
import io.github.zyvrae.aicam.coach.on
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CoachMachineTest {
    private val target = CoachTarget(1f, 2f, 212f, "Lighthouse", "Hold here")
    private fun run(vararg events: CoachEvent) = events.fold(CoachState()) { s, e -> s.on(e) }
    private val guiding = arrayOf(CoachEvent.Find, CoachEvent.Found(target), CoachEvent.Gathered)

    @Test fun `a whole run ends ready`() {
        val phases = (guiding.toList() + listOf(CoachEvent.Distance(90f), CoachEvent.Distance(40f), CoachEvent.Distance(6f), CoachEvent.Zoomed))
            .runningFold(CoachState()) { s, e -> s.on(e) }.map { it.phase }
        assertEquals(
            listOf(CoachPhase.Idle, CoachPhase.Scanning, CoachPhase.Gathering, CoachPhase.Guiding, CoachPhase.Guiding, CoachPhase.Almost, CoachPhase.Merged, CoachPhase.Ready),
            phases,
        )
    }

    @Test fun `almost does not flicker at its border`() {
        val almost = run(*guiding, CoachEvent.Distance(47f))
        assertEquals(CoachPhase.Almost, almost.on(CoachEvent.Distance(55f)).phase)
        assertEquals(CoachPhase.Guiding, almost.on(CoachEvent.Distance(61f)).phase)
    }

    @Test fun `cancel and shot return to idle from every phase`() {
        CoachPhase.entries.forEach { phase ->
            listOf(CoachEvent.Cancel, CoachEvent.Shot).forEach {
                val after = CoachState(phase, target).on(it)
                assertEquals(CoachPhase.Idle, after.phase)
                assertNull(after.target)
            }
        }
    }

    @Test fun `a late answer after cancel is ignored`() =
        assertEquals(CoachPhase.Idle, run(CoachEvent.Find, CoachEvent.Cancel, CoachEvent.Found(target)).phase)

    @Test fun `merged does not come apart when the phone moves`() =
        assertEquals(CoachPhase.Merged, run(*guiding, CoachEvent.Distance(5f), CoachEvent.Distance(200f)).phase)

    @Test fun `directions name one or two ways`() {
        assertEquals("Move right", directionWords(100f, -10f))
        assertEquals("Move left and down", directionWords(-60f, 50f))
        assertEquals("Move up", directionWords(5f, -80f))
    }
}
