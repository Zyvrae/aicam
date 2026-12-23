package io.github.zyvrae.aicam.engine.live

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Matrix
import android.graphics.Rect
import android.os.Build
import io.github.zyvrae.aicam.engine.Film
import kotlin.math.roundToInt

/** The middle of a picture of [w] x [h] with the shape [aspect] (width / height), as large as it goes. */
fun middle(w: Int, h: Int, aspect: Float): Rect {
    val cw = minOf(w.toFloat(), h * aspect).roundToInt().coerceIn(1, w)
    val ch = minOf(h.toFloat(), w / aspect).roundToInt().coerceIn(1, h)
    val x = (w - cw) / 2
    val y = (h - ch) / 2
    return Rect(x, y, x + cw, y + ch)
}

/** The photo as the finder showed it: its middle in the finder's shape, upright, and mirrored for selfies. Null if it cannot be read. */
fun develop(film: Film, aspect: Float): Bitmap? {
    val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(film.jpeg, 0, film.jpeg.size, size)
    if (size.outWidth <= 0 || size.outHeight <= 0) return null
    // Before turning, a sideways photo has its sides swapped, and so has the shape we want.
    val cut = middle(size.outWidth, size.outHeight, if (film.turn % 180 == 0) aspect else 1 / aspect)
    return try { develop(film, cut, 1) } catch (e: OutOfMemoryError) { develop(film, cut, 2) }
}

private fun develop(film: Film, cut: Rect, sample: Int): Bitmap? {
    val reader = if (Build.VERSION.SDK_INT >= 31) BitmapRegionDecoder.newInstance(film.jpeg, 0, film.jpeg.size)
    else @Suppress("DEPRECATION") BitmapRegionDecoder.newInstance(film.jpeg, 0, film.jpeg.size, false)
    val raw = try { reader?.decodeRegion(cut, BitmapFactory.Options().apply { inSampleSize = sample }) } finally { reader?.recycle() } ?: return null
    if (film.turn == 0 && !film.mirror) return raw
    val m = Matrix().apply { postRotate(film.turn.toFloat()); if (film.mirror) postScale(-1f, 1f) }
    return Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, false).also { if (it !== raw) raw.recycle() }
}
