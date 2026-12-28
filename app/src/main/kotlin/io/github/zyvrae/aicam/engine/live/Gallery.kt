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
import io.github.zyvrae.aicam.engine.FaceEngine
import io.github.zyvrae.aicam.engine.Film
import io.github.zyvrae.aicam.engine.Finished
import io.github.zyvrae.aicam.engine.Frame
import io.github.zyvrae.aicam.engine.Keep
import io.github.zyvrae.aicam.engine.KeepResult
import io.github.zyvrae.aicam.engine.NoKeep
import io.github.zyvrae.aicam.engine.More
import io.github.zyvrae.aicam.engine.Note
import io.github.zyvrae.aicam.engine.finish.suggest
import io.github.zyvrae.aicam.engine.finish.Suggestion
import io.github.zyvrae.aicam.engine.finish.Grade
import io.github.zyvrae.aicam.engine.finish.Cube
import io.github.zyvrae.aicam.engine.finish.Area
import io.github.zyvrae.aicam.engine.finish.Edges
import io.github.zyvrae.aicam.engine.finish.Edit
import io.github.zyvrae.aicam.engine.finish.Finish
import io.github.zyvrae.aicam.engine.finish.LookBook
import io.github.zyvrae.aicam.engine.finish.Looks
import io.github.zyvrae.aicam.engine.NotSaved
import io.github.zyvrae.aicam.engine.PhotoStore
import io.github.zyvrae.aicam.engine.SaveResult
import io.github.zyvrae.aicam.engine.Saved
import io.github.zyvrae.aicam.engine.Shape
import io.github.zyvrae.aicam.engine.Shown
import io.github.zyvrae.aicam.engine.Times
import io.github.zyvrae.aicam.engine.Tries
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private fun small(film: Film, aspect: Float, side: Int) = develop(film, aspect, side)

/** Our album. */
private const val Folder = "AI Cam"

