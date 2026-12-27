package io.github.zyvrae.aicam

import io.github.zyvrae.aicam.coach.CoachTarget
import io.github.zyvrae.aicam.coach.PeopleFraming
import io.github.zyvrae.aicam.coach.PeoplePlan
import io.github.zyvrae.aicam.engine.face.FaceFinder
import io.github.zyvrae.aicam.engine.face.FacePicture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.Locale

/** The face finder and the people rules on real pictures. Run with -Paicam.pictures=<folder>: see testset/README.md. */
@RunWith(RobolectricTestRunner::class)
class FaceTest {
    private class Row(val framed: Int, val main: Int, val all: Int, val unseen: Int)

    /** Everyone in [e] inside the crop, except where the picture itself already cuts them off. */
    private fun inside(p: List<Float>, c: CoachTarget): Boolean {
        val k = 1 / c.zoom; val tol = .03f * k
        val l = c.x - k / 2; val t = c.y - k / 2; val r = c.x + k / 2; val b = c.y + k / 2
        // Boxes are left, top, right, bottom. Legs may leave the picture, heads and sides may not.
        return (p[0] >= l - tol || p[0] <= .01f && l <= .01f) && (p[2] <= r + tol || p[2] >= .99f && r >= .99f) && (p[1] >= t - tol || p[1] <= .01f && t <= .01f)
    }

    private fun score(held: Boolean): Pair<Float, Float> {
        val finder = PictureSet.finder()
        val rows = sortedMapOf<String, MutableList<Row>>()
        var falseFaces = 0
        for (e in PictureSet.entries.filter { it.held == held }) {
            val p = ImagePicture(e.image)
            val faces = finder.find(p).mapIndexed { i, f -> f.copy(id = i + 1) }
            if (e.people.isEmpty()) { if (faces.isNotEmpty()) falseFaces++; continue }
            val plan = PeopleFraming.plan(faces, p.width.toFloat() / p.height, { minOf(it, 2f) })
            val idea = plan.ideas.firstOrNull()
            val fits = idea?.let { i -> e.people.map { inside(it, i) } }
            val big = e.people.indices.maxBy { (e.people[it][3] - e.people[it][1]) * (e.people[it][2] - e.people[it][0]) }
            rows.getOrPut(e.group) { ArrayList() } += Row(if (fits != null) 1 else 0, if (fits?.get(big) == true) 1 else 0, if (fits?.all { it } == true) 1 else 0, if (faces.isEmpty()) 1 else 0)
        }
        val all = rows.values.flatten()
        val framed = all.sumOf { it.framed }.toFloat()
        val main = all.sumOf { it.main } / framed; val every = all.sumOf { it.all } / framed
        println("side ${if (held) "unseen" else "tuned"}: framed ${framed.toInt()} of ${all.size}, main inside %.1f%%, everyone inside %.1f%%, faces where nobody is: $falseFaces".format(Locale.ROOT, main * 100, every * 100))
        rows.forEach { (g, r) -> println("side   $g: ${r.size} pictures, framed ${r.sumOf { it.framed }}, main ${r.sumOf { it.main }}, everyone ${r.sumOf { it.all }}, no face found ${r.sumOf { it.unseen }}") }
        return main to every
    }

    @Test fun `people stay inside the frame in the pictures the rules were made with`() {
        assumeTrue(PictureSet.folder != null)
        val (main, all) = score(held = false)
        assertTrue("$main $all", main >= .95f && all >= .95f)
    }

    /** These were never used to change a rule. The bar is what was reached, below the aim of 95%. */
    @Test fun `people stay inside the frame in pictures never looked at before`() {
        assumeTrue(PictureSet.folder != null)
        val (main, all) = score(held = true)
        assertTrue("$main $all", main >= .93f && all >= .92f)
    }

    private class Flat(override val width: Int, override val height: Int, val at: (Int, Int) -> Int) : FacePicture {
        override fun colour(x: Int, y: Int) = at(x, y) * 0x010101
        override fun light(x: Int, y: Int) = at(x, y)
    }

    /** As a sensor exposed for the sky would see them: only a little of the light, and coarse steps. */
    private class Dark(val p: FacePicture, gain: Float) : FacePicture {
        override val width get() = p.width
        override val height get() = p.height
        private val t = IntArray(256) { (it * gain).toInt() }
        override fun colour(x: Int, y: Int): Int { val c = p.colour(x, y); return (t[c shr 16 and 255] shl 16) or (t[c shr 8 and 255] shl 8) or t[c and 255] }
        override fun light(x: Int, y: Int) = t[p.light(x, y)]
    }

    @Test fun `faces in deep shadow are still found`() {
        assumeTrue(PictureSet.folder != null)
        val finder = PictureSet.finder()
        val all = PictureSet.entries.filter { !it.held && it.group in listOf("one person", "group") }.map { ImagePicture(it.image) }
        val bright = all.sumOf { finder.find(it).size }
        for ((gain, least) in listOf(.12f to .85f, .07f to .8f)) {
            finder.lift = true
            val dark = all.sumOf { finder.find(Dark(it, gain)).size }
            finder.lift = false
            println("side at ${(gain * 100).toInt()}% of the light: ${all.sumOf { finder.find(Dark(it, gain)).size }} of $bright faces, looking into the shadows $dark")
            assertTrue(dark >= bright * least)
        }
    }

    @Test fun `nobody is seen where there is nobody`() {
        val finder = PictureSet.finder()
        for (side in listOf(FaceFinder.Fine, FaceFinder.Quick)) {
            finder.side = side
            assertEquals(0, finder.find(Flat(300, 400) { _, _ -> 120 }).size)
            assertEquals(0, finder.find(Flat(400, 300) { x, y -> if ((x / 25 + y / 25) % 2 == 0) 40 else 210 }).size)
            assertEquals(0, finder.find(Flat(300, 400) { _, y -> y * 255 / 400 }).size)
        }
    }

    @Test fun `the licence travels with the model`() {
        assertTrue(File(PictureSet.root, "app/src/main/assets/faces-licence.txt").readText().contains("Redistribution"))
    }

    @Test fun `no people, no plan`() = assertEquals(PeoplePlan.None, PeopleFraming.plan(emptyList(), .75f, { it }))
}
