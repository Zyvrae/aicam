package io.github.zyvrae.aicam

import io.github.zyvrae.aicam.engine.finish.ArrayPixels
import io.github.zyvrae.aicam.engine.finish.Merge
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Pretend bursts: a clean picture, moved by a hand, with grain, and packed as a photo each time. */
@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [36])
class MergeTest {
    private val out = System.getProperty("aicam.pictures")?.let { File(PictureSet.root, "app/build/finish").apply { mkdirs() } }

    /** Someone else's place: [walk] pixels of the box in the middle have moved on. */
    private fun shot(clean: BufferedImage, seed: Int, dx: Float, dy: Float, turn: Float, grain: Float, walk: Int = 0): BufferedImage {
        val r = java.util.Random(seed.toLong())
        val w = clean.width - 40; val h = clean.height - 40
        val b = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until h) for (x in 0 until w) {
            val cx = x - w / 2f; val cy = y - h / 2f
            var u = cx * cos(turn) - cy * sin(turn) + w / 2f + 20 + dx
            val v = cx * sin(turn) + cy * cos(turn) + h / 2f + 20 + dy
            if (walk != 0 && x in w * 2 / 5..w * 3 / 5 && y > h / 3) u += walk
            val x0 = u.toInt().coerceIn(0, clean.width - 2); val y0 = v.toInt().coerceIn(0, clean.height - 2)
            val fx = (u - x0).coerceIn(0f, 1f); val fy = (v - y0).coerceIn(0f, 1f)
            val a = clean.getRGB(x0, y0); val c = clean.getRGB(x0 + 1, y0); val d = clean.getRGB(x0, y0 + 1); val e = clean.getRGB(x0 + 1, y0 + 1)
            var p = 0
            for (s in listOf(16, 8, 0)) {
                fun k(q: Int) = (q shr s and 255).toFloat()
                val m = (k(a) * (1 - fx) + k(c) * fx) * (1 - fy) + (k(d) * (1 - fx) + k(e) * fx) * fy
                p = p or ((m + r.nextGaussian() * grain * sqrt(.3f + m / 255)).roundToInt().coerceIn(0, 255) shl s)
            }
            b.setRGB(x, y, p)
        }
        return if (grain == 0f) b else pack(b).let { ImageIO.read(ByteArrayInputStream(it)) }
    }

    private fun pack(b: BufferedImage) = ByteArrayOutputStream().also { to ->
        val writer = ImageIO.getImageWritersByFormatName("jpg").next()
        writer.output = ImageIO.createImageOutputStream(to)
        writer.write(null, javax.imageio.IIOImage(b, null, null), writer.defaultWriteParam.apply { compressionMode = javax.imageio.ImageWriteParam.MODE_EXPLICIT; compressionQuality = .95f })
        (writer.output as javax.imageio.stream.ImageOutputStream).flush()
    }.toByteArray()

    /** The middle, twice as large: single pixels of a phone's photo are never as crisp as those of a small web picture. */
    private fun soft(b: BufferedImage): BufferedImage {
        val w = minOf(b.width, 640); val h = minOf(b.height, 640)
        return BufferedImage(w * 2, h * 2, BufferedImage.TYPE_INT_RGB).apply {
            createGraphics().apply { setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BICUBIC) }
                .drawImage(b, 0, 0, w * 2, h * 2, (b.width - w) / 2, (b.height - h) / 2, (b.width + w) / 2, (b.height + h) / 2, null)
        }
    }

    private fun pixels(b: BufferedImage) = ArrayPixels(b.width, b.height, b.getRGB(0, 0, b.width, b.height, null, 0, b.width))
    private fun quality(a: ArrayPixels, b: ArrayPixels, only: (Int, Int) -> Boolean = { _, _ -> true }): Double {
        var s = 0.0; var n = 0
        for (y in 0 until a.height) for (x in 0 until a.width) if (only(x, y)) for (k in listOf(16, 8, 0)) { val d = (a.all[y * a.width + x] shr k and 255) - (b.all[y * a.width + x] shr k and 255); s += d * d; n++ }
        return 10 * log10(255.0 * 255 * n / s)
    }

    private fun drawn(): BufferedImage = ImageIO.read(File(PictureSet.root, "app/src/main/res/").walk().first { it.name.startsWith("scene") && it.extension in listOf("jpg", "png", "webp") && it.extension != "webp" })

    private fun gain(clean: BufferedImage, name: String, walk: Int): Pair<Double, Double> {
        val truth = pixels(shot(clean, 0, 0f, 0f, 0f, 0f))
        val base = pixels(shot(clean, 1, 0f, 0f, 0f, 13f))
        val one = ArrayPixels(base.width, base.height, base.all.copyOf())
        val others = listOf(Triple(3.4f, -2.2f, .002f), Triple(-6.7f, 4.1f, -.003f), Triple(9.3f, 7.6f, .004f)).mapIndexed { i, (x, y, t) -> pixels(shot(clean, 2 + i, x, y, t, 13f, walk * (i + 1))) }
        val start = System.nanoTime()
        val used = Merge(base).let { m -> others.forEach { m.add(it) }; m.depth() }
        val ms = (System.nanoTime() - start) / 1_000_000
        val body = { x: Int, y: Int -> x in base.width * 2 / 5 - 60..base.width * 3 / 5 + 60 && y > base.height / 3 }
        val all = quality(base, truth) - quality(one, truth)
        val moved = quality(base, truth, body) - quality(one, truth, body)
        println("merge $name walk $walk: %.1f dB, now %+.1f dB, where someone moved %+.1f dB, depth %.1f, %d ms".format(quality(one, truth), all, moved, used, ms))
        out?.let { f -> listOf("one" to one, "merged" to base).forEach { (n, p) -> ImageIO.write(BufferedImage(p.width, p.height, BufferedImage.TYPE_INT_RGB).apply { setRGB(0, 0, p.width, p.height, p.all, 0, p.width) }, "png", File(f, "merge-$name-$walk-$n.png")) } }
        return all to moved
    }

    @Test fun `a burst has less grain, and nobody appears twice`() {
        val clean = if (PictureSet.folder != null) PictureSet.entries.filter { it.group == "one person" }.take(12).map { it.id.take(6) to it.image } else return
        for ((name, b) in clean.filterIndexed { i, _ -> i % 3 == 0 }) for (walk in listOf(0, 14)) {
            val (all, moved) = gain(soft(b), name, walk)
            assertTrue("$name gains $all", all > 3)
            assertTrue("$name where someone moved $moved", moved > 0)
        }
    }
}
