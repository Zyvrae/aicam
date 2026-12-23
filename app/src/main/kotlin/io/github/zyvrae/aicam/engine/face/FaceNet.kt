package io.github.zyvrae.aicam.engine.face

import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.exp

/** Numbers for [channels] pictures of [width] x [height], one after the other. */
internal class Layer(val channels: Int, val width: Int, val height: Int) {
    val plane = width * height
    val v = FloatArray(channels * plane)
}

/**
 * Runs YuNet, a small open face detector (see assets/faces-licence.txt). Five simple operations, so no library is
 * needed. Not for use from two threads at once. [width] and [height] must be multiples of 32.
 */
internal class FaceNet(weights: FloatArray, val width: Int, val height: Int) {
    private var read = 0
    private val all = weights
    private fun take(n: Int) = all.copyOfRange(read, read + n).also { read += n }

    /** Red, green and blue in the order the net wants: blue first, 0 to 255. */
    val input = Layer(3, width, height)

    private inner class First(val into: Layer) {
        val w = take(into.channels * 3 * 9); val b = take(into.channels)
        /** 3 x 3, every second pixel. */
        fun run(from: Layer) {
            val fw = from.width; val fh = from.height
            for (o in 0 until into.channels) {
                val at = o * into.plane
                java.util.Arrays.fill(into.v, at, at + into.plane, b[o])
                for (c in 0 until 3) for (ky in 0..2) for (kx in 0..2) {
                    val k = w[(o * 3 + c) * 9 + ky * 3 + kx]
                    for (y in 0 until into.height) {
                        val sy = y * 2 + ky - 1
                        if (sy < 0 || sy >= fh) continue
                        val row = c * from.plane + sy * fw + kx - 1
                        val first = if (kx == 0) 1 else 0
                        val last = if ((into.width - 1) * 2 + kx - 1 >= fw) into.width - 1 else into.width
                        val to = at + y * into.width
                        for (x in first until last) into.v[to + x] += k * from.v[row + 2 * x]
                    }
                }
            }
            positive(into)
        }
    }

    /** A 1 x 1 step that mixes the channels, then 3 x 3 on each channel by itself. */
    private inner class Pair(channels: Int, val into: Layer, val relu: Boolean = true) {
        val n = channels
        val w1 = take(into.channels * n); val b1 = take(into.channels)
        val w3 = take(into.channels * 9); val b3 = take(into.channels)
        val mid = FloatArray(into.plane)

        fun run(from: Layer) {
            val p = into.plane
            for (o in 0 until into.channels) {
                java.util.Arrays.fill(mid, b1[o])
                var c = 0
                while (c + 4 <= n) { mix4(from.v, c * p, p, w1, o * n + c); c += 4 }
                while (c < n) { val k = w1[o * n + c]; val at = c * p; for (i in 0 until p) mid[i] += k * from.v[at + i]; c++ }
                spread(o * p, o * 9, b3[o])
            }
            if (relu) positive(into)
        }

        // Written as plain straight loops, which the phone's compiler turns into vector instructions.
        private fun mix4(f: FloatArray, a0: Int, p: Int, w: FloatArray, at: Int) {
            val k0 = w[at]; val k1 = w[at + 1]; val k2 = w[at + 2]; val k3 = w[at + 3]
            val a1 = a0 + p; val a2 = a1 + p; val a3 = a2 + p
            val m = mid
            for (i in 0 until p) m[i] += k0 * f[a0 + i] + k1 * f[a1 + i] + k2 * f[a2 + i] + k3 * f[a3 + i]
        }

        private fun spread(at: Int, k: Int, bias: Float) {
            val w = into.width; val h = into.height; val out = into.v; val m = mid
            java.util.Arrays.fill(out, at, at + w * h, bias)
            for (dy in -1..1) {
                val l = w3[k + (dy + 1) * 3]; val c = w3[k + (dy + 1) * 3 + 1]; val r = w3[k + (dy + 1) * 3 + 2]
                for (y in maxOf(0, -dy) until minOf(h, h - dy)) {
                    val to = at + y * w
                    val s = (y + dy) * w
                    val s0 = s - 1; val s2 = s + 1
                    for (x in 1 until w - 1) out[to + x] += l * m[s0 + x] + c * m[s + x] + r * m[s2 + x]
                    out[to] += c * m[s] + r * m[s + 1]
                    out[to + w - 1] += l * m[s + w - 2] + c * m[s + w - 1]
                }
            }
        }
    }

    private fun positive(l: Layer) { val v = l.v; for (i in v.indices) v[i] = maxOf(v[i], 0f) }

