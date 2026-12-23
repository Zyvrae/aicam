package io.github.zyvrae.aicam

import androidx.compose.ui.geometry.Rect
import io.github.zyvrae.aicam.coach.AutoMoment
import io.github.zyvrae.aicam.coach.AutoShutter
import io.github.zyvrae.aicam.coach.Face
import io.github.zyvrae.aicam.coach.FaceTracker
import io.github.zyvrae.aicam.coach.PeopleFraming
import io.github.zyvrae.aicam.coach.PeopleLight
import io.github.zyvrae.aicam.coach.bestOf
import io.github.zyvrae.aicam.coach.peopleTip
import io.github.zyvrae.aicam.engine.LumaGrid
import io.github.zyvrae.aicam.engine.live.placeOnSensor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.min

/** A face with its middle at [x], [y] and this [height], in a 3:4 view. */
fun face(x: Float, y: Float, height: Float, turn: Float = 0f, light: Float = 130f, open: Float = 1f, sharp: Float = 1f, id: Int = 1): Face {
    val w = height * .8f / .75f
    return Face(x - w / 2, y - height / 2, x + w / 2, y + height / 2, .9f, turn, y - height * .1f, light, open, sharp, id)
}

class PeopleTest {
    private fun plan(vararg f: Face, most: Float = 2f, subject: Int? = null, busier: Float = 0f) = PeopleFraming.plan(f.toList(), .75f, { min(it, most) }, subject, busier)

    @Test fun `one person who sits well is left alone`() {
        val p = plan(face(.5f, .36f, .17f))
        assertTrue(p.good); assertNull(p.hint)
    }

    @Test fun `eyes come up to about a third`() {
        val low = plan(face(.5f, .7f, .2f)).ideas.first()
        assertTrue("look down, so the face rises", low.y > .55f)
        val high = plan(face(.5f, .1f, .16f)).ideas.first()
        assertTrue("room above the head", high.y < .5f)
    }

    @Test fun `someone who looks aside has room there`() {
        val right = plan(face(.5f, .4f, .06f, turn = .8f)).ideas.first { it.zoom > 1 }
        val left = plan(face(.5f, .4f, .06f, turn = -.8f)).ideas.first { it.zoom > 1 }
        assertTrue(right.x > .5f && left.x < .5f)
    }

    @Test fun `half a face says which way to move`() {
        assertTrue(plan(face(.02f, .4f, .2f)).ideas.first().let { it.x < .5f && it.zoom == 1f })
        assertTrue(plan(face(.4f, .4f, .2f), face(.99f, .4f, .2f, id = 2)).ideas.first().let { it.x > .5f && it.subject == "Someone is cut off" })
        val both = plan(face(.02f, .4f, .2f), face(.98f, .4f, .2f, id = 2))
        assertEquals("Step back a little", both.hint); assertTrue(both.ideas.isEmpty())
    }

    @Test fun `every face of a group is inside every idea, wherever they stand`() {
        val r = kotlin.random.Random(7)
        repeat(3_000) {
            val h = .03f + r.nextFloat() * .15f
            val all = List(2 + r.nextInt(5)) { i -> face(.12f + r.nextFloat() * .76f, .2f + r.nextFloat() * .4f, h * (.75f + r.nextFloat() * .25f), id = i + 1) }
            PeopleFraming.plan(all, .75f, { min(it, 3f) }).ideas.forEach { c ->
                val k = .5f / c.zoom
                all.forEach { f -> assertTrue("$c $f", f.left >= c.x - k - .001f && f.right <= c.x + k + .001f && f.top >= c.y - k - .001f && f.bottom <= c.y + k + .001f) }
            }
        }
    }

    @Test fun `a family far away keeps the view, and closer is the other idea`() {
        val p = plan(face(.45f, .55f, .05f), face(.55f, .56f, .05f, id = 2), face(.62f, .57f, .045f, id = 3))
        assertEquals(listOf("Family and view", "Closer"), p.ideas.map { it.subject })
        assertEquals("no zoom for the view", 1f, p.ideas[0].zoom)
        assertTrue(p.ideas[1].zoom > 1.3f)
    }

