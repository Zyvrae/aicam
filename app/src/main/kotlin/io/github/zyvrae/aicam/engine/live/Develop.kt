package io.github.zyvrae.aicam.engine.live

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Matrix
import android.graphics.Rect
import android.os.Build
import android.util.Size
import io.github.zyvrae.aicam.engine.Film
import io.github.zyvrae.aicam.engine.LumaGrid
import io.github.zyvrae.aicam.engine.More
import io.github.zyvrae.aicam.engine.compared
import io.github.zyvrae.aicam.engine.finish.Done
import io.github.zyvrae.aicam.engine.finish.Extra
import io.github.zyvrae.aicam.engine.finish.Grain
import io.github.zyvrae.aicam.engine.finish.Lab
import io.github.zyvrae.aicam.engine.finish.Merge
import io.github.zyvrae.aicam.engine.finish.Moment
import io.github.zyvrae.aicam.engine.finish.Pixels
import io.github.zyvrae.aicam.engine.finish.parallel
import java.io.ByteArrayOutputStream
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import kotlin.math.roundToInt

/** The middle of a picture of [w] x [h] with the shape [aspect] (width / height), as large as it goes. */
fun middle(w: Int, h: Int, aspect: Float): Rect {
    val cw = minOf(w.toFloat(), h * aspect).roundToInt().coerceIn(1, w)
    val ch = minOf(h.toFloat(), w / aspect).roundToInt().coerceIn(1, h)
    val x = (w - cw) / 2
    val y = (h - ch) / 2
    return Rect(x, y, x + cw, y + ch)
}

/** The part of a photo of [w] x [h], as it lies in the file, that the finder showed. */
internal fun region(w: Int, h: Int, film: Film, aspect: Float): Rect {
    // Before turning, a sideways photo has its sides swapped, and so has the shape we want, and so has a stretch.
    val sideways = film.turn % 180 != 0
    val wide = if (sideways) 1 / film.stretch else film.stretch
    val cut = middle(w, h, if (sideways) 1 / aspect else aspect)
    // A squeezing camera left out two edges of what the finder showed. All the rest of it stays, so the photo gets narrower and nobody loses their head.
    if (wide > 1f) { val n = (cut.width() * wide).roundToInt().coerceAtMost(w); cut.left = (w - n) / 2; cut.right = cut.left + n }
    if (wide < 1f) { val n = (cut.height() / wide).roundToInt().coerceAtMost(h); cut.top = (h - n) / 2; cut.bottom = cut.top + n }
    return cut
}

