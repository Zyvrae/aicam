package io.github.zyvrae.aicam

import io.github.zyvrae.aicam.engine.finish.ArrayPixels
import io.github.zyvrae.aicam.engine.finish.Clean
import io.github.zyvrae.aicam.engine.finish.Extra
import io.github.zyvrae.aicam.engine.finish.Finish
import io.github.zyvrae.aicam.engine.finish.Edit
import io.github.zyvrae.aicam.engine.finish.Grain
import io.github.zyvrae.aicam.engine.finish.Lab
import io.github.zyvrae.aicam.engine.finish.Merge
import org.junit.Test
import kotlin.math.sin

/** How long the arithmetic takes for a full photo of 12 megapixels on this computer. Run with -Paicam.speed=yes. A phone is slower. */
class SpeedTest {
    private val w = 4000; private val h = 3000
    /** Something with edges, leaves and calm places, and grain in all of it. */
    private fun shot(seed: Long, dx: Int): ArrayPixels {
        val out = IntArray(w * h)
        java.util.stream.IntStream.range(0, h).parallel().forEach { y ->
            val r = java.util.Random(seed * 100_003 + y)
            for (x in 0 until w) {
                val u = x + dx; val v = y + dx / 2
                var c = 120 + 50 * sin(u / 90.0) * sin(v / 130.0)
                if ((u / 400 + v / 300) % 3 == 0) c += 35 * sin(u * .9) * sin(v * .7 + u * .2)
                if ((u / 250) % 5 == 0 && (v / 40) % 2 == 0) c -= 60
                val n = r.nextGaussian() * 6
                fun p(k: Double) = (c * k + n + r.nextGaussian() * 3).toInt().coerceIn(0, 255)
                out[y * w + x] = -0x1000000 or (p(1.0) shl 16) or (p(.95) shl 8) or p(.8)
            }
        }
        return ArrayPixels(w, h, out)
    }

    @Test fun full() {
        if (System.getProperty("aicam.speed") == null) return
        val a = shot(1, 0); val b = shot(2, 5); val c = shot(3, -7)
        repeat(3) { round ->
            val p = ArrayPixels(w, h, a.all.copyOf()); val said = StringBuilder("report speed $round:")
            fun <T> step(name: String, work: () -> T): T { val t = System.nanoTime(); return work().also { said.append(" $name ${(System.nanoTime() - t) / 1_000_000}") } }
            val m = step("grey") { Merge(p) }
            step("second") { m.add(b) }; step("third") { m.add(c) }
            step("clean") { Clean.run(p, m.grain!!, m::depth) }
            step("guess") { Grain.guess(p) }
            step("texture") { Finish.texture(p) }
            step("whole") { Lab.develop(ArrayPixels(w, h, a.all.copyOf()), listOf(Extra(0f) { it(b) }, Extra(0f) { it(c) }), 1f) }
            // What the screen shows first: the same in a fourth of the size.
            val u = w / 4
            fun small(q: ArrayPixels) = ArrayPixels(u, h / 4, IntArray(u * (h / 4)) { i -> q.all[i / u * 4 * w + i % u * 4] })
            val sa = small(a); val sb = small(b); val sc = small(c)
            step("screen") { Lab.develop(sa, listOf(Extra(0f) { it(sb) }, Extra(0f) { it(sc) }), 1f) }
            println(said)
        }
    }
}