    private fun halve(from: Layer, into: Layer) {
        for (c in 0 until from.channels) for (y in 0 until into.height) {
            val a = c * from.plane + 2 * y * from.width
            val b = a + from.width
            val to = c * into.plane + y * into.width
            for (x in 0 until into.width) into.v[to + x] = maxOf(maxOf(from.v[a + 2 * x], from.v[a + 2 * x + 1]), maxOf(from.v[b + 2 * x], from.v[b + 2 * x + 1]))
        }
    }

    /** [into] = [big] + [small] at twice its size. */
    private fun join(big: Layer, small: Layer, into: Layer) {
        for (c in 0 until big.channels) for (y in 0 until big.height) {
            val a = c * big.plane + y * big.width
            val s = c * small.plane + y / 2 * small.width
            for (x in 0 until big.width) into.v[a + x] = big.v[a + x] + small.v[s + x / 2]
        }
    }

    private fun layer(channels: Int, step: Int) = Layer(channels, width / step, height / step)

    // In the order the weights are stored.
    private val first = First(layer(16, 2))
    private val a = Pair(16, layer(16, 2)); private val aHalf = layer(16, 4)
    private val b1 = Pair(16, layer(16, 4)); private val b2 = Pair(16, layer(32, 4))
    private val c1 = Pair(32, layer(32, 4)); private val c2 = Pair(32, layer(64, 4)); private val cHalf = layer(64, 8)
    private val d1 = Pair(64, layer(64, 8)); private val d2 = Pair(64, layer(64, 8)); private val dHalf = layer(64, 16)
    private val e1 = Pair(64, layer(64, 16)); private val e2 = Pair(64, layer(64, 16)); private val eHalf = layer(64, 32)
    private val f1 = Pair(64, layer(64, 32)); private val f2 = Pair(64, layer(64, 32))
    private val n32 = Pair(64, layer(64, 32))
    private val j16 = layer(64, 16); private val n16 = Pair(64, layer(64, 16))
    private val j8 = layer(64, 8); private val n8 = Pair(64, layer(64, 8))
    private val steps = intArrayOf(8, 16, 32)
    private fun heads(channels: Int) = steps.map { Pair(64, layer(channels, it), relu = false) }
    private val cls = heads(1); private val box = heads(4); private val obj = heads(1); private val points = heads(10)

    init { require(read == weights.size) { "wrong weights" } }

    /** Calls [found] with score, x, y, width, height and ten numbers for eyes, nose and mouth, in input pixels. */
    fun run(least: Float, found: (FloatArray) -> Unit) {
        first.run(input)
        a.run(first.into); halve(a.into, aHalf)
        b1.run(aHalf); b2.run(b1.into)
        c1.run(b2.into); c2.run(c1.into); halve(c2.into, cHalf)
        d1.run(cHalf); d2.run(d1.into); halve(d2.into, dHalf)
        e1.run(dHalf); e2.run(e1.into); halve(e2.into, eHalf)
        f1.run(eHalf); f2.run(f1.into)
        n32.run(f2.into)
        join(e2.into, n32.into, j16); n16.run(j16)
        join(d2.into, n16.into, j8); n8.run(j8)
        steps.forEachIndexed { i, step ->
            val from = (if (i == 0) n8 else if (i == 1) n16 else n32).into
            cls[i].run(from); obj[i].run(from)
            val hits = ArrayList<Int>()
            val c = cls[i].into; val o = obj[i].into
            for (at in 0 until c.plane) if (c.v[at] > -6 && o.v[at] > -6 && sure(c.v[at]) * sure(o.v[at]) >= least * least) hits += at
            if (hits.isEmpty()) return@forEachIndexed
            box[i].run(from); points[i].run(from)
            val b = box[i].into; val k = points[i].into
            for (at in hits) {
                val x = at % c.width; val y = at / c.width
                val w = exp(b.v[2 * b.plane + at]) * step; val h = exp(b.v[3 * b.plane + at]) * step
                val out = FloatArray(15)
                out[0] = kotlin.math.sqrt(sure(c.v[at]) * sure(o.v[at]))
                out[1] = (x + b.v[at]) * step - w / 2; out[2] = (y + b.v[b.plane + at]) * step - h / 2; out[3] = w; out[4] = h
                for (n in 0 until 5) { out[5 + 2 * n] = (x + k.v[2 * n * k.plane + at]) * step; out[6 + 2 * n] = (y + k.v[(2 * n + 1) * k.plane + at]) * step }
                found(out)
            }
        }
    }

    private fun sure(v: Float) = 1 / (1 + exp(-v))

    companion object {
        fun weights(from: InputStream): FloatArray {
            val bytes = from.use { it.readBytes() }
            return FloatArray(bytes.size / 4).also { ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(it) }
        }
    }
}
