package io.github.zyvrae.aicam.coach

import io.github.zyvrae.aicam.engine.finish.Pixels
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * A few hundred brightness values of a view, to tell whether the phone still looks at the same thing. A little shake or
 * other light does not count, someone walking in does. Kept in memory only, and for minutes.
 */
class SameView private constructor(private val shape: Float, private val cells: FloatArray) {
    /** 0 is the same. Different scenes are around 1. */
    fun apart(o: SameView): Pair<Float, Float> {
        if (abs(shape - o.shape) > .02f) return 9f to 9f
        var sum = 0f; var most = 0f
        for (i in cells.indices) { val d = abs(cells[i] - o.cells[i]); sum += d; most = max(most, d) }
        return sum / cells.size to most
    }
    infix fun like(o: SameView) = apart(o).let { (mean, most) -> mean < .16f && most < 1.1f }

    companion object {
        private const val Side = 14
        fun of(p: Pixels): SameView {
            val sum = FloatArray(Side * Side); val n = IntArray(Side * Side); val row = IntArray(p.width)
            for (y in 0 until p.height) {
                p.read(y, 1, row)
                for (x in 0 until p.width) { val c = row[x]; val o = y * Side / p.height * Side + x * Side / p.width; sum[o] += .3f * (c shr 16 and 255) + .59f * (c shr 8 and 255) + .11f * (c and 255); n[o]++ }
            }
            for (i in sum.indices) sum[i] /= max(1, n[i]).toFloat()
            val mean = sum.average().toFloat()
            // A plain wall has almost nothing to compare. Its noise must not look like a change.
            val spread = max(sqrt(sum.map { (it - mean) * (it - mean) }.average().toFloat()), 8f)
            return SameView(p.width.toFloat() / p.height, FloatArray(sum.size) { (sum[it] - mean) / spread })
        }
    }
}