    @Test fun `never closer than the photo allows`() = assertTrue(plan(face(.5f, .5f, .05f), most = 1.5f).ideas.all { it.zoom <= 1.5f })

    @Test fun `the one the user tapped wins`() {
        val a = face(.3f, .4f, .2f); val b = face(.75f, .4f, .08f, id = 2)
        assertEquals(listOf(1), PeopleFraming.main(listOf(a, b)).map { it.id })
        assertEquals(listOf(2), PeopleFraming.main(listOf(a, b), 2).map { it.id })
        assertTrue(plan(a, b, subject = 2).ideas.first { it.zoom > 1 }.x > .55f)
    }

    @Test fun `a face missed once does not jump or vanish`() {
        val t = FaceTracker()
        t.update(listOf(face(.5f, .4f, .2f)), 0)
        val id = t.update(listOf(face(.5f, .4f, .2f)), 100).single().id
        val missed = t.update(emptyList(), 200).single()
        assertEquals(id, missed.id); assertEquals(.5f, missed.x, .001f)
        val back = t.update(listOf(face(.53f, .4f, .2f)), 300).single()
        assertEquals("the same person", id, back.id)
        assertTrue("softly", back.x in .5f.. .53f)
        assertTrue("gone for good", t.update(emptyList(), 1_500).isEmpty())
    }

    @Test fun `the phone's own movement moves everyone at once`() {
        val t = FaceTracker()
        repeat(2) { t.update(listOf(face(.5f, .4f, .2f)), it * 100L) }
        assertEquals(.3f, t.update(emptyList(), 200, dx = -.2f).single().x, .001f)
    }

    @Test fun `two people side by side keep their places`() {
        val t = FaceTracker()
        val ids = (0..1).map { t.update(listOf(face(.4f, .4f, .2f), face(.62f, .4f, .2f)), it * 100L) }.last().sortedBy { it.x }.map { it.id }
        assertEquals(ids, t.update(listOf(face(.64f, .4f, .2f), face(.42f, .4f, .2f)), 200).sortedBy { it.x }.map { it.id })
    }

    // ---- Auto shutter ----

    private fun run(a: AutoShutter, from: Long, to: Long, m: (Long) -> AutoMoment): Long? { for (t in from..to step 33) if (a.update(m(t), t)) return t; return null }

    @Test fun `it fires once after about a second of calm`() {
        val a = AutoShutter()
        val at = run(a, 0, 5_000) { AutoMoment(true, .02f) }!!
        assertTrue("$at", at in 1_250..1_450)
        a.rest(at)
        assertNull("not again at once", run(a, at, at + 2_400) { AutoMoment(true, .02f) })
    }

    @Test fun `movement starts it over, and nothing happens unless all is right`() {
        val a = AutoShutter()
        assertNull(run(a, 0, 6_000) { AutoMoment(true, if (it % 1_000 < 40) .5f else .02f) })
        assertNull(run(a, 6_000, 12_000) { AutoMoment(false, 0f) })
        assertEquals(0f, a.progress)
        assertNull("a shaking hand", run(a, 12_000, 18_000) { AutoMoment(true, .1f) })
    }

    @Test fun `it waits for open eyes and a sharp face, but not for ever`() {
        fun people(open: Float, sharp: Float) = AutoMoment(true, .01f, listOf(face(.5f, .4f, .2f, open = open, sharp = sharp)))
        val blink = run(AutoShutter(), 0, 9_000) { t -> people(if (t in 800..2_500) .2f else 1f, 1f) }!!
        assertTrue("$blink", blink > 2_500)
        val blur = run(AutoShutter(), 0, 9_000) { t -> people(1f, if (t in 800..2_000) .1f else 1f) }!!
        assertTrue("$blur", blur in 2_001..2_100)
        val glasses = run(AutoShutter(), 0, 9_000) { t -> people(if (t < 100) 1f else .3f, 1f) }!!
        assertTrue("$glasses", glasses in 2_500..5_500)
    }

