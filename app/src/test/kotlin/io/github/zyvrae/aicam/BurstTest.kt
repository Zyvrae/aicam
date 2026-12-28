package io.github.zyvrae.aicam

import io.github.zyvrae.aicam.engine.finish.ArrayPixels
import io.github.zyvrae.aicam.engine.finish.Edit
import io.github.zyvrae.aicam.engine.finish.Extra
import io.github.zyvrae.aicam.engine.finish.Finish
import io.github.zyvrae.aicam.engine.finish.Grain
import io.github.zyvrae.aicam.engine.finish.Clean
import io.github.zyvrae.aicam.engine.finish.Lab
import io.github.zyvrae.aicam.engine.finish.Merge
import io.github.zyvrae.aicam.engine.finish.Proof
import io.github.zyvrae.aicam.engine.finish.luma
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.log10

/** Pretend bursts of a cheap phone, made by `testset/bursts.py` outside this public repo. */
class BurstTest {
    private val folder = System.getProperty("aicam.bursts")?.let(::File)?.takeIf { it.isDirectory }
    private fun load(f: File) = ImageIO.read(f).let { b -> ArrayPixels(b.width, b.height, b.getRGB(0, 0, b.width, b.height, null, 0, b.width)) }
    private fun save(p: ArrayPixels, f: File) { ImageIO.write(BufferedImage(p.width, p.height, BufferedImage.TYPE_INT_RGB).apply { setRGB(0, 0, p.width, p.height, p.all, 0, p.width) }, "png", f) }
    private fun quality(a: ArrayPixels, b: ArrayPixels): Double {
        var s = 0.0
        for (i in a.all.indices) for (k in listOf(16, 8, 0)) { val d = (a.all[i] shr k and 255) - (b.all[i] shr k and 255); s += d * d }
        return 10 * log10(255.0 * 255 * 3 * a.all.size / s)
    }

    /** The middle of a photo in another shape, as the finder cuts it. */
    private fun cut(p: ArrayPixels, aspect: Float): ArrayPixels {
        val w = minOf(p.width, (p.height * aspect).toInt()); val h = minOf(p.height, (p.width / aspect).toInt()); val x = (p.width - w) / 2; val y = (p.height - h) / 2
        return ArrayPixels(w, h, IntArray(w * h) { p.all[(y + it / w) * p.width + x + it % w] })
    }

    /** [like]: what has no grain at all, finished in the very same way, to compare with. */
    private fun finished(p: ArrayPixels, left: Float?, like: ArrayPixels? = null, strain: Float = 0f): ArrayPixels {
        val k = 400f / maxOf(p.width, p.height); val sw = (p.width * k).toInt(); val sh = (p.height * k).toInt()
        val small = ArrayPixels(sw, sh, IntArray(sw * sh) { i ->
            val x0 = (i % sw / k).toInt(); val y0 = (i / sw / k).toInt(); val n = (1 / k).toInt().coerceAtLeast(1); val s = IntArray(3)
            for (y in y0 until y0 + n) for (x in x0 until x0 + n) for (c in 0..2) s[c] += p.all[minOf(y, p.height - 1) * p.width + minOf(x, p.width - 1)] shr 16 - 8 * c and 255
            (s[0] / (n * n) shl 16) or (s[1] / (n * n) shl 8) or s[2] / (n * n)
        })
        val (grain, crisp) = Finish.texture(p); val out = (like ?: p).let { ArrayPixels(it.width, it.height, it.all.copyOf()) }
        val r = Finish.study(small, 0f, 0f, emptyList(), left ?: 0f, strain).let { if (left == null) it.with(grain, crisp) else it.with(left, crisp, clean = true) }
        Finish.apply(out, r, Edit(), null)
        return out
    }

