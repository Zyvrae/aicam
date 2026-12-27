package io.github.zyvrae.aicam

import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.ExifInterface
import android.net.Uri
import android.os.ParcelFileDescriptor
import io.github.zyvrae.aicam.engine.NotSaved
import io.github.zyvrae.aicam.engine.Saved
import io.github.zyvrae.aicam.engine.Film
import io.github.zyvrae.aicam.engine.Frame
import io.github.zyvrae.aicam.engine.Keep
import io.github.zyvrae.aicam.engine.Note
import io.github.zyvrae.aicam.engine.finish.Edit
import io.github.zyvrae.aicam.engine.live.Gallery
import io.github.zyvrae.aicam.engine.live.develop
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException

/** Stands in for Android's own list of pictures. */
class PretendMedia : ContentProvider() {
    val rows = linkedMapOf<Long, ContentValues>()
    var full = false
    private fun file(id: Long) = File(context!!.cacheDir, "$id.jpg")
    override fun onCreate() = true
    override fun insert(uri: Uri, values: ContentValues?): Uri { val id = rows.size + 1L; rows[id] = ContentValues(values); return ContentUris.withAppendedId(uri, id) }
    override fun update(uri: Uri, values: ContentValues?, s: String?, a: Array<String>?): Int { rows[ContentUris.parseId(uri)]!!.putAll(values); return 1 }
    override fun delete(uri: Uri, s: String?, a: Array<String>?) = if (rows.remove(ContentUris.parseId(uri)) != null) 1 else 0
    override fun query(uri: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?) =
        MatrixCursor(arrayOf("_id")).apply { rows.filter { it.value.getAsString("relative_path") + "/" == a!![0] }.keys.lastOrNull()?.let { addRow(arrayOf(it)) } }
    override fun getType(uri: Uri) = "image/jpeg"
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (full) throw FileNotFoundException("open failed: ENOSPC (No space left on device)")
        val id = ContentUris.parseId(uri)
        if (id !in rows) throw FileNotFoundException()
        return ParcelFileDescriptor.open(file(id), ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE)
    }
    fun saved(id: Long) = file(id)
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class GalleryTest {
    private val media = Robolectric.buildContentProvider(PretendMedia::class.java).create("media").get()
    private val gallery = Gallery(RuntimeEnvironment.getApplication())

    /** A 400 x 300 sensor picture: red at its top left, blue at its top right, green at its foot. */
    private fun film(turn: Int, mirror: Boolean = false, place: Boolean = false): Film {
        val b = Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888)
        for (y in 0 until 300) for (x in 0 until 400) b.setPixel(x, y, if (y >= 150) Color.GREEN else if (x < 200) Color.RED else Color.BLUE)
        var jpeg = ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 95, it) }.toByteArray()
        if (place) {
            val f = File.createTempFile("film", ".jpg").apply { writeBytes(jpeg) }
            ExifInterface(f.path).apply {
                setAttribute(ExifInterface.TAG_GPS_LATITUDE, "12/1,30/1,0/1"); setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, "N")
                setAttribute(ExifInterface.TAG_MODEL, "Test phone"); setAttribute(ExifInterface.TAG_ORIENTATION, "6")
                saveAttributes()
            }
            jpeg = f.readBytes()
        }
        return Film(jpeg, turn, mirror)
    }
    private fun Bitmap.at(x: Float, y: Float) = getPixel((x * width).toInt(), (y * height).toInt()).let {
        when { Color.red(it) > 180 -> "red"; Color.blue(it) > 180 -> "blue"; else -> "green" }
    }
    private fun Bitmap.corners() = listOf(at(.1f, .1f), at(.9f, .1f), at(.1f, .9f), at(.9f, .9f))

    @Test fun `photos stand upright from every side, and selfies stay mirrored`() {
        assertEquals(listOf("red", "blue", "green", "green"), develop(film(0), 4f / 3)!!.corners())
        assertEquals(listOf("green", "red", "green", "blue"), develop(film(90), 3f / 4)!!.corners())
        assertEquals(listOf("green", "green", "blue", "red"), develop(film(180), 4f / 3)!!.corners())
        assertEquals(listOf("blue", "green", "red", "green"), develop(film(270), 3f / 4)!!.corners())
        assertEquals(listOf("green", "blue", "green", "red"), develop(film(270, mirror = true), 3f / 4)!!.corners())
    }

    @Test fun `photos have the shape of the finder, cut from the middle`() {
        mapOf(3f / 4 to (300 to 400), 1f to (300 to 300), 9f / 16 to (225 to 400), 9f / 20 to (180 to 400)).forEach { (aspect, size) ->
            assertEquals(size, develop(film(90), aspect)!!.let { it.width to it.height })
        }
        assertEquals(400 to 180, develop(film(0), 20f / 9)!!.let { it.width to it.height })
        assertNull(develop(Film(ByteArray(40), 0, false), 1f))
    }

    @Test fun `a saved photo is finished, in our folder, and does not say where it was taken`() = runBlocking {
        val saved = save(film(90, place = true), 3f / 4).second as Saved
        val row = media.rows.values.single()
        assertEquals("Pictures/AI Cam", row.getAsString("relative_path"))
        assertEquals(0, row.getAsInteger("is_pending"))
        val file = media.saved(1)
        assertEquals(listOf("green", "red", "green", "blue"), BitmapFactory.decodeFile(file.path).corners())
        val exif = ExifInterface(file.path)
        assertNull(exif.getAttribute(ExifInterface.TAG_GPS_LATITUDE))
        assertEquals("Test phone", exif.getAttribute(ExifInterface.TAG_MODEL))
        assertEquals("1", exif.getAttribute(ExifInterface.TAG_ORIENTATION))
        assertEquals(listOf(saved), gallery.all())
        assertTrue(gallery.open(saved, 100)!!.width in 100..300)
        assertTrue(gallery.delete(saved))
        assertEquals(emptyList<Saved>(), gallery.all()); assertNull(gallery.open(saved, 100))
    }

    private suspend fun save(film: Film, aspect: Float) = gallery.save((gallery.keep(film, aspect, Edit(on = false), Note(byItself = true, zoom = 1.4f, parts = listOf("Level" to 90)), ) as Keep).frame)

    @Test fun `the original stays untouched, and everything survives closing the app`() = runBlocking {
        val film = film(90)
        val frame = (gallery.keep(film, 3f / 4, Edit(look = "Pepper", strength = 1f), Note(byItself = true, idea = "One person", parts = listOf("Level" to 90))) as Keep).frame
        val again = Gallery(RuntimeEnvironment.getApplication())
        assertEquals(listOf(frame), again.frames())
        assertTrue(File(RuntimeEnvironment.getApplication().filesDir, "photos/${frame.id}/original.jpg").readBytes().contentEquals(film.jpeg))
        fun grey(b: Bitmap) = b.getPixel(b.width / 4, b.height / 4).let { maxOf(Color.red(it), Color.green(it), Color.blue(it)) - minOf(Color.red(it), Color.green(it), Color.blue(it)) }
        assertTrue("finished in black and white", grey(again.show(frame, 200)!!) < 12)
        assertTrue("the original has its colours", grey(again.original(frame, 200)!!) > 100)
        val (done, result) = again.save(frame)
        assertEquals(done.saved, (result as Saved).uri); assertEquals(300 to 400, done.width to done.height)
        assertTrue(done.steps.any { it.first == "Look, Pepper" && it.second == "100%" })
        val (second, _) = again.save(done.copy(edit = Edit(on = false)))
        assertEquals("over the old one", done.saved, second.saved); assertEquals(1, media.rows.size)
        assertEquals(emptyList<Any>(), second.steps)
        assertEquals(listOf(second), again.frames())
        again.forget(second)
        assertEquals(emptyList<Frame>(), again.frames()); assertEquals(0, File(RuntimeEnvironment.getApplication().filesDir, "photos").list()!!.size)
    }

    @Test fun `a corrected shape is kept with the photo, and the original is not touched`() = runBlocking {
        val gallery = Gallery(RuntimeEnvironment.getApplication())
        val film = film(90).apply { stretch = 4 / 3f }
        val shape = io.github.zyvrae.aicam.engine.Shape(4 / 3f, 1.32f, false, "photo 400 x 300")
        val frame = (gallery.keep(film, 3f / 4, Edit(), Note(shape = shape)) as Keep).frame
        val again = Gallery(RuntimeEnvironment.getApplication())
        assertEquals(shape, again.frames().first { it.id == frame.id }.note.shape)
        val photo = again.original(frame, 200)!!
        assertEquals("the edges the camera left out are missing, nothing else", 9 / 16f, photo.width.toFloat() / photo.height, .01f)
        val (saved, _) = again.save(frame)
        assertEquals(225 to 400, saved.width to saved.height)
        assertTrue("byte for byte", File(RuntimeEnvironment.getApplication().filesDir, "photos/${frame.id}/original.jpg").readBytes().contentEquals(film.jpeg))
    }

    @Test fun `photos of one moment are merged once, and that is written down`() = runBlocking {
        val f = film(90)
        val frame = (gallery.keep(Film(f.jpeg, f.turn, f.mirror, listOf(f.jpeg, f.jpeg)), 3f / 4, Edit(), Note()) as Keep).frame
        gallery.show(frame, 200)
        assertEquals(3, gallery.frames().single().note.merged)
        assertEquals(setOf("original.jpg", "clean.jpg", "about.json"), File(RuntimeEnvironment.getApplication().filesDir, "photos/${frame.id}").list()!!.toSet())
        gallery.change(frame.copy(edit = Edit(auto = .5f)))
        assertEquals("a later change does not forget it", 3, gallery.frames().single().note.merged)
    }

    @Test fun `no room leaves nothing behind`() = runBlocking {
        media.full = true
        assertEquals(NotSaved.NoRoom, save(film(0), 4f / 3).second)
        assertTrue(media.rows.isEmpty())
        assertEquals("the photo itself is still safe in the app", 1, gallery.frames().size)
    }
}
