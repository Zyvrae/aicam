package io.github.zyvrae.aicam.engine.live

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Matrix
import android.graphics.Rect
import android.os.Build
import io.github.zyvrae.aicam.engine.Film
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
    // Before turning, a sideways photo has its sides swapped, and so has the shape we want.
    val cut = middle(size.outWidth, size.outHeight, if (film.turn % 180 == 0) aspect else 1 / aspect)
    if (side != null) {
        val short = minOf(cut.width(), cut.height())
        val raw = develop(film, cut, Integer.highestOneBit((short / side).coerceAtLeast(1))) ?: return null
        val k = side.toFloat() / minOf(raw.width, raw.height)
        return if (k > .9f) raw else Bitmap.createScaledBitmap(raw, (raw.width * k).roundToInt(), (raw.height * k).roundToInt(), true).also { if (it !== raw) raw.recycle() }
    }
    return try { develop(film, cut, 1) } catch (e: OutOfMemoryError) { develop(film, cut, 2) }
}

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

/** Rows of a picture. Several threads may read at the same time. */
class BitmapPixels(private val b: Bitmap) : Pixels {
    override val width get() = b.width
    override val height get() = b.height
    override fun read(y: Int, rows: Int, into: IntArray) = b.getPixels(into, 0, width, 0, y, width, rows)
    override fun write(y: Int, rows: Int, from: IntArray) = b.setPixels(from, 0, width, 0, y, width, rows)
}

private fun develop(film: Film, cut: Rect, sample: Int): Bitmap? {
    val reader = if (Build.VERSION.SDK_INT >= 31) BitmapRegionDecoder.newInstance(film.jpeg, 0, film.jpeg.size)
    else @Suppress("DEPRECATION") BitmapRegionDecoder.newInstance(film.jpeg, 0, film.jpeg.size, false)
    val raw = try { reader?.decodeRegion(cut, BitmapFactory.Options().apply { inSampleSize = sample }) } finally { reader?.recycle() } ?: return null
    if (film.turn == 0 && !film.mirror) return raw
    val m = Matrix().apply { postRotate(film.turn.toFloat()); if (film.mirror) postScale(-1f, 1f) }
    return Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, false).also { if (it !== raw) raw.recycle() }
}
