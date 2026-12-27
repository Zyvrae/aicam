package io.github.zyvrae.aicam

import io.github.zyvrae.aicam.engine.finish.ArrayPixels
import io.github.zyvrae.aicam.engine.finish.Edit
import io.github.zyvrae.aicam.engine.finish.Finish
import io.github.zyvrae.aicam.engine.finish.Looks
import io.github.zyvrae.aicam.engine.finish.Recipe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FinishTest {
    private val looks = Looks(File(PictureSet.root, "app/src/main/assets/looks.bin").readBytes())
    private fun pixels(b: BufferedImage) = ArrayPixels(b.width, b.height, b.getRGB(0, 0, b.width, b.height, null, 0, b.width))
    private fun small(p: ArrayPixels): ArrayPixels {
        val by = maxOf(1, maxOf(p.width, p.height) / 400)
        return ArrayPixels(p.width / by, p.height / by).also { s -> for (y in 0 until s.height) for (x in 0 until s.width) s.all[y * s.width + x] = p.all[y * by * p.width + x * by] }
    }
    private fun study(p: ArrayPixels, faces: List<Float> = emptyList()): Recipe = Finish.texture(p).let { (grain, crisp) -> Finish.study(small(p), grain, crisp, faces) }
    private fun save(p: ArrayPixels, name: String) = ImageIO.write(BufferedImage(p.width, p.height, BufferedImage.TYPE_INT_RGB).apply { setRGB(0, 0, p.width, p.height, p.all, 0, p.width) }, "png", File(PictureSet.root, "app/build/finish/$name.png").apply { parentFile.mkdirs() })
    private fun light(c: Int) = ((c shr 16 and 255) * 77 + (c shr 8 and 255) * 150 + (c and 255) * 29) / 256f

    /** Greys from black to white, left to right. */
    private fun ramp(w: Int = 1024, h: Int = 300) = ArrayPixels(w, h).also { p -> for (y in 0 until h) for (x in 0 until w) { val v = x * 255 / (w - 1); p.all[y * w + x] = -0x1000000 or v * 0x10101 } }

    @Test fun `greys stay grey and in order, with and without looks`() {
        for (name in listOf(null) + Looks.Names) {
            val p = ramp(); Finish.apply(p, study(p), Edit(look = name, strength = 1f), looks.table(name))
            var last = -1f
            for (x in 0 until p.width step 32) {
                var r = 0; var g = 0; var b = 0; var n = 0
                for (y in 0 until p.height) for (i in x until x + 32) { val c = p.all[y * p.width + i]; r += c shr 16 and 255; g += c shr 8 and 255; b += c and 255; n++ }
                val m = (r + g + b) / 3f / n
                assertTrue("$name $x gets darker", m >= last - .3f); last = m
                assertTrue("$name $x is tinted", maxOf(abs(r - g), abs(g - b), abs(r - b)) / n.toFloat() < if (name == null) 1.5f else 40f)
            }
        }
    }

    @Test fun `off changes nothing, and nothing asked is nothing done`() {
        val p = ramp(); val was = p.all.copyOf()
        Finish.apply(p, study(p), Edit(on = false), null)
        assertTrue(p.all.contentEquals(was)); assertEquals(emptyList<Any>(), study(p).told(Edit(on = false)))
        Finish.apply(p, study(p), Edit(auto = 0f), null)
        assertTrue(p.all.indices.all { abs(light(p.all[it]) - light(was[it])) <= 1.1f })
        assertEquals(emptyList<Any>(), study(p).told(Edit(auto = 0f)))
    }

    @Test fun `an edge gets no halo`() {
        val p = ArrayPixels(800, 600)
        for (y in 0 until 600) for (x in 0 until 800) p.all[y * 800 + x] = -0x1000000 or (if (x < 398) 60 else if (x > 402) 200 else 60 + (x - 397) * 23) * 0x10101
        Finish.apply(p, study(p), Edit(), null)
        fun at(x: Int) = (100 until 500).map { light(p.all[it * 800 + x]) }.average()
        val dark = at(300); val bright = at(500)
        assertTrue((300..500).all { at(it) in dark - 5..bright + 5 })
        assertTrue("it is not flatter than before", bright - dark > 130)
    }

    @Test fun `the darker someone's skin, the more it is left alone`() {
        // The same grey room with a face of any tone, evenly lit: nobody is brightened for their skin.
        val room = ArrayPixels(400, 300).also { p -> for (i in p.all.indices) p.all[i] = -0x1000000 or (60 + (i % 400) / 3) * 0x10101 }
        val fair = Finish.study(room, 1f, .2f, listOf(.6f)); val dark = Finish.study(room, 1f, .2f, listOf(.3f))
        assertEquals(fair.exposure, dark.exposure, .001f)
    }

    /** Everything `scripts/check-shader.cjs` needs to draw the same with the graphics chip's program, and what this one drew. */
    @Test fun `the look is written down for the shader check`() {
        val w = 300; val h = 200
        val p = ArrayPixels(w, h)
        for (y in 0 until h) for (x in 0 until w) {
            val soft = 128 + 100 * kotlin.math.sin(x / 23f) * kotlin.math.cos(y / 17f); val hard = if ((x / 20 + y / 20) % 2 == 0) 40 else 0
            p.all[y * w + x] = -0x1000000 or ((soft + hard).toInt().coerceIn(0, 255) shl 16) or ((x * 255 / w) shl 8) or (y * 255 / h)
        }
        val folder = File(PictureSet.root, "app/build/shader").apply { mkdirs() }
        fun bytes(p: ArrayPixels) = ByteArray(p.all.size * 4) { i -> val c = p.all[i / 4]; (if (i % 4 == 3) 255 else c shr (16 - i % 4 * 8)).toByte() }
        File(folder, "in.rgba").writeBytes(bytes(p))
        val list = listOf(Triple("Neon", 1f, .5f), Triple("Pepper", .6f, 0f), Triple("Brass", .35f, .62f), Triple(null, 0f, .4f))
        list.forEachIndexed { n, (name, much, sharp) ->
            val o = ArrayPixels(w, h).also { p.all.copyInto(it.all) }
            Finish.look(o, looks.table(name), much, io.github.zyvrae.aicam.engine.finish.Edges(sharp, .004f))
            File(folder, "$n.rgba").writeBytes(bytes(o))
            val cube = looks.table(name)?.values ?: FloatArray(Looks.Side * Looks.Side * Looks.Side * 3)
            File(folder, "$n.cube").writeBytes(java.nio.ByteBuffer.allocate(cube.size * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).also { it.asFloatBuffer().put(cube) }.array())
        }
        File(folder, "list.json").writeText("""{"w":$w,"h":$h,"side":${Looks.Side},"all":[${list.joinToString { "[${it.second},${it.third},.004]".replace(",.", ",0.") }}]}""")
    }

    @Test fun `test pictures, finished`() {
        if (PictureSet.folder == null) return
        val chosen = PictureSet.entries.groupBy { it.group }.flatMap { (_, l) -> l.take(3) }
        val finder = PictureSet.finder()
        val start = System.nanoTime(); var n = 0L
        for (e in chosen) {
            val p = pixels(e.image); val r = study(p, finder.find(ImagePicture(e.image)).map { it.light / 255 })
            println("finish %s %-14s grain %.1f crisp? ev %+.2f sh %.2f hi %.2f r %.3f b %.3f bl %.2f con %.2f col %.2f shp %.2f".format(e.id.take(6), e.group, r.grain, r.exposure, r.shadows, r.highlights, r.red, r.blue, r.black, r.contrast, r.colour, r.sharpen))
            Finish.apply(p, r, Edit(), null); n += p.all.size
            save(p, "auto-${e.id.take(6)}")
        }
        for (id in listOf("592d2d", "926e32", "a8c85a", "ee1c18")) for (name in Looks.Names) {
            val e = PictureSet.entries.first { it.id.startsWith(id) }
            val p = pixels(e.image)
            Finish.apply(p, study(p), Edit(look = name, strength = 1f), looks.table(name)); save(p, "look-$id-$name")
        }
        println("finish %.2f s for each 12 megapixels".format((System.nanoTime() - start) / 1e9 / n * 12e6))
    }
}
