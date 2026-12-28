package io.github.zyvrae.aicam

import io.github.zyvrae.aicam.coach.Best
import io.github.zyvrae.aicam.coach.BurstWatch
import io.github.zyvrae.aicam.coach.Face
import io.github.zyvrae.aicam.coach.PeoplePick
import io.github.zyvrae.aicam.coach.Pick
import io.github.zyvrae.aicam.coach.fireworks
import io.github.zyvrae.aicam.engine.LumaGrid
import io.github.zyvrae.aicam.engine.finish.ArrayPixels
import io.github.zyvrae.aicam.engine.finish.Edit
import io.github.zyvrae.aicam.engine.finish.Finish
import java.util.Random
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoPhotosTest {
    private val w = 300; private val h = 400
    /** A night sky with grain and a lit street, and a burst of [size] pixels with thin trails. */
    private fun night(size: Int, colour: Int = 0xFF5030, core: Int = 0): ArrayPixels {
        val r = Random(3); val p = ArrayPixels(w, h, IntArray(w * h) { i -> val v = (9 + r.nextGaussian() * 3).toInt().coerceIn(0, 40); val y = i / w; val lamp = y > 350 && i % w % 60 < 5; if (lamp) -0x1000000 or 0xFFE0B0 else -0x1000000 or v * 0x10101 })
        for (k in 0 until 48) for (d in size / 5 until size) { val a = k * 6.283 / 48; val x = (150 + cos(a) * d).toInt(); val y = (150 + sin(a) * d).toInt(); if (x in 0 until w && y in 0 until h) p.all[y * w + x] = -0x1000000 or colour }
        for (y in 150 - core until 150 + core) for (x in 150 - core until 150 + core) if ((x - 150) * (x - 150) + (y - 150) * (y - 150) < core * core) p.all[y * w + x] = -1
        return p
    }

    @Test fun `a big coloured burst beats a small one, a burnt one and a sky without any`() {
        val none = fireworks(night(0)); val small = fireworks(night(35)); val big = fireworks(night(125)); val burnt = fireworks(night(125, core = 90))
        println("fireworks: none $none, small $small, big $big, burnt $burnt")
        assertEquals(0f, none, 0f); assertTrue(small > 0 && big > small + 15 && big > burnt + 10)
        assertEquals("by day there are none", 0f, fireworks(ArrayPixels(w, h, IntArray(w * h) { -0x1000000 or 0xB0C0E0 })), 0f)
    }

    @Test fun `it goes off with a burst, not with lamps, a slow change or grain`() {
        val watch = BurstWatch(); val r = Random(1); var t = 0L
        fun see(sky: Int, burst: Int = 0): Boolean { t += 66; return watch.see(LumaGrid(48, 64).apply { for (i in cells.indices) cells[i] = (if (i % 97 < 3) 230 else if (i / 48 < 40 && i % 5 < burst) 200 else sky + r.nextInt(12)).toByte() }, t) }
        repeat(60) { assertFalse("frame $it", see(8)) }
        repeat(60) { assertFalse(see(8 + it / 3)) }
        assertTrue("the first or second frame of a burst", see(12, 1) || see(12, 2))
        watch.rest(t, 1_000); assertFalse(see(12, 3))
        repeat(40) { see(10) }
        assertTrue("and the next one", see(12, 2))
    }

    @Test fun `only the best of one moment and only the best few stay`() {
        val best = Best(3)
        fun put(id: String, score: Float, group: Int) = Pick(id, score, null, group).let { if (best.wants(it)) best.put(it) else listOf(id) }
        assertEquals(emptyList<String>(), put("a", 50f, 1)); assertEquals("worse, same moment", listOf("b"), put("b", 40f, 1)); assertEquals(listOf("a"), put("c", 60f, 1))
        put("d", 20f, 2); put("e", 30f, 3)
        assertEquals("the weakest goes", listOf("d"), put("f", 45f, 4)); assertEquals(listOf("g"), put("g", 10f, 5)); assertEquals(3, best.size); assertEquals("c", best.top?.id)
    }

    @Test fun `blurred ones and closed eyes go`() {
        val p = PeoplePick(); fun face(open: Float) = listOf(Face(.4f, .3f, .6f, .5f, open = open))
        assertEquals(0f, p.score(emptyList(), 10f, 80), 0f)
        repeat(4) { assertTrue(p.score(face(1f), 10f, 80) > 0) }
        assertEquals("closed", 0f, p.score(face(.2f), 10f, 80), 0f); assertEquals("blurred", 0f, p.score(face(1f), 4f, 80), 0f); assertTrue(p.score(face(.9f), 9f, 80) > 0)
    }

    @Test fun `the sky gets black, and no spark is lost`() {
        val p = night(125); for (i in 0 until 40) p.all[(20 + i * 7) * w + 11 + i * 3] = -0x1000000 or 0xC8A060
        val was = p.all.copyOf(); val r = Finish.sparks(p).with(4f, .3f)
        Finish.apply(p, r, Edit(), null)
        fun light(c: Int) = maxOf(c shr 16 and 255, c shr 8 and 255, c and 255)
        val sky = was.indices.filter { light(was[it]) < 40 }
        assertTrue("sky ${sky.map { light(p.all[it]) }.average()}", sky.map { light(p.all[it]) }.average() < 4)
        for (i in 0 until 40) { val k = (20 + i * 7) * w + 11 + i * 3; assertTrue("spark $i: ${light(was[k])} to ${light(p.all[k])}", light(p.all[k]) > light(was[k]) * .85f) }
        assertTrue(r.told(Edit()).none { it.first in listOf("Less grain", "Shadows lifted", "Sharper") })
    }
}
