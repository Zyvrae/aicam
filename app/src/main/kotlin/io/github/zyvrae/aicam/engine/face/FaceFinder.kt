package io.github.zyvrae.aicam.engine.face

import io.github.zyvrae.aicam.coach.Face
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** An upright picture to look for faces in. Coordinates are pixels. */
interface FacePicture {
    val width: Int
    val height: Int
    /** 0xRRGGBB */
    fun colour(x: Int, y: Int): Int
    fun light(x: Int, y: Int): Int
}

/**
 * Finds faces on the phone. It needs no connection and keeps nothing.
 * One finder belongs to one thread.
 */
class FaceFinder(private val weights: FloatArray) {
    private val nets = HashMap<Long, FaceNet>()
    /** The longer side the net looks at. Larger sees smaller faces and takes longer. */
    @Volatile var side = Fine

    private fun net(w: Int, h: Int) = nets.getOrPut(w.toLong() shl 32 or h.toLong()) {
        // Only the shapes in use. Turning the phone makes a new one.
        if (nets.size > 3) nets.clear()
        FaceNet(weights, w, h)
    }

    fun find(p: FacePicture, least: Float = .68f): List<Face> {
        val k = side.toFloat() / max(p.width, p.height)
        // The net needs multiples of 32. The rest stays black.
        val w = (p.width * k).roundToInt()
        val h = (p.height * k).roundToInt()
        val net = net((w + 31) / 32 * 32, (h + 31) / 32 * 32)
        fill(net.input, p, w, h)
        val hits = ArrayList<FloatArray>()
        net.run(least) { hits += it }
        return apart(hits).map { read(it, p, w, h) }
    }

    /** Two samples each way per pixel, so thin lines do not flicker. */
    /** Looks into the shadows first, for faces against the light. A little worse in good light. */
    var lift = false
    private val lifted = FloatArray(256) { 255 * kotlin.math.sqrt(it / 255f) }

    private fun fill(into: Layer, p: FacePicture, w: Int, h: Int) {
        java.util.Arrays.fill(into.v, 0f)
        val blue = into.v
        val n = into.plane
        val sx = p.width.toFloat() / w
        val sy = p.height.toFloat() / h
        for (y in 0 until h) {
            val y0 = ((y + .25f) * sy).toInt().coerceAtMost(p.height - 1)
            val y1 = ((y + .75f) * sy).toInt().coerceAtMost(p.height - 1)
            val row = y * into.width
            for (x in 0 until w) {
                val x0 = ((x + .25f) * sx).toInt().coerceAtMost(p.width - 1)
                val x1 = ((x + .75f) * sx).toInt().coerceAtMost(p.width - 1)
                val a = p.colour(x0, y0); val b = p.colour(x1, y1)
                blue[row + x] = ((a and 255) + (b and 255)) / 2f
                blue[n + row + x] = ((a shr 8 and 255) + (b shr 8 and 255)) / 2f
                blue[2 * n + row + x] = ((a shr 16 and 255) + (b shr 16 and 255)) / 2f
                if (lift) for (c in 0..2) (c * n + row + x).let { blue[it] = lifted[blue[it].toInt()] }
            }
        }
    }

    /** Several hits on one face become the surest one. */
    private fun apart(hits: List<FloatArray>): List<FloatArray> {
        val kept = ArrayList<FloatArray>()
        for (f in hits.sortedByDescending { it[0] }) if (kept.none { same(it, f) }) kept += f
        return kept
    }

    private fun same(a: FloatArray, b: FloatArray): Boolean {
        val w = min(a[1] + a[3], b[1] + b[3]) - max(a[1], b[1])
        val h = min(a[2] + a[4], b[2] + b[4]) - max(a[2], b[2])
        return w > 0 && h > 0 && w * h > .3f * (a[3] * a[4] + b[3] * b[4] - w * h)
    }

    private fun read(f: FloatArray, p: FacePicture, w: Int, h: Int): Face {
        fun x(i: Int) = f[i] / w
        fun y(i: Int) = f[i] / h
        val eyeX = (x(5) + x(7)) / 2
        val eyeY = (y(6) + y(8)) / 2
        // From the front the nose is under the middle of the eyes. Turned away it moves to one side, and the eyes get closer.
        val across = max(abs(f[7] - f[5]), f[3] * .18f) / w
        val turn = ((x(9) - eyeX) / across * 1.6f).coerceIn(-1f, 1f)
        val face = Face(x(1), y(2), (f[1] + f[3]) / w, (f[2] + f[4]) / h, f[0], turn, eyeY)
        val look = measure(face, floatArrayOf(x(5), y(6), x(7), y(8)), p)
        return face.copy(light = look[0], open = look[1], sharp = look[2])
    }

    /** Brightness, open eyes and sharpness, from the picture itself. */
    private fun measure(f: Face, eyes: FloatArray, p: FacePicture): FloatArray {
        val x0 = ((f.left + f.width * .15f) * p.width).toInt().coerceIn(1, p.width - 2)
        val x1 = ((f.right - f.width * .15f) * p.width).toInt().coerceIn(1, p.width - 2)
        val y0 = ((f.top + f.height * .1f) * p.height).toInt().coerceIn(1, p.height - 2)
        val y1 = ((f.bottom - f.height * .1f) * p.height).toInt().coerceIn(1, p.height - 2)
        if (x1 - x0 < 4 || y1 - y0 < 4) return floatArrayOf(-1f, -1f, -1f)
        val step = max(1, (x1 - x0) / 48)
        var sum = 0L; var n = 0; var edges = 0L
        for (y in y0 until y1 step step) for (x in x0 until x1 step step) {
            val c = p.light(x, y)
            sum += c; n++
            // At the picture's own scale, whatever the step: blur shows between neighbours.
            edges += abs(4 * c - p.light(x - 1, y) - p.light(x + 1, y) - p.light(x, y - 1) - p.light(x, y + 1))
        }
        val light = sum.toFloat() / n
        val open = (openness(eyes[0], eyes[1], f, p) + openness(eyes[2], eyes[3], f, p)) / 2
        return floatArrayOf(light, open, edges.toFloat() / n / (light + 12))
    }

    /**
     * An open eye is a dark round spot between lighter lids, several rows high. A closed one is a thin dark line.
     * So: how tall the dark part is in the middle of the eye, as a share of the face.
     */
    private fun openness(ex: Float, ey: Float, f: Face, p: FacePicture): Float {
        val half = f.width * p.width * .07f
        val reach = f.height * p.height * .085f
        if (reach < 3) return -1f
        val cx = ex * p.width; val cy = ey * p.height
        val rows = 17
        val line = FloatArray(rows)
        for (r in 0 until rows) {
            val y = (cy + (r / 8f - 1) * reach).toInt().coerceIn(0, p.height - 1)
            var s = 0f
            for (c in -3..3) s += p.light((cx + c / 3f * half).toInt().coerceIn(0, p.width - 1), y)
            line[r] = s / 7
        }
        val dark = line.min(); val bright = (line.take(4).average() + line.takeLast(4).average()).toFloat() / 2
        if (bright - dark < 8) return 0f
        return line.sumOf { ((bright - it) / (bright - dark)).coerceIn(0f, 1f).toDouble() }.toFloat() / rows
    }

    companion object { const val Fine = 384; const val Quick = 256 }
}
