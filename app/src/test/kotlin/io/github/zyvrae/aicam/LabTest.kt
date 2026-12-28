package io.github.zyvrae.aicam

import io.github.zyvrae.aicam.coach.Burst
import io.github.zyvrae.aicam.engine.finish.ArrayPixels
import io.github.zyvrae.aicam.engine.finish.Extra
import io.github.zyvrae.aicam.engine.finish.Lab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** One clean photo from several, on pictures drawn here. Real scenes are in [BurstTest], whose pictures stay out of the repo. */
class LabTest {
    private fun drawn(w: Int, h: Int, colour: (Int, Int) -> FloatArray) = Array(w * h) { colour(it % w, it / w) }
    private fun grainy(clean: Array<FloatArray>, w: Int, seed: Int, much: Float): ArrayPixels {
        val r = Random(seed.toLong())
        return ArrayPixels(w, clean.size / w, IntArray(clean.size) { i ->
            var p = -0x1000000
            for (c in 0..2) p = p or ((clean[i][c] + r.nextGaussian().toFloat() * much * (if (c == 1) 1f else 1.5f)).plus(.5f).toInt().coerceIn(0, 255) shl 16 - 8 * c)
            p
        })
    }
    private fun ArrayPixels.at(i: Int, c: Int) = all[i] shr 16 - 8 * c and 255

    private val skins = listOf(0xE6CBBB, 0xE3B899, 0xC68E68, 0xA06A45, 0x6F4630, 0x3E271C)
    private val shapes = mapOf("4:3" to (640 to 480), "1:1" to (480 to 480), "9:16" to (360 to 640), "Full" to (320 to 712))

    @Test fun `skin of every tone keeps its colour while the grain goes, in all four shapes`() = shapes.forEach { (name, size) ->
        val (w, h) = size
        val clean = drawn(w, h) { x, y -> val s = skins[y * 3 / h * 2 + x * 2 / w]; val soft = 1 + .04f * sin(x / 40f) * sin(y / 55f); FloatArray(3) { (s shr 16 - 8 * it and 255) * soft } }
        val base = grainy(clean, w, 1, 5f)
        val done = Lab.develop(base, (2..4).map { n -> Extra(0f) { use -> use(grainy(clean, w, n, 5f)) } }, maxOf(1f, .75f / (minOf(w, h).toFloat() / maxOf(w, h))))
        assertEquals(4, done.merged)
        for (k in skins.indices) {
            val inside = clean.indices.filter { i -> val x = i % w; val y = i / w; y * 3 / h == k / 2 && x * 2 / w == k % 2 && x % (w / 2) in 24..w / 2 - 24 && y % (h / 3) in 24..h / 3 - 24 }
            for (c in 0..2) {
                val off = inside.map { (base.at(it, c) - clean[it][c]).toDouble() }
                assertTrue("$name, tone $k, colour $c moved by ${off.average()}", abs(off.average()) < 1.2)
                assertTrue("$name, tone $k: ${sqrt(off.sumOf { it * it } / off.size)}", sqrt(off.sumOf { it * it } / off.size) < if (c == 1) 2.6 else 3.6)
            }
        }
    }

    private fun light(v: Float) = 255 * (if (v <= .0031308f) v * 12.92f else 1.055f * v.pow(1 / 2.4f) - .055f)
    private val w = 640; private val h = 480
    /** Land below, and above it a sky with clouds that is up to three times too bright. */
    private fun scene(x: Int, y: Int, cloud: Boolean = true) = if (y > h / 2) .18f + .05f * sin(x / 9f) else 1.3f + (if (cloud) 1.1f * (sin(x / 37f) * sin(y / 23f)).pow(2) else 0f)
    private fun exposed(by: Float, moved: Boolean = false) = grainy(drawn(w, h) { x, y -> val v = light((scene(x, y) * by * (if (moved && y < h / 2 && x > w / 2) .15f else 1f)).coerceAtMost(1f)); floatArrayOf(v, v, v) }, w, 9, .8f)

    @Test fun `a shorter photo brings the clouds back and leaves the land alone`() {
        val p = exposed(1f); val before = p.all.copyOf()
        assertEquals("nothing but white", 255.0, (0 until w * (h / 2 - 20)).map { p.at(it, 1) }.average(), 1.0)
        assertTrue(Lab.brights(p, exposed(.25f), -2f))
        val sky = (0 until w * (h / 2 - 20)).map { p.at(it, 1).toDouble() }; val mean = sky.average()
        assertTrue("clouds to be seen, ${sqrt(sky.sumOf { (it - mean) * (it - mean) } / sky.size)} round $mean", sqrt(sky.sumOf { (it - mean) * (it - mean) } / sky.size) > 3)
        assertTrue("and still bright, $mean", mean > 215)
        assertTrue((w * (h / 2 + 20) until w * h).all { p.all[it] == before[it] })
    }

    @Test fun `what moved in between does not come in from the shorter photo`() {
        val p = exposed(1f)
        Lab.brights(p, exposed(.25f, moved = true), -2f)
        val there = (0 until w * (h / 2 - 20)).filter { it % w > w / 2 + 20 }.map { p.at(it, 1) }
        assertTrue("no dark ghost, ${there.min()}", there.min() > 200)
    }