    @Test fun `the best of a burst has most eyes open, then is the sharpest`() {
        fun a(open: Float, sharp: Float = 1f) = face(.3f, .4f, .2f, open = open, sharp = sharp)
        fun b(open: Float, sharp: Float = 1f) = face(.7f, .4f, .2f, open = open, sharp = sharp)
        assertEquals(1, bestOf(listOf(listOf(a(1f), b(.2f)), listOf(a(1f), b(1f)), listOf(a(.1f), b(1f)))))
        assertEquals(2, bestOf(listOf(listOf(a(1f, .4f)), listOf(a(1f, .6f)), listOf(a(1f, 1f)))))
        assertEquals("nobody missing", 0, bestOf(listOf(listOf(a(1f, .7f), b(1f, .7f)), listOf(a(1f)))))
        assertEquals(0, bestOf(listOf(emptyList(), emptyList())))
        assertEquals(0, bestOf(emptyList()))
    }

    // ---- Light ----

    private fun light(face: Float, around: Float, burnt: Float = 0f): Int {
        val l = PeopleLight(1 / 6f)
        // The picture answers: every step makes everything brighter.
        repeat(60) { val gain = Math.pow(2.0, l.steps / 6.0 * .8).toFloat(); l.update(listOf(face(.5f, .4f, .2f, light = minOf(255f, face * gain))), minOf(255f, around * gain), burnt, it * 400L) }
        return l.steps
    }

    @Test fun `faces against the light are lifted, within bounds`() {
        assertTrue(light(30f, 200f) in 5..10)
        assertTrue("the sky still counts", light(20f, 220f, burnt = .5f) <= 6)
    }

    @Test fun `dark skin is never brightened for being dark`() {
        assertEquals(0, light(45f, 90f)); assertEquals(0, light(35f, 60f)); assertEquals(0, light(70f, 160f))
    }

    @Test fun `washed out faces are lowered and nobody means no change`() {
        assertTrue(light(235f, 120f) < 0)
        val l = PeopleLight(1 / 6f)
        repeat(9) { l.update(listOf(face(.5f, .4f, .2f, light = 20f)), 220f, 0f, it * 400L) }
        assertTrue(l.steps > 0)
        repeat(20) { l.update(emptyList(), 220f, 0f, 9_000 + it * 400L) }
        assertEquals(0, l.steps)
    }

    // ---- Hints ----

    @Test fun `one hint at a time, the most important first`() {
        val f = listOf(face(.5f, .4f, .2f, light = 20f))
        assertEquals("Hold the phone level", peopleTip(f, 8f, .4f, true))
        assertEquals("Hold the phone lower", peopleTip(f, 1f, .4f, true))
        assertEquals("Turn them towards the light", peopleTip(f, 1f, .8f, true))
        assertNull(peopleTip(f, 1f, .8f)); assertNull(peopleTip(emptyList(), 20f))
        assertNull("on its side on purpose", peopleTip(f, 60f))
    }

    @Test fun `a horizon is a long level edge`() {
        val sea = LumaGrid(48, 64).apply { for (y in 0 until 64) for (x in 0 until 48) cells[y * 48 + x] = (if (y < 26) 200 else 90).toByte() }
        assertEquals(26f / 64, sea.edgeNear(.42f)!!, .03f)
        assertNull("not there", sea.edgeNear(.7f))
        val crowd = LumaGrid(48, 64).apply { val r = kotlin.random.Random(2); for (i in cells.indices) cells[i] = r.nextInt(256).toByte() }
        assertNull(crowd.edgeNear(.42f))
    }

    // ---- Focus ----

    @Test fun `a place on the screen is found on the sensor`() {
        val r = Rect(.1f, .2f, .3f, .4f)
        fun same(a: Rect, b: Rect) { assertEquals(a.left, b.left, .001f); assertEquals(a.top, b.top, .001f); assertEquals(a.right, b.right, .001f); assertEquals(a.bottom, b.bottom, .001f) }
        same(Rect(.2f, .7f, .4f, .9f), placeOnSensor(r, 90, false))
        same(Rect(.6f, .1f, .8f, .3f), placeOnSensor(r, 270, false))
        same(Rect(.6f, .7f, .8f, .9f), placeOnSensor(r, 270, true))
        same(r, placeOnSensor(r, 0, false))
        assertFalse(placeOnSensor(r, 180, false) == r)
        assertNotNull(placeOnSensor(r, 180, true))
    }
}