/** The photo as the finder showed it: its middle in the finder's shape, upright, and mirrored for selfies. With [side] a smaller copy whose short side is near that. Null if it cannot be read. */
fun develop(film: Film, aspect: Float, side: Int? = null): Bitmap? {
    val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(film.jpeg, 0, film.jpeg.size, size)
    if (size.outWidth <= 0 || size.outHeight <= 0) return null
    val wide = if (film.turn % 180 != 0) 1 / film.stretch else film.stretch
    val cut = region(size.outWidth, size.outHeight, film, aspect)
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

/**
 * Several photos of one moment as one clean one, already cut to what the finder showed, but still lying as the camera gave it.
 * [small] is a phone with little memory. With [side] a smaller copy whose short side is about that. Null if there is not enough of it, or the photo cannot be read.
 */
internal fun developed(film: Film, aspect: Float, more: List<More>, small: Boolean, side: Int? = null, alive: () -> Boolean = { true }, spent: (String, Long) -> Unit = { _, _ -> }, strong: Boolean = false, natural: Boolean = false): Pair<ByteArray, Pair<Done, Size>>? {
    val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(film.jpeg, 0, film.jpeg.size, size)
    if (size.outWidth <= 0 || size.outHeight <= 0) return null
    val cut = region(size.outWidth, size.outHeight, film, aspect)
    // The four pixels of a very large photo say no more than one good one, and would not fit in memory twice.
    val most = if (small) 9_000_000L else 20_000_000L
    var sample = 1
    while (cut.width().toLong() * cut.height() / (sample * sample) > most) sample *= 2
    if (side != null) while (minOf(cut.width(), cut.height()) / (sample * 2) >= side) sample *= 2
    fun part(jpeg: ByteArray, cut: Rect, sample: Int): Bitmap? = decoded(jpeg, cut, sample)?.let { b ->
        val k = if (side == null) 1f else side.toFloat() / minOf(b.width, b.height)
        // Every photo of the moment the same way, so they still fit each other.
        if (k > .9f) b else Bitmap.createScaledBitmap(b, (b.width * k).roundToInt(), (b.height * k).roundToInt(), true).also { if (it !== b) b.recycle() }
    }
    val narrow = minOf(aspect, 1 / aspect)
    while (sample <= 8) {
        try {
            var base = part(film.jpeg, cut, sample) ?: return null
            if (!base.isMutable) base = base.copy(Bitmap.Config.ARGB_8888, true).also { base.recycle() }
            // The next photo is read while this one is laid over the first. In the order the lab asks for them.
            val order = more.sortedBy { if (it.stops < 0) 99f else it.stops }
            val ahead = arrayOfNulls<Future<Bitmap?>>(order.size)
            fun read(i: Int) { if (i < order.size && ahead[i] == null) ahead[i] = Reader.submit(Callable { if (alive()) part(order[i].jpeg, cut, sample) else null }) }
            val done = try {
                Lab.develop(BitmapPixels(base), order.mapIndexed { i, m ->
                    Extra(m.stops) { use ->
                        read(i); if (!small) read(i + 1)
                        val b = try { ahead[i]!!.get() } catch (e: ExecutionException) { if (e.cause is OutOfMemoryError) throw e.cause!!; null }
                        ahead[i] = null
                        if (b != null) { if (b.width == base.width && b.height == base.height) use(BitmapPixels(b)); b.recycle() }
                    }
                }, maxOf(1f, .75f / narrow), alive, spent, strong, natural) { to ->
                    // The first photo once more, for a step that did not earn its place.
                    part(film.jpeg, cut, sample)?.let { b -> BitmapPixels(b).let { from -> val rows = IntArray(b.width * 64); for (y in 0 until b.height step 64) { val n = minOf(64, b.height - y); from.read(y, n, rows); to.write(y, n, rows) } }; b.recycle() }
                }
            } finally { ahead.forEach { f -> if (f != null) runCatching { f.get()?.recycle() } } }
            if (!alive()) { base.recycle(); return null }
            val t0 = System.nanoTime()
            var w = base.width.toFloat(); var h = base.height.toFloat()
            if (film.turn % 180 != 0) { val t = w; w = h; h = t }
            if (film.stretch > 1) w /= film.stretch else h *= film.stretch
            val out = ByteArrayOutputStream(film.jpeg.size)
            if (!base.compress(Bitmap.CompressFormat.JPEG, if (side == null) 97 else 95, out)) return null
            base.recycle()
            spent("pack", (System.nanoTime() - t0) / 1_000_000)
            return out.toByteArray() to (done to Size(w.roundToInt(), h.roundToInt()))
        } catch (e: OutOfMemoryError) { sample *= 2 }
    }
    return null
}

private val Reader = Executors.newSingleThreadExecutor { Thread(it, "photos").apply { priority = Thread.NORM_PRIORITY - 1; isDaemon = true } }

private fun decoded(jpeg: ByteArray, cut: Rect, sample: Int): Bitmap? {
    val reader = if (Build.VERSION.SDK_INT >= 31) BitmapRegionDecoder.newInstance(jpeg, 0, jpeg.size)
    else @Suppress("DEPRECATION") BitmapRegionDecoder.newInstance(jpeg, 0, jpeg.size, false)
    return try { reader?.decodeRegion(cut, BitmapFactory.Options().apply { inSampleSize = sample; inMutable = true }) } finally { reader?.recycle() }
}

/** How strong the grain of a photo is in its own pixels, from a piece out of its middle. */
internal fun grainOf(jpeg: ByteArray): Float? = try {
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, o)
    val s = minOf(1024, o.outWidth, o.outHeight); val x = (o.outWidth - s) / 2; val y = (o.outHeight - s) / 2
    decoded(jpeg, Rect(x, y, x + s, y + s), 1)?.let { b -> Grain.guess(BitmapPixels(b)).total.also { b.recycle() } }
} catch (e: OutOfMemoryError) { null }

/** A quick small copy, lying as in the file. Null if it cannot be read. */
internal fun glance(jpeg: ByteArray): Bitmap? = try {
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, o)
    BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, BitmapFactory.Options().apply { inSampleSize = Integer.highestOneBit((minOf(o.outWidth, o.outHeight) / 600).coerceAtLeast(1)) })
} catch (e: OutOfMemoryError) { null }

/**
 * Which of these to build on: always the first, the moment the user chose. Another one only if the phone shook in the first and
 * not in that one, and nothing at all moved in between.
 */
internal fun steadier(photos: List<ByteArray>): Int {
    if (photos.size < 2) return 0
    val small = arrayOfNulls<Bitmap>(photos.size)
    parallel(photos.size) { small[it] = glance(photos[it]) }
    try {
        val first = small[0] ?: return 0
        val crisp = small.map { b -> if (b == null) 0f else Merge.sharpness(BitmapPixels(b), 1) }
        val top = crisp.indices.maxBy { crisp[it] }
        return if (top > 0 && crisp[top] > crisp[0] * 1.35f && Moment.same(BitmapPixels(first), BitmapPixels(small[top]!!))) top else 0
    } finally { small.forEach { it?.recycle() } }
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
