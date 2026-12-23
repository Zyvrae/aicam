package io.github.zyvrae.aicam.engine.face

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import io.github.zyvrae.aicam.coach.Face
import io.github.zyvrae.aicam.coach.bestOf
import io.github.zyvrae.aicam.engine.FaceEngine
import io.github.zyvrae.aicam.engine.Film
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

fun faceFinder(context: Context) = FaceFinder(context.assets.open("faces.bin").use(FaceNet::weights))

/** Faces in photos: for a scan, and to choose from a burst. One at a time. */
class PhotoFaces(private val context: Context) : FaceEngine {
    private val one = Dispatchers.Default.limitedParallelism(1)
    private val finder by lazy { faceFinder(context) }

    override suspend fun find(picture: Bitmap, least: Float): List<Face> = withContext(one) { finder.find(Pixels(picture), least) }

    override suspend fun best(films: List<Film>): Int = withContext(one) {
        bestOf(films.map { film -> small(film)?.let { finder.find(Pixels(it)) }.orEmpty() })
    }

    /** About 1000 pixels are enough to tell open eyes, and quick to read. */
    private fun small(film: Film): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(film.jpeg, 0, film.jpeg.size, o)
        val read = BitmapFactory.Options().apply { inSampleSize = Integer.highestOneBit((minOf(o.outWidth, o.outHeight) / 700).coerceAtLeast(1)) }
        val raw = BitmapFactory.decodeByteArray(film.jpeg, 0, film.jpeg.size, read) ?: return null
        return if (film.turn == 0) raw else Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, Matrix().apply { postRotate(film.turn.toFloat()) }, false)
    }
}

private class Pixels(b: Bitmap) : FacePicture {
    override val width = b.width
    override val height = b.height
    private val all = IntArray(width * height).also { (if (b.config == Bitmap.Config.HARDWARE) b.copy(Bitmap.Config.ARGB_8888, false) else b).getPixels(it, 0, width, 0, 0, width, height) }
    override fun colour(x: Int, y: Int) = all[y * width + x] and 0xFFFFFF
    override fun light(x: Int, y: Int): Int { val c = all[y * width + x]; return ((c shr 16 and 255) * 77 + (c shr 8 and 255) * 150 + (c and 255) * 29) shr 8 }
}

/** A camera frame, copied so the camera can have it back, and read upright. */
class CameraPicture : FacePicture {
    private var w = 0; private var h = 0
    private var turn = 0
    private var mirror = false
    private var y = ByteArray(0); private var u = ByteArray(0); private var v = ByteArray(0)
    override val width get() = if (turn % 180 == 0) w else h
    override val height get() = if (turn % 180 == 0) h else w

    fun take(planes: Array<out androidx.camera.core.ImageProxy.PlaneProxy>, w: Int, h: Int, turn: Int, mirror: Boolean) {
        this.w = w; this.h = h; this.turn = turn; this.mirror = mirror
        if (y.size != w * h) { y = ByteArray(w * h); u = ByteArray(w / 2 * (h / 2)); v = ByteArray(w / 2 * (h / 2)) }
        copy(planes[0], y, w, h); copy(planes[1], u, w / 2, h / 2); copy(planes[2], v, w / 2, h / 2)
    }

    private var line = ByteArray(0)
    private fun copy(p: androidx.camera.core.ImageProxy.PlaneProxy, to: ByteArray, w: Int, h: Int) {
        val from = p.buffer.duplicate()
        val step = p.pixelStride
        val need = (w - 1) * step + 1
        if (line.size < need) line = ByteArray(need)
        for (j in 0 until h) {
            from.position(j * p.rowStride)
            if (step == 1) from.get(to, j * w, w)
            else { from.get(line, 0, need); for (i in 0 until w) to[j * w + i] = line[i * step] }
        }
    }

    /** From upright to where it lies in the camera's own picture. */
    private inline fun <T> at(x: Int, y: Int, use: (Int, Int) -> T): T {
        val a = if (mirror) width - 1 - x else x
        return when (turn) {
            90 -> use(y, h - 1 - a)
            180 -> use(w - 1 - a, h - 1 - y)
            270 -> use(w - 1 - y, a)
            else -> use(a, y)
        }
    }

    override fun light(x: Int, y: Int): Int = at(x, y) { sx, sy -> this.y[sy * w + sx].toInt() and 255 }

    override fun colour(x: Int, y: Int): Int = at(x, y) { sx, sy ->
        val l = this.y[sy * w + sx].toInt() and 255
        val c = (sy / 2).coerceAtMost(h / 2 - 1) * (w / 2) + (sx / 2).coerceAtMost(w / 2 - 1)
        val cb = (u[c].toInt() and 255) - 128
        val cr = (v[c].toInt() and 255) - 128
        val r = (l + (359 * cr shr 8)).coerceIn(0, 255)
        val g = (l - (88 * cb + 183 * cr shr 8)).coerceIn(0, 255)
        val b = (l + (454 * cb shr 8)).coerceIn(0, 255)
        r shl 16 or (g shl 8) or b
    }
}