    @Test fun `without anything white nothing is changed`() {
        val dull = drawn(w, h) { x, y -> FloatArray(3) { 90 + 60 * sin(x / 20f) * sin(y / 30f) } }
        val p = grainy(dull, w, 1, 1f); val before = p.all.copyOf()
        assertFalse(Lab.brights(p, grainy(Array(dull.size) { i -> FloatArray(3) { dull[i][it] / 2 } }, w, 2, 1f), -2f))
        assertTrue(p.all.contentEquals(before))
    }

    @Test fun `cloth in dim light keeps its threads and loses its coloured specks`() {
        val w = 640; val h = 480
        // Threads over and under each other, about four pixels wide, in soft folds. Grey, so that any colour is a speck.
        val clean = drawn(w, h) { x, y -> val over = ((x / 4) + (y / 4)) % 2 == 0; val v = 74 + 12 * sin(x / 90f + y / 140f) + (if (over) 9 * sin((x % 4 + .5f) * 3.14f / 4) else 9 * sin((y % 4 + .5f) * 3.14f / 4) - 9); floatArrayOf(v, v, v) }
        /** Fine grain in each pixel, colour in blots of two, as photos hold colour in half the size. */
        fun taken(seed: Int): ArrayPixels {
            val r = Random(seed.toLong()); val blot = Array(3) { FloatArray((w / 2) * (h / 2)) { r.nextGaussian().toFloat() * 6 } }
            return ArrayPixels(w, h, IntArray(w * h) { i -> val g = r.nextGaussian().toFloat() * 4; var p = -0x1000000; val b = i / w / 2 * (w / 2) + i % w / 2; for (c in 0..2) p = p or ((clean[i][c] + g + if (c == 1) 0f else blot[c][b]).plus(.5f).toInt().coerceIn(0, 255) shl 16 - 8 * c); p })
        }
        val base = taken(1); val first = ArrayPixels(w, h, base.all.copyOf())
        val done = Lab.develop(base, (2..5).map { n -> Extra(0f) { use -> use(taken(n)) } }, 1f) { to -> first.all.copyInto((to as ArrayPixels).all) }
        /** How much of the threads is left: 1 is all of them. */
        fun threads(p: ArrayPixels): Double { var a = 0.0; var b = 0.0; for (y in 8 until h - 8) for (x in 8 until w - 8) { val i = y * w + x; val t = (clean[i][1] - clean[i + 4][1]).toDouble(); a += t * (p.at(i, 1) - p.at(i + 4, 1)); b += t * t }; return a / b }
        /** How far red and blue lie from green. */
        fun specks(p: ArrayPixels): Double { var s = 0.0; for (i in p.all.indices) for (c in listOf(0, 2)) { val d = (p.at(i, c) - p.at(i, 1)).toDouble(); s += d * d }; return sqrt(s / p.all.size / 2) }
        // A hand moves a little between two photos. That must not cost the threads either, wherever they fall on the pixels.
        for ((mx, my) in listOf(1 to 0, 3 to 2, -2 to 5, 4 to -7)) {
            val one = taken(1); val away = (2..5).map { n -> taken(n).let { t -> ArrayPixels(w, h, IntArray(w * h) { i -> t.all[(i / w + my).coerceIn(0, h - 1) * w + (i % w + mx).coerceIn(0, w - 1)] }) } }
            val d = Lab.develop(one, away.map { a -> Extra(0f) { use -> use(a) } }, 1f) { to -> taken(1).all.copyInto((to as ArrayPixels).all) }; println("cloth: threads moved $mx $my: ${threads(one)}, ${d.merged} photos, ${d.told}")
            // Moved by nearly one thread the photos do not fit, and these threads are as faint as the grain. Up to build 11 the raw photo came back then.
            // Now it is always cleaned, which costs some of them.
            assertTrue("moved $mx $my: threads ${threads(one)} of ${d.merged}", threads(one) > if ("in parts" in d.told) .75 else .87)
            assertTrue("never uncleaned: ${d.told}", "clean " in d.told && "nowhere" !in d.told)
        }
        println("cloth: threads ${threads(first)} to ${threads(base)}, specks ${specks(first)} to ${specks(base)}, ${done.told}")
        assertTrue("threads ${threads(base)}", threads(base) > .88)
        assertTrue("specks ${specks(first)} to ${specks(base)}", specks(base) < specks(first) * .3)
    }

    @Test fun `more photos where there is little light or the photo is seen enlarged, fewer on a hot phone`() {
        assertEquals(3, Burst.plan(false, false, 1f, .01f, true).photos)
        assertEquals("Full", 4, Burst.plan(false, false, 1.67f, .01f, true).photos)
        assertEquals("dim", 8, Burst.plan(true, false, 1f, .05f, true).photos)
        assertEquals(8, Burst.plan(true, true, 1f, .1f, true).photos)
        assertEquals("nobody holds still that long", 3, Burst.plan(true, true, 1f, .5f, true).photos)
        assertEquals("hot", 3, Burst.plan(true, true, 1f, .1f, false).photos)
        val grey = ByteArray(1000) { 120 }
        assertEquals(emptyList<Float>(), Burst.brackets(grey, .01f))
        assertEquals(listOf(-2f), Burst.brackets(grey.copyOf().also { it.fill(-1, 0, 50) }, .01f))
        val dark = grey.copyOf().also { it.fill(20, 0, 400) }
        assertEquals(listOf(1f), Burst.brackets(dark, .005f))
        assertEquals("a hand would shake", emptyList<Float>(), Burst.brackets(dark, .03f))
    }
}
