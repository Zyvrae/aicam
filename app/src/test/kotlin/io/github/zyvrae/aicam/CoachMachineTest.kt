package io.github.zyvrae.aicam

import io.github.zyvrae.aicam.coach.CoachEvent
import io.github.zyvrae.aicam.coach.CoachPhase
import io.github.zyvrae.aicam.coach.CoachResult
import io.github.zyvrae.aicam.coach.CoachState
import io.github.zyvrae.aicam.coach.CoachTarget
import io.github.zyvrae.aicam.coach.CoachTuning
import io.github.zyvrae.aicam.coach.directionWords
import io.github.zyvrae.aicam.coach.on
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CoachMachineTest {
    private val target = listOf(CoachTarget(.3f, .4f, 2f, "Lighthouse", "Hold here"), CoachTarget(.5f, .5f, 1f, "Sea", null))
    private val guiding = CoachState(CoachPhase.Guiding, target)
    private val ready = CoachState(CoachPhase.Ready, target)
    private fun at(dp: Float, ms: Long, inView: Boolean = true) = CoachEvent.Distance(dp, ms, inView)
    private fun CoachState.after(vararg events: CoachEvent) = events.fold(this) { s, e -> s.on(e) }

    @Test fun `a whole run ends ready`() {
        val phases = listOf(
            CoachEvent.Find, CoachEvent.Answered(CoachResult.Found(target)), CoachEvent.Gathered,
            at(90f, 0), at(40f, 100), at(6f, 200), at(6f, 600), CoachEvent.Zoomed,
        ).runningFold(CoachState()) { s, e -> s.on(e) }.map { it.phase }
        assertEquals(
            listOf(
                CoachPhase.Idle, CoachPhase.Scanning, CoachPhase.Gathering, CoachPhase.Guiding, CoachPhase.Guiding,
                CoachPhase.Almost, CoachPhase.Almost, CoachPhase.Merged, CoachPhase.Ready,
            ), phases,
        )
    }

    @Test fun `passing through quickly does not merge`() =
        assertEquals(CoachPhase.Almost, guiding.after(at(5f, 0), at(5f, 200), at(30f, 250), at(5f, 300), at(5f, 640)).phase)

    @Test fun `staying together merges, exactly when the hold is over`() {
        assertEquals(CoachPhase.Almost, guiding.after(at(5f, 1000), at(9f, 1349)).phase)
        assertEquals(CoachPhase.Merged, guiding.after(at(5f, 1000), at(9f, 1350)).phase)
    }

    @Test fun `tuning changes the distance and the hold`() {
        val wide = CoachTuning(mergeAt = 40f, holdMs = 0)
        assertEquals(CoachPhase.Merged, guiding.on(at(35f, 0), wide).phase)
        assertEquals(CoachPhase.Almost, guiding.on(at(35f, 0)).phase)
    }

    @Test fun `ready and merged survive a small drift`() = listOf(CoachPhase.Merged, CoachPhase.Ready).forEach {
        assertEquals(it, CoachState(it, target).after(at(20f, 0), at(39f, 50)).phase)
    }

    @Test fun `ready and merged go back to guiding when the frames drift apart`() = listOf(CoachPhase.Merged, CoachPhase.Ready).forEach {
        val after = CoachState(it, target).after(at(41f, 0))
        assertEquals(CoachPhase.Guiding, after.phase)
        assertEquals(target[0], after.target)
    }

    @Test fun `losing the subject says so from every tracking state`() =
        listOf(CoachPhase.Guiding, CoachPhase.Almost, CoachPhase.Merged, CoachPhase.Ready).forEach {
            assertEquals(CoachPhase.Lost, CoachState(it, target).on(at(300f, 0, inView = false)).phase)
        }

    @Test fun `a lost subject that returns is guided and can merge again`() {
        val back = ready.after(at(300f, 0, inView = false), at(120f, 100))
        assertEquals(CoachPhase.Guiding, back.phase)
        assertEquals(CoachPhase.Merged, back.after(at(8f, 200), at(8f, 550)).phase)
    }

    @Test fun `an old hold does not count after a drift`() =
        assertNull(guiding.after(at(5f, 0), at(5f, 349), at(70f, 400)).closeSince)

    @Test fun `almost does not flicker at its border`() {
        val almost = guiding.on(at(47f, 0))
        assertEquals(CoachPhase.Almost, almost.on(at(55f, 10)).phase)
        assertEquals(CoachPhase.Guiding, almost.on(at(61f, 10)).phase)
    }

    @Test fun `every answer has its own state`() {
        val scanning = CoachState(CoachPhase.Scanning)
        val answers = mapOf(
            CoachResult.Found(target) to CoachPhase.Gathering, CoachResult.NothingFound() to CoachPhase.NothingFound,
            CoachResult.Offline to CoachPhase.Offline, CoachResult.LimitReached("at 9:00") to CoachPhase.LimitReached, CoachResult.Failed to CoachPhase.Failed,
            CoachResult.TimedOut to CoachPhase.TimedOut, CoachResult.SlowDown to CoachPhase.SlowDown, CoachResult.SwitchedOff to CoachPhase.SwitchedOff,
            CoachResult.Found(emptyList()) to CoachPhase.Failed,
        )
        answers.forEach { (answer, phase) -> assertEquals(phase, scanning.on(CoachEvent.Answered(answer)).phase) }
        assertEquals("at 9:00", scanning.on(CoachEvent.Answered(CoachResult.LimitReached("at 9:00"))).note)
    }

    @Test fun `scanning again works from ready and from every message`() =
        CoachPhase.entries.filter { it == CoachPhase.Ready || it.message }.forEach {
            assertEquals(CoachState(CoachPhase.Scanning), CoachState(it, target).on(CoachEvent.Find))
        }

    @Test fun `cancel and shot return to idle from every phase`() = CoachPhase.entries.forEach { phase ->
        listOf(CoachEvent.Cancel, CoachEvent.Shot).forEach { assertEquals(CoachPhase.Idle, CoachState(phase, target).on(it).phase) }
    }

    @Test fun `a late answer after cancel is ignored`() =
        assertEquals(CoachState(), CoachState().after(CoachEvent.Find, CoachEvent.Cancel, CoachEvent.Answered(CoachResult.Found(target))))

    @Test fun `movement means nothing before there is a subject`() =
        listOf(CoachPhase.Idle, CoachPhase.Scanning, CoachPhase.Gathering, CoachPhase.Offline).forEach {
            assertEquals(it, CoachState(it).on(at(5f, 0, inView = false)).phase)
        }

    @Test fun `directions name one or two ways`() {
        assertEquals("Move right", directionWords(100f, -10f))
        assertEquals("Move left and down", directionWords(-60f, 50f))
        assertEquals("Move up", directionWords(5f, -80f))
    }

    @Test fun `another idea starts guiding again, and comes round`() {
        listOf(CoachPhase.Guiding, CoachPhase.Almost, CoachPhase.Merged, CoachPhase.Ready, CoachPhase.Lost).forEach {
            val next = CoachState(it, target).on(CoachEvent.Next)
            assertEquals(CoachPhase.Guiding, next.phase)
            assertEquals("Sea", next.target?.subject)
            assertEquals("Lighthouse", next.on(CoachEvent.Next).target?.subject)
        }
        val one = CoachState(CoachPhase.Ready, target.take(1))
        assertEquals(one, one.on(CoachEvent.Next))
        assertEquals(CoachState(CoachPhase.Scanning), CoachState(CoachPhase.Scanning).on(CoachEvent.Next))
    }

    @Test fun `a view that is already good is not guided`() {
        val good = CoachState(CoachPhase.Gathering, listOf(CoachTarget(.5f, .5f, 1f, "Sea", null, good = true)))
        assertEquals(CoachPhase.Ready, good.after(CoachEvent.Gathered, CoachEvent.Zoomed).phase)
    }
}
