package io.github.zyvrae.aicam

import io.github.zyvrae.aicam.engine.finish.*
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GradeTest {
    private fun Cube.of(r: Float, g: Float, b: Float) = floatArrayOf(r, g, b).also { through(it, 1f) }
    private fun light(c: FloatArray) = .3f * c[0] + .59f * c[1] + .11f * c[2]

    @Test fun `zero changes nothing`() {
        val c = Grade().cube()
        for (r in 0..6) for (g in 0..6) for (b in 0..6) c.of(r / 6f, g / 6f, b / 6f).forEachIndexed { i, v -> assertEquals(listOf(r, g, b)[i] / 6f, v, .012f) }
    }

    @Test fun `every setting at its end keeps greys in order, black black and white white, and a sky smooth`() {
        val all = Knob.entries.flatMap { k -> listOf(-1f, 1f).map { "$k $it" to Grade().with(k, it) } } + Tone.entries.map { "$it" to Grade().with(it, .7f, -.7f) } +
            Hue.entries.flatMap { h -> HueKnob.entries.flatMap { k -> listOf(-1f, 1f).map { "$h $k $it" to Grade().with(h, k, it) } } } +
            listOf("all up" to Grade(List(Grade.Size) { if (it < 7) .6f else 0f }), "all down" to Grade(List(Grade.Size) { if (it < 7) -.6f else 0f }))
        for ((name, g) in all) {
            val c = g.cube(); val ramp = (0..100).map { light(c.of(it / 100f, it / 100f, it / 100f)) }
            ramp.zipWithNext { a, b -> assertTrue("$name: greys turn back", b >= a - .001f) }
            assertTrue("$name: black ${ramp.first()} white ${ramp.last()}", ramp.first() < .01f && ramp.last() > .985f)
            val sky = (0..100).map { val t = it / 100f; c.of(.80f - .6f * t, .90f - .48f * t, .98f - .2f * t) }
            sky.zipWithNext { a, b -> assertTrue("$name: a band in the sky", (0..2).all { abs(a[it] - b[it]) < .04f }) }
        }
    }

    @Test fun `each setting does what it says`() {
        fun grey(g: Grade, v: Float) = light(g.cube().of(v, v, v))
        assertTrue(grey(Grade().with(Knob.Light, .5f), .5f) > .56f)
        assertTrue(grey(Grade().with(Knob.Shadows, .5f), .2f) > .225f && abs(grey(Grade().with(Knob.Shadows, .5f), .85f) - .85f) < .01f)
        assertTrue(grey(Grade().with(Knob.Highlights, -.5f), .85f) < .83f && abs(grey(Grade().with(Knob.Highlights, -.5f), .2f) - .2f) < .01f)
        Grade().with(Knob.Contrast, .5f).let { assertTrue(grey(it, .25f) < .24f && grey(it, .8f) > .81f) }
        Grade().with(Knob.Warmth, .5f).cube().of(.5f, .5f, .5f).let { assertTrue(it[0] > it[2] + .05f) }
        Grade().with(Knob.Colour, -1f).cube().of(.8f, .3f, .2f).let { assertTrue(abs(it[0] - it[2]) < .02f) }
        val blue = Grade().with(Hue.Blue, HueKnob.Amount, -1f).cube()
        assertTrue("blue goes, red stays", blue.of(.2f, .4f, .8f).let { it[2] - it[0] < .35f } && blue.of(.8f, .25f, .2f).let { it[0] - it[2] > .55f })
        Grade().with(Tone.Shadows, 0f, -1f).cube().let { c -> assertTrue(c.of(.15f, .15f, .15f).let { it[2] > it[0] + .03f }); assertTrue(c.of(.9f, .9f, .9f).let { it[2] - it[0] < .015f }) }
    }

    @Test fun `suggestions are three, different, and leave skin skin`() {
        for (s in listOf(Sight(.3f, .6f, .3f, .1f, .5f, .1f, false, true), Sight(.6f, .7f, .4f, .3f, .1f, .4f, false, false), Sight(.1f, .5f, .3f, 0f, .3f, .1f, true, true))) {
            val l = suggest(s); assertEquals(3, l.map { it.name }.toSet().size)
            val cubes = l.map { it.grade.cube() }
            for (i in 0..2) for (j in 0 until i) assertTrue("${l[i].name} and ${l[j].name}", listOf(.2f, .5f, .8f).sumOf { v -> val a = cubes[i].of(v, v, v); val b = cubes[j].of(v, v, v); (0..2).sumOf { abs(a[it] - b[it]).toDouble() } } > .08)
            if (s.people) for (c in cubes) for (skin in listOf(floatArrayOf(.88f, .68f, .55f), floatArrayOf(.52f, .34f, .24f))) {
                val o = c.of(skin[0], skin[1], skin[2]); assertTrue("skin ${o.toList()}", o[0] > o[1] && o[1] > o[2] && (o[0] - o[2]) / (skin[0] - skin[2]) in .5f..1.45f)
            }
        }
    }

    @Test fun `a part changes only itself, with a soft edge, and the rest stays exactly`() {
        fun picture() = ArrayPixels(400, 300, IntArray(120_000) { -0x1000000 or 0x808080 })
        val up = Grade().with(Knob.Light, .8f); fun ArrayPixels.at(x: Int, y: Int) = all[y * width + x] and 255
        picture().let { p -> Finish.areas(p, listOf(Area(Area.Kind.Brush, up, listOf(listOf(.25f, .5f, .4f, .5f)), .15f)))
            assertTrue("inside ${p.at(130, 150)}", p.at(130, 150) > 150); assertEquals(128, p.at(350, 150)); assertEquals(128, p.at(130, 20))
            (100 until 200).zipWithNext { a, b -> assertTrue("soft", abs(p.at(130, a) - p.at(130, b)) < 8) } }
        picture().let { p -> Finish.areas(p, listOf(Area(Area.Kind.Gradient, up, listOf(listOf(.5f, .1f, .5f, .7f)))))
            assertTrue(p.at(200, 5) > 150); assertEquals(128, p.at(200, 290)); (0 until 299).forEach { assertTrue("one way only", p.at(200, it) >= p.at(200, it + 1) - 2) } }
        picture().let { p -> Finish.areas(p, listOf(Area(Area.Kind.Brush, up), Area(Area.Kind.Brush, Grade(), listOf(listOf(.5f, .5f))))); assertTrue(p.all.all { it == p.all[0] }) }
    }

    @Test fun `it can be written down and read again`() {
        val g = Grade().with(Knob.Warmth, .25f).with(Hue.Green, HueKnob.Shift, -.4f).with(Tone.Highlights, .3f, .4f)
        assertEquals(g, Grade.of(g.toString())); assertEquals(null, Grade.of("1 2 3")); assertEquals(null, Grade.of("nonsense"))
        assertTrue(g.told().map { it.first }.containsAll(listOf("Warmth", "Green, shift", "Tint, bright parts")))
    }
}
