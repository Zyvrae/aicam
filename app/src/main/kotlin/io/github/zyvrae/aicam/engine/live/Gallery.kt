package io.github.zyvrae.aicam.engine.live

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.MediaStore.Images.Media
import io.github.zyvrae.aicam.engine.Film
import io.github.zyvrae.aicam.engine.NotSaved
import io.github.zyvrae.aicam.engine.PhotoStore
import io.github.zyvrae.aicam.engine.SaveResult
import io.github.zyvrae.aicam.engine.Saved
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

private const val Folder = "AI Cam"

/** The phone's own gallery, folder `Pictures/AI Cam`. One photo at a time, as a full one takes a lot of memory. */
class Gallery(private val context: Context, private val io: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1)) : PhotoStore {
    private val files get() = context.contentResolver
    private val modern = Build.VERSION.SDK_INT >= 29
    private val shelf: Uri = if (modern) Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) else Media.EXTERNAL_CONTENT_URI

    override suspend fun save(film: Film, aspect: Float): SaveResult {
        val taken = System.currentTimeMillis()
        val clock = LocalDateTime.now()
        return withContext(io + NonCancellable) {
            var uri: Uri? = null
            // Finished here first, so the gallery never holds half a photo.
            val draft = File(context.cacheDir, "photo.jpg")
            try {
                val picture = develop(merged(film)?.let { Film(it, film.turn, film.mirror) } ?: film, aspect) ?: return@withContext NotSaved.NoPicture
                val values = ContentValues().apply {
                    val name = "AICam_" + clock.format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS")) + ".jpg"
                    put(Media.DISPLAY_NAME, name)
                    put(Media.MIME_TYPE, "image/jpeg")
                    put(Media.DATE_TAKEN, taken)
                    put(Media.WIDTH, picture.width)
                    put(Media.HEIGHT, picture.height)
                    if (modern) { put(Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/$Folder"); put(Media.IS_PENDING, 1) }
                    else @Suppress("DEPRECATION") {
                        val folder = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), Folder).apply { mkdirs() }
                        put(Media.DATA, File(folder, name).path)
                    }
                }
                fun write() = draft.outputStream().use { if (!picture.compress(Bitmap.CompressFormat.JPEG, 95, it)) throw IOException("not written") }
                write()
                // Missing details are no reason to lose the photo. A failed try may have spoiled the file, so write it again.
                if (runCatching { describe(draft, film.jpeg, clock) }.isFailure) write()
                picture.recycle()
                uri = files.insert(shelf, values) ?: throw IOException("no place given")
                files.openOutputStream(uri)?.use { to -> draft.inputStream().use { it.copyTo(to) } } ?: throw IOException("not opened")
                if (modern) files.update(uri, ContentValues().apply { put(Media.IS_PENDING, 0) }, null, null)
                Saved(uri)
            } catch (e: Exception) {
                // Leave nothing half written.
                uri?.let { runCatching { files.delete(it, null, null) } }
                why(e)
            } finally { draft.delete() }
        }
    }

    private fun why(e: Exception): NotSaved {
        val allowed = modern || context.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) == android.content.pm.PackageManager.PERMISSION_GRANTED
        // A full phone says so in different ways, so also look how much room there is.
        val full = generateSequence<Throwable>(e) { it.cause }.any { "ENOSPC" in it.message.orEmpty() } || context.cacheDir.usableSpace < 20_000_000
        return if (full) NotSaved.NoRoom else if (!allowed || e is SecurityException) NotSaved.NotAllowed else NotSaved.Other
    }

    /** Time and camera settings, copied by name, so a place can never come along. */
    private fun describe(photo: File, jpeg: ByteArray, clock: LocalDateTime) {
        val from = ExifInterface(jpeg.inputStream())
        val to = ExifInterface(photo.path)
        Copied.forEach { tag -> from.getAttribute(tag)?.let { to.setAttribute(tag, it) } }
        val time = clock.format(DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss"))
        listOf(ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED).forEach { to.setAttribute(it, time) }
        to.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
        to.setAttribute(ExifInterface.TAG_SOFTWARE, "AI Cam")
        to.saveAttributes()
    }

    override suspend fun all(): List<Saved> = withContext(io) {
        val (where, what) = if (modern) "${Media.RELATIVE_PATH} = ?" to "${Environment.DIRECTORY_PICTURES}/$Folder/"
        else @Suppress("DEPRECATION") ("${Media.DATA} LIKE ?" to "%/${Environment.DIRECTORY_PICTURES}/$Folder/%")
        // Without permission on old phones this throws; there is then nothing to show.
        runCatching {
            files.query(shelf, arrayOf(Media._ID), where, arrayOf(what), "${Media.DATE_TAKEN} DESC, ${Media._ID} DESC")
                ?.use { buildList { while (it.moveToNext()) add(Saved(ContentUris.withAppendedId(shelf, it.getLong(0)))) } }
        }.getOrNull().orEmpty()
    }

    override suspend fun open(photo: Saved, side: Int): Bitmap? = withContext(io) {
        runCatching {
            if (Build.VERSION.SDK_INT >= 28) ImageDecoder.decodeBitmap(ImageDecoder.createSource(files, photo.uri)) { decoder, info, _ ->
                decoder.setTargetSampleSize(sampleFor(info.size.width, info.size.height, side))
            } else {
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                files.openInputStream(photo.uri)?.use { BitmapFactory.decodeStream(it, null, o) }
                val read = BitmapFactory.Options().apply { inSampleSize = sampleFor(o.outWidth, o.outHeight, side) }
                files.openInputStream(photo.uri)?.use { BitmapFactory.decodeStream(it, null, read) }
            }
        }.getOrNull()
    }

    override suspend fun delete(photo: Saved): Boolean = withContext(io) { runCatching { files.delete(photo.uri, null, null) > 0 }.getOrDefault(false) }

    /** At least [side] pixels on the short side, but never more than every phone can draw. */
    private fun sampleFor(w: Int, h: Int, side: Int) = maxOf(minOf(w, h) / side, (maxOf(w, h) + 4095) / 4096, 1)

    private companion object {
        @Suppress("DEPRECATION")
        val Copied = listOf(
            ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_F_NUMBER,
            ExifInterface.TAG_ISO_SPEED_RATINGS, ExifInterface.TAG_FOCAL_LENGTH, ExifInterface.TAG_FLASH, ExifInterface.TAG_WHITE_BALANCE,
        )
    }
}