    /** The whole way in every shape: one photo as it was finished before, and a burst as it is now. */
    @Test fun developed() {
        val worse = ArrayList<String>()
        val shapes = listOf("4x3" to 4 / 3f, "1x1" to 1f, "9x16" to 9 / 16f, "full" to 9 / 20f)
        for (d in folder?.listFiles().orEmpty().sorted()) for ((name, aspect) in if (File(d, "f1.jpg").exists()) shapes else listOf("own" to null)) {
            fun read(f: String) = load(File(d, f)).let { if (aspect == null) it else cut(it, aspect) }
            val one = read("f0.jpg"); val p = read("f0.jpg")
            val more = (1..7).map { "f$it.jpg" to 0f } + listOf("short.jpg" to -2f)
            val start = System.nanoTime()
            val done = Lab.develop(p, more.filter { File(d, it.first).exists() }.map { (f, s) -> Extra(s) { use -> use(read(f)) } }, maxOf(1f, .75f / minOf(p.width / p.height.toFloat(), p.height / p.width.toFloat())), strong = !d.name.startsWith("day"), again = { to -> one.all.copyInto((to as ArrayPixels).all) })
            val ms = (System.nanoTime() - start) / 1_000_000
            save(p, File(d, "clean-$name.png"))
            val strain = Grain.guess(one).total / kotlin.math.sqrt(done.merged.toFloat())
            save(finished(one, null), File(d, "before-$name.png")); save(finished(p, done.after, strain = strain), File(d, "after-$name.png"))
            val t = File(d, "truth.png").takeIf { it.exists() }?.let { read("truth.png") }
            t?.let { save(finished(p, done.after, it, strain), File(d, "goal-$name.png")) }
            println("report ${d.name} $name: strain %.2f, ".format(strain) + "merged ${done.merged}, left ${done.left}, grain %.2f to %.2f, bright ${done.bright}, $ms ms, ${done.told}, %s".format(done.before, done.after, t?.let { "%.2f, was %.2f".format(quality(p, it), quality(one, it)) }))
            if (t != null && quality(p, t) < quality(one, t)) worse += "${d.name} $name"
            if (done.merged > 1 && "then" !in done.told) assertTrue("${d.name} $name ${done.told}", done.after < done.before * .8f)
        }
        assertEquals("never worse than the first photo, in any scene or shape", emptyList<String>(), worse)
    }

    /** What each step does to the finest detail and to the grain, measured against the true picture. */
    @Test fun steps() {
        for (d in folder?.listFiles().orEmpty().sorted()) {
            val t = File(d, "truth.png").takeIf { it.exists() }?.let(::load) ?: continue
            val f0 = load(File(d, "f0.jpg")); val truth = Proof(t); val own = Proof(f0)
            fun ArrayPixels.off(): Double { var x = 0.0; for (i in all.indices) { val v = luma(all[i]) - luma(t.all[i]); x += v * v }; return Math.sqrt(x / all.size) }
            // Colour specks, looked at in small squares as the eye does.
            fun ArrayPixels.specks(): Double { var x = 0.0; var c = 0
                for (y in 0 until height - 1 step 2) for (z in 0 until width - 1 step 2) for (k in listOf(16, 0)) { var v = 0
                    for (i in listOf(0, 1, width, width + 1)) { val a = all[y * width + z + i]; val b = t.all[y * width + z + i]; v += ((a shr k and 255) - (a shr 8 and 255)) - ((b shr k and 255) - (b shr 8 and 255)) }
                    x += v * v / 16.0; c++ }
                return Math.sqrt(x / c) }
            for (n in listOf(3, 6)) {
                val p = load(File(d, "f0.jpg")); val m = Merge(p)
                for (i in 1 until n) m.add(load(File(d, "f$i.jpg")))
                val none = m.grain!!.times(.01f); val g = m.grain!!
                val merged = own.of(p, g, m::depth); val really = truth.of(p, none); val off = p.off(); val tint = p.specks()
                if (n == 3) save(p, File(d, "step-merge.png"))
                Clean.run(p, g, m::depth)
                println("report steps ${d.name} $n: grain %.1f colour %.1f depth %.1f, really first ${truth.of(f0, none)} merged $really clean ${truth.of(p, none)} | told $merged ${own.of(p, g, m::depth, merged)} | off %.2f %.2f %.2f | specks %.2f %.2f %.2f".format(m.grain!!.total, m.grain!!.colour, m.depth(), f0.off(), off, p.off(), f0.specks(), tint, p.specks()))
                if (n == 3) save(p, File(d, "step-clean.png"))
            }
        }
    }
}