/** The phone's own gallery, folder `Pictures/AI Cam`, and the originals. Writing down, deleting and looking never wait for a photo being finished. */
class Gallery(
    private val context: Context, faceEngine: FaceEngine? = null, /** For reading pictures: two at a time, as each takes memory. */ private val io: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(2),
) : PhotoStore {
    private val ours by lazy { Looks(context.assets.open("looks.bin").use { it.readBytes() }) }
    private val own = OwnLooks(File(context.filesDir, "looks"))
    private val table = { name: String? -> if (name == null) null else ours.table(name) ?: own.table(name) }
    /** How bright faces are, so that they decide the brightness. Nothing else about them is used, and nothing is kept. */
    private val faces: (suspend (Bitmap) -> List<Float>)? = faceEngine?.let { e -> { b -> e.find(b).map { it.light / 255 }.filter { it >= 0 } } }
    private val files get() = context.contentResolver
    private val modern = Build.VERSION.SDK_INT >= 29
    private val shelf: Uri = if (modern) Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) else Media.EXTERNAL_CONTENT_URI

    private val phone by lazy { context.getSystemService(android.app.ActivityManager::class.java) }
    private val roll = Roll(File(context.filesDir, "photos"), table, faces) { phone?.isLowRamDevice == true || (phone?.memoryClass ?: 256) < 160 }
    /** Merging and full photos take a lot of memory and heat, so there is one of them at a time. Looking at photos does not wait for it. */
    private val lab = Dispatchers.Default.limitedParallelism(1)
    private val heavy = Turns()
    /** For what is quick: writing a file, deleting, asking the phone's gallery. */
    private val disk = Dispatchers.IO

    override var times: Times? by roll::times
    override fun most(dim: Boolean) = roll.most(dim)
    override var natural: () -> Boolean by roll::natural
    override var open: () -> String? = { null }
    override var shooting: () -> Boolean = { false }
    /** The photo on the screen first, then one being saved, then the newest. */
    private fun rank(id: String, saving: Boolean = false): Long = if (id == open()) Long.MAX_VALUE else if (saving) Long.MAX_VALUE - 1 else id.toLongOrNull() ?: 0
    /** While photos are being taken the phone has better things to do. */
    private suspend fun calm() { var n = 0; while (shooting() && n++ < 200) delay(50) }

    override suspend fun add(frame: Frame, more: List<More>) { withContext(disk + NonCancellable) { quietly { roll.add(frame.id, more) } } }
    override suspend fun reshape(frame: Frame, shape: Shape): Frame = withContext(disk + NonCancellable) { quietly { roll.reshape(frame, shape) } ?: frame }
    override suspend fun finish(frame: Frame): Finished = withContext(NonCancellable) { calm(); heavy.take({ rank(frame.id) }) { calm(); developed(frame) } }
    private suspend fun developed(frame: Frame) = withContext(lab) { quietly { roll.develop(frame) } ?: Finished(frame) }

    override suspend fun keep(film: Film, aspect: Float, edit: Edit, note: Note): KeepResult = withContext(disk + NonCancellable) {
        try {
            // A picture nobody can read is no photo.
            val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { BitmapFactory.decodeByteArray(film.jpeg, 0, film.jpeg.size, it) }
            if (size.outWidth <= 0) NoKeep(NotSaved.NoPicture) else Keep(roll.put(film, aspect, edit, note))
        } catch (e: Exception) { NoKeep(why(e)) }
    }

    override suspend fun quick(film: Film, aspect: Float, side: Int): Bitmap? = withContext(Dispatchers.Default) { quietly { small(film, aspect, side) } }
    // Not in turn with the others: it is small, and someone is looking at the screen.
    override suspend fun preview(frame: Frame): Boolean = withContext(Dispatchers.Default + NonCancellable) { quietly { roll.preview(frame) } ?: false }

    override suspend fun frames(): List<Frame> = withContext(disk) { runCatching { roll.all() }.getOrDefault(emptyList()) }
    override suspend fun show(frame: Frame, side: Int): Bitmap? = withContext(io) {
        quietly { roll.lay(frame, side)?.let { d -> if (frame.edit.on) looked(parted(d.made, frame.edit), d.recipe.edges(frame.edit), frame.edit) else d.source } }
    }

    private var toned: Pair<Edit, Pair<Cube?, Float>>? = null
    /** The last table is kept, as the graphics chip has it already. */
    private fun tone(edit: Edit): Pair<Cube?, Float> {
        val key = Edit(look = edit.look, strength = edit.strength, grade = edit.grade)
        synchronized(this) { toned?.takeIf { it.first == key }?.let { return it.second } }
        return Finish.tone(edit, table(edit.look)).also { synchronized(this) { toned = key to it } }
    }

    private class Parts(val made: Bitmap, val areas: List<Area>, val done: Bitmap)
    private var parts: Parts? = null
    /** The photo with its parts graded. The last one is kept while other things are tried. */
    private fun parted(made: Bitmap, edit: Edit): Bitmap {
        val works = edit.areas.filter { it.works }; if (works.isEmpty()) return made
        synchronized(this) { parts?.takeIf { it.made === made && it.areas == works }?.let { return it.done } }
        val to = made.copy(Bitmap.Config.ARGB_8888, true)
        Finish.areas(BitmapPixels(to), works)
        synchronized(this) { parts = Parts(made, works, to) }
        return to
    }

    private fun looked(made: Bitmap, edges: Edges, edit: Edit, alive: () -> Boolean = { true }): Bitmap {
        val to = Bitmap.createBitmap(made.width, made.height, Bitmap.Config.ARGB_8888)
        // Without a Look and an edge to sharpen nothing would be written.
        val (cube, much) = tone(edit)
        if ((cube == null || much <= 0) && edges.sharp <= .01f) return made
        Finish.look(BitmapPixels(made, to), cube, much, edges, alive)
        return to
    }

    /** Looks do not wait for photos being read or saved. */
    private val darkroom by lazy { Darkroom { context.assets.open("look.frag").use { it.readBytes().decodeToString() } } }

    override suspend fun show(frame: Frame, side: Int, step: (Shown) -> Unit) {
        val edit = frame.edit
        val job = currentCoroutineContext().job
        /** What is quick is always finished and shown, so the picture follows a finger that never stops. What is slow ends with the next tap. */
        suspend fun put(desk: Roll.Desk) {
            if (!edit.on) return step(Shown(desk.source, "ready"))
            val edges = desk.recipe.edges(edit)
            val made = withContext(Dispatchers.Default) { parted(desk.made, edit) }
            val (cube, much) = withContext(Dispatchers.Default) { tone(edit) }
            val drawn = withContext(NonCancellable) { darkroom.draw(made, cube, much, edges)?.also { step(Shown(it, Chip)) } }
            if (drawn != null) return
            if (desk.made.width > desk.small.width) withContext(NonCancellable) { step(Shown(withContext(Dispatchers.Default) { looked(desk.small, edges, edit.copy(areas = emptyList())) }, "$Processor, small")) }
            val sharp = withContext(Dispatchers.Default) { looked(made, edges, edit) { job.isActive } }
            job.ensureActive()
            step(Shown(sharp, Processor))
        }
        try {
            val here = roll.ready(frame, side, any = true)
            if (here != null) put(here)
            if (here?.side == side) return
            val new = withContext(io) { roll.lay(frame, side, { job.isActive }) { quick -> if (here == null) withContext(NonCancellable) { put(quick) } } }
            job.ensureActive()
            if (new != null) put(new)
        } catch (e: IOException) { } catch (e: org.json.JSONException) { } catch (e: OutOfMemoryError) { roll.clear() }
    }

    override suspend fun suits(frame: Frame): String? = withContext(io) { quietly { roll.suits(frame).firstOrNull() } }

    override suspend fun gentle(frame: Frame): String? = withContext(io) { quietly { roll.suits(frame).firstOrNull { name -> table(name)?.let { LookBook.gentle(it) } == true } } }

    override suspend fun tries(frame: Frame): Tries? {
        val (desk, best) = withContext(io) { quietly { (roll.ready(frame, 0, any = true) ?: roll.lay(frame, 360))?.let { it to roll.suits(frame) } } } ?: return null
        return withContext(Dispatchers.Default) {
            val none = Edges(0f, 0f)
            // Looks go over the grade, so they are tried on the graded photo.
            val small = looked(Roll.smaller(desk.made, 132).let { b -> if (frame.edit.areas.any { it.works }) b.copy(Bitmap.Config.ARGB_8888, true).also { Finish.areas(BitmapPixels(it), frame.edit.areas) } else b }, none, frame.edit.copy(look = null))
            Tries(small, (Looks.Names + own.names()).associateWith { name -> ensureActive(); looked(small, none, frame.edit.copy(look = name, grade = null)) }, best)
        }
    }

    override suspend fun suggest(frame: Frame): List<Suggestion> = withContext(io) { quietly { roll.sight(frame)?.let { suggest(it) } }.orEmpty() }
    override suspend fun keepLook(edit: Edit): String? = withContext(Dispatchers.IO) { quietly { tone(edit).let { (cube, much) -> cube?.let { own.add(if (much >= 1) it else Grade().cube(it, much), "My Look") } } } }
    override suspend fun ownLooks(): List<String> = withContext(Dispatchers.Default) { own.names() }
    override suspend fun removeLook(name: String) = withContext(Dispatchers.Default) { own.remove(name) }
    override suspend fun bringLook(file: Uri): Pair<String?, String?> = withContext(Dispatchers.IO) {
        try {
            val name = runCatching { files.query(file, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull()
            files.openInputStream(file)?.use { own.add(it, name) } ?: (null to "This file cannot be opened.")
        } catch (e: IOException) { null to "This file cannot be read." } catch (e: SecurityException) { null to "This file cannot be opened." } catch (e: OutOfMemoryError) { null to "This table is too large for this phone." }
    }

    override fun rest() { roll.clear(); darkroom.rest(); synchronized(this) { parts = null; toned = null } }
    override suspend fun original(frame: Frame, side: Int): Bitmap? = withContext(io) { quietly { roll.picture(frame.id, side, untouched = true) } }
    override suspend fun change(frame: Frame) { withContext(disk + NonCancellable) { quietly { roll.change(frame) } } }
    override suspend fun forget(frame: Frame) { withContext(disk + NonCancellable) { quietly { roll.forget(frame.id) } } }

    private inline fun <T> quietly(work: () -> T): T? = try { work() } catch (e: IOException) { null } catch (e: org.json.JSONException) { null } catch (e: OutOfMemoryError) { null }

    override suspend fun save(frame: Frame): Pair<Frame, SaveResult> {
        val taken = frame.id.toLongOrNull() ?: System.currentTimeMillis()
        val clock = Instant.ofEpochMilli(taken).atZone(ZoneId.systemDefault()).toLocalDateTime()
        return withContext(lab + NonCancellable) { heavy.take({ rank(frame.id, saving = true) }) {
            quietly { roll.saving(frame.id, true) }
            var made: Uri? = null
            // Finished here first, so the gallery never holds half a photo.
            val draft = File(context.cacheDir, "photo.jpg")
            try {
                val ready = developed(frame).frame
                val (picture, steps) = roll.full(ready) ?: return@take frame to NotSaved.NoPicture
                val width = picture.width; val height = picture.height
                fun write() = draft.outputStream().use { if (!picture.compress(Bitmap.CompressFormat.JPEG, 95, it)) throw IOException("not written") }
                write()
                // Missing details are no reason to lose the photo. A failed try may have spoiled the file, so write it again.
                if (runCatching { describe(draft, roll.original(frame.id), clock) }.isFailure) write()
                picture.recycle()
                fun fill(uri: Uri, mode: String) = files.openOutputStream(uri, mode)?.use { to -> draft.inputStream().use { it.copyTo(to) } } ?: throw IOException("not opened")
                // Over the earlier copy, if it is still there and still ours.
                val again = frame.saved?.takeIf { uri -> runCatching { fill(uri, "rwt") }.isSuccess }
                val uri = again ?: run {
                    val uri = files.insert(shelf, values(taken, clock, width, height)) ?: throw IOException("no place given")
                    made = uri
                    fill(uri, "w")
                    if (modern) files.update(uri, ContentValues().apply { put(Media.IS_PENDING, 0) }, null, null)
                    uri
                }
                made = null
                val done = ready.copy(interrupted = false, saved = uri, savedEdit = frame.edit, width = width, height = height, steps = steps)
                roll.change(done)
                quietly { roll.slim(frame.id) }
                roll.tidy()
                done to Saved(uri)
            } catch (e: Exception) {
                // Leave nothing half written.
                made?.let { runCatching { files.delete(it, null, null) } }
                frame to why(e)
            } catch (e: OutOfMemoryError) { frame to NotSaved.Other } finally { draft.delete(); quietly { roll.saving(frame.id, false) } }
        } }
    }

    private fun values(taken: Long, clock: LocalDateTime, width: Int, height: Int) = ContentValues().apply {
        val name = "AICam_" + clock.format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS")) + ".jpg"
        put(Media.DISPLAY_NAME, name)
        put(Media.MIME_TYPE, "image/jpeg")
        put(Media.DATE_TAKEN, taken)
        put(Media.WIDTH, width)
        put(Media.HEIGHT, height)
        if (modern) { put(Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/$Folder"); put(Media.IS_PENDING, 1) }
        else @Suppress("DEPRECATION") {
            val folder = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), Folder).apply { mkdirs() }
            put(Media.DATA, File(folder, name).path)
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

    override suspend fun all(): List<Saved>? = withContext(disk) {
        val (where, what) = if (modern) "${Media.RELATIVE_PATH} = ?" to "${Environment.DIRECTORY_PICTURES}/$Folder/"
        else @Suppress("DEPRECATION") ("${Media.DATA} LIKE ?" to "%/${Environment.DIRECTORY_PICTURES}/$Folder/%")
        // Without permission on old phones this throws; there is then nothing to show.
        runCatching {
            files.query(shelf, arrayOf(Media._ID), where, arrayOf(what), "${Media.DATE_TAKEN} DESC, ${Media._ID} DESC")
                ?.use { buildList { while (it.moveToNext()) add(Saved(ContentUris.withAppendedId(shelf, it.getLong(0)))) } }
        }.getOrNull()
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

    override suspend fun delete(photo: Saved): Boolean = withContext(disk + NonCancellable) { runCatching { files.delete(photo.uri, null, null) > 0 }.getOrDefault(false) }

    /** At least [side] pixels on the short side, but never more than every phone can draw. */
    private fun sampleFor(w: Int, h: Int, side: Int) = maxOf(minOf(w, h) / side, (maxOf(w, h) + 4095) / 4096, 1)

    private companion object {
        const val Chip = "graphics chip"
        const val Processor = "processor"
        @Suppress("DEPRECATION")
        val Copied = listOf(
            ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_F_NUMBER,
            ExifInterface.TAG_ISO_SPEED_RATINGS, ExifInterface.TAG_FOCAL_LENGTH, ExifInterface.TAG_FLASH, ExifInterface.TAG_WHITE_BALANCE,
        )
    }
}
