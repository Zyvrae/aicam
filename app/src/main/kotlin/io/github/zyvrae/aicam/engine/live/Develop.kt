package io.github.zyvrae.aicam.engine.live

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Matrix
import android.graphics.Rect
import android.os.Build
import io.github.zyvrae.aicam.engine.Film
import io.github.zyvrae.aicam.engine.LumaGrid
import io.github.zyvrae.aicam.engine.compared
import io.github.zyvrae.aicam.engine.finish.Merge
import io.github.zyvrae.aicam.engine.finish.Pixels
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt

/** The middle of a picture of [w] x [h] with the shape [aspect] (width / height), as large as it goes. */
fun middle(w: Int, h: Int, aspect: Float): Rect {
    val cw = minOf(w.toFloat(), h * aspect).roundToInt().coerceIn(1, w)
    val ch = minOf(h.toFloat(), w / aspect).roundToInt().coerceIn(1, h)
    val x = (w - cw) / 2
    val y = (h - ch) / 2
    return Rect(x, y, x + cw, y + ch)
}

/** The photo as the finder showed it: its middle in the finder's shape, upright, and mirrored for selfies. With [side] a smaller copy whose short side is near that. Null if it cannot be read. */
fun develop(film: Film, aspect: Float, side: Int? = null): Bitmap? {
    val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(film.jpeg, 0, film.jpeg.size, size)
    if (size.outWidth <= 0 || size.outHeight <= 0) return null
    // Before turning, a sideways photo has its sides swapped, and so has the shape we want, and so has a stretch.
    val sideways = film.turn % 180 != 0
    val wide = if (sideways) 1 / film.stretch else film.stretch
    val cut = middle(size.outWidth, size.outHeight, if (sideways) 1 / aspect else aspect)
    // A squeezing camera left out two edges of what the finder showed. All the rest of it stays, so the photo gets narrower and nobody loses their head.
    if (wide > 1f) { val w = (cut.width() * wide).roundToInt().coerceAtMost(size.outWidth); cut.left = (size.outWidth - w) / 2; cut.right = cut.left + w }
    if (wide < 1f) { val h = (cut.height() / wide).roundToInt().coerceAtMost(size.outHeight); cut.top = (size.outHeight - h) / 2; cut.bottom = cut.top + h }
    if (wide != 1f) return try { straight(film, cut, wide, side, 1) } catch (e: OutOfMemoryError) { straight(film, cut, wide, side, 2) }
    if (side != null) {
        val short = minOf(cut.width(), cut.height())
        val raw = develop(film, cut, Integer.highestOneBit((short / side).coerceAtLeast(1))) ?: return null
        val k = side.toFloat() / minOf(raw.width, raw.height)
        return if (k > .9f) raw else Bitmap.createScaledBitmap(raw, (raw.width * k).roundToInt(), (raw.height * k).roundToInt(), true).also { if (it !== raw) raw.recycle() }
    }
    return try { develop(film, cut, 1) } catch (e: OutOfMemoryError) { develop(film, cut, 2) }
}

/** A stretched photo in its true shape: the side the camera made too long is squeezed back, so nothing is made up. */
private fun straight(film: Film, cut: Rect, wide: Float, side: Int?, sample: Int): Bitmap? {
    val less = if (side == null) sample else maxOf(sample, Integer.highestOneBit((minOf(cut.width(), cut.height()) * .75f / side).toInt().coerceAtLeast(1)))
    val raw = develop(film, cut, less) ?: return null
    // In the photo as it stands now, after turning.
    val s = film.stretch
    var w = raw.width.toFloat(); var h = raw.height.toFloat()
    if (s > 1) w /= s else h *= s
    val k = if (side == null) 1f else minOf(1f, side / minOf(w, h))
    return Bitmap.createScaledBitmap(raw, (w * k).roundToInt().coerceAtLeast(1), (h * k).roundToInt().coerceAtLeast(1), true).also { if (it !== raw) raw.recycle() }
}

/** A small upright copy of the photo's brightness, as the camera sent it, to compare with the live frame. Null if it cannot be read. */
fun outline(film: Film): LumaGrid? = try {
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(film.jpeg, 0, film.jpeg.size, o)
    val read = BitmapFactory.Options().apply { inSampleSize = Integer.highestOneBit((minOf(o.outWidth, o.outHeight) / 288).coerceAtLeast(1)) }
    BitmapFactory.decodeByteArray(film.jpeg, 0, film.jpeg.size, read)?.let { raw ->
        val up = if (film.turn == 0) raw else Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, Matrix().apply { postRotate(film.turn.toFloat()) }, false)
        val g = if (film.turn % 180 == 0) compared(o.outWidth, o.outHeight) else compared(o.outHeight, o.outWidth)
        val small = Bitmap.createScaledBitmap(up, g.width * 3, g.height * 3, true)
        val w = small.width; val px = IntArray(w * small.height).also { small.getPixels(it, 0, w, 0, 0, w, small.height) }
        for (y in 0 until g.height) for (x in 0 until g.width) {
            var v = 0
            for (n in 0 until 9) { val c = px[(y * 3 + n / 3) * w + x * 3 + n % 3]; v += ((c shr 16 and 255) * 77 + (c shr 8 and 255) * 150 + (c and 255) * 29) shr 8 }
            g.cells[y * g.width + x] = (v / 9).toByte()
        }
        g
    }
} catch (e: OutOfMemoryError) { null }

/** The photo with less grain, where there are more of the same moment. The phone's memory decides: null means the photo stays as it is. */
fun merged(film: Film): ByteArray? {
    if (film.others.isEmpty()) return null
    val read = BitmapFactory.Options().apply { inMutable = true }
    return try {
        val base = BitmapFactory.decodeByteArray(film.jpeg, 0, film.jpeg.size, read) ?: return null
        val others = film.others.mapNotNull { BitmapFactory.decodeByteArray(it, 0, it.size) }.filter { it.width == base.width && it.height == base.height }
        if (others.isEmpty()) return null
        Merge.into(BitmapPixels(base), others.map(::BitmapPixels))
        others.forEach { it.recycle() }
        ByteArrayOutputStream(film.jpeg.size).also { base.compress(Bitmap.CompressFormat.JPEG, 97, it) }.toByteArray().also { base.recycle() }
    } catch (e: OutOfMemoryError) { null }
}

/** Rows of a picture, written into [to]. Several threads may read at the same time. */
class BitmapPixels(private val b: Bitmap, private val to: Bitmap = b) : Pixels {
    override val width get() = b.width
    override val height get() = b.height
    override fun read(y: Int, rows: Int, into: IntArray) = b.getPixels(into, 0, width, 0, y, width, rows)
    override fun write(y: Int, rows: Int, from: IntArray) = to.setPixels(from, 0, width, 0, y, width, rows)
}

private fun develop(film: Film, cut: Rect, sample: Int): Bitmap? {
    val reader = if (Build.VERSION.SDK_INT >= 31) BitmapRegionDecoder.newInstance(film.jpeg, 0, film.jpeg.size)
    else @Suppress("DEPRECATION") BitmapRegionDecoder.newInstance(film.jpeg, 0, film.jpeg.size, false)
    val raw = try { reader?.decodeRegion(cut, BitmapFactory.Options().apply { inSampleSize = sample }) } finally { reader?.recycle() } ?: return null
    if (film.turn == 0 && !film.mirror) return raw
    val m = Matrix().apply { postRotate(film.turn.toFloat()); if (film.mirror) postScale(-1f, 1f) }
    return Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, false).also { if (it !== raw) raw.recycle() }
}
