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
import io.github.zyvrae.aicam.engine.More
import io.github.zyvrae.aicam.engine.Note
import io.github.zyvrae.aicam.engine.finish.Area
import io.github.zyvrae.aicam.engine.finish.Edit
import io.github.zyvrae.aicam.engine.finish.Grade
import io.github.zyvrae.aicam.engine.finish.Knob
import io.github.zyvrae.aicam.engine.live.Gallery
import io.github.zyvrae.aicam.engine.live.develop
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertFalse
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

    /** A scene with soft light, colours, skin tones and edges, large enough to be shown smaller than it is saved. */
    private fun scene(): Film {
        val w = 2400; val h = 1800; val px = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val soft = (40 + 170 * x / w + 30 * kotlin.math.sin(y / 90f)).toInt()
            px[y * w + x] = if ((x - 700) * (x - 700) + (y - 900) * (y - 900) < 300 * 300) Color.rgb(200, 150, 120) else if (x > 1500 && y in 500..1200) Color.rgb(40, 120, soft) else Color.rgb(soft, soft * 9 / 10, soft * 8 / 10)
        }
        return Film(ByteArrayOutputStream().also { Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 95, it) }.toByteArray(), 0, false)
    }

    @Test fun `the saved photo is the one that was on the screen`() = runBlocking {
        val frame = (gallery.keep(scene(), 4f / 3, Edit(), Note()) as Keep).frame
        for (edit in listOf(Edit(look = "Neon", strength = 1f), Edit(look = "Brass", strength = .35f, auto = .5f), Edit(),
            Edit(look = "Brass", strength = .5f, grade = Grade().with(Knob.Contrast, .4f).with(Knob.Warmth, -.3f), areas = listOf(Area(Area.Kind.Brush, Grade().with(Knob.Light, .6f), listOf(listOf(.3f, .3f, .6f, .5f))), Area(Area.Kind.Gradient, Grade().with(Knob.Colour, -1f), listOf(listOf(.5f, 0f, .5f, 1f))))))) {
            val seen = mutableListOf<io.github.zyvrae.aicam.engine.Shown>()
            gallery.show(frame.copy(edit = edit), 1080) { seen += it }
            val shown = seen.last().picture
            val n = media.rows.size + 1L
            // As if the app had been closed in between.
            val (_, result) = Gallery(RuntimeEnvironment.getApplication()).save(frame.copy(edit = edit)); assertTrue("$result", result is Saved)
            val saved = Bitmap.createScaledBitmap(BitmapFactory.decodeFile(media.saved(n).path), shown.width, shown.height, true)
            var most = 0; var sum = 0L; var count = 0
            for (y in 4 until shown.height - 4 step 7) for (x in 4 until shown.width - 4 step 7) for (c in 0..16 step 8) {
                val d = kotlin.math.abs((shown.getPixel(x, y) shr c and 255) - (saved.getPixel(x, y) shr c and 255)); most = maxOf(most, d); sum += d; count++
            }
            println("report saved against shown, ${edit.look}: ${"%.2f".format(sum / count.toFloat())} of 255 on average, $most at most (edges)")
            assertTrue("${edit.look}: ${sum / count.toFloat()}", sum / count.toFloat() < 1.5f)
        }
    }

    @Test fun `a grade is kept with the photo, and as a look of one's own`() = runBlocking {
        val edit = Edit(grade = Grade().with(Knob.Colour, -1f), areas = listOf(Area(Area.Kind.Brush, Grade().with(Knob.Light, .5f), listOf(listOf(.5f, .5f, .6f, .6f)), .25f)))
        val frame = (gallery.keep(scene(), 4f / 3, Edit(), Note()) as Keep).frame
        gallery.change(frame.copy(edit = edit))
        val again = Gallery(RuntimeEnvironment.getApplication())
        assertEquals("after a new start of the app", edit, again.frames().first { it.id == frame.id }.edit)
        assertEquals("My Look", again.keepLook(edit)); assertEquals("My Look 2", again.keepLook(edit)); assertEquals(null, again.keepLook(Edit()))
        val grey = again.show(frame.copy(edit = Edit(look = "My Look", strength = 1f)), 360)!!.let { it.getPixel(it.width / 3, it.height / 3) }
        assertTrue(Integer.toHexString(grey), kotlin.math.abs(Color.red(grey) - Color.blue(grey)) < 6)
        assertEquals("three ideas without the internet", 3, again.suggest(frame).size)
        again.removeLook("My Look"); again.removeLook("My Look 2"); again.forget(frame)
    }

    @Test fun `an own look is on the screen, in the small pictures and in the saved photo`() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        // Swaps red and blue, so it cannot be missed.
        val text = "TITLE \"Swap\"\nLUT_3D_SIZE 17\n" + buildString { for (i in 0 until 17 * 17 * 17) append("${i / 289 / 16f} ${i / 17 % 17 / 16f} ${i % 17 / 16f}\n") }
        val file = Uri.parse("content://files/swap.cube")
        org.robolectric.Shadows.shadowOf(app.contentResolver).registerInputStream(file, text.byteInputStream())
        assertEquals("Swap" to null, gallery.bringLook(file))
        assertEquals(listOf("Swap"), gallery.ownLooks())
        val frame = (gallery.keep(film(0), 4f / 3, Edit(look = "Swap", strength = 1f), Note()) as Keep).frame
        fun blueAtTopLeft(b: Bitmap) { val c = b.getPixel(b.width / 8, b.height / 8); assertTrue(Integer.toHexString(c), Color.blue(c) > 150 && Color.red(c) < 90) }
        gallery.show(frame, 1080) { blueAtTopLeft(it.picture) }
        val tries = gallery.tries(frame)!!
        assertEquals(51, tries.looks.size); assertEquals(5, tries.forThis.size); blueAtTopLeft(tries.looks.getValue("Swap"))
        gallery.save(frame); blueAtTopLeft(BitmapFactory.decodeFile(media.saved(media.rows.size.toLong()).path))
        gallery.removeLook("Swap"); assertEquals(emptyList<String>(), gallery.ownLooks())
        blueAtTopLeft(Gallery(app).show(frame, 360)!!)
    }

    @Test fun `a new look comes from the photo that lies ready, small first, and even while others are read`() = runBlocking {
        val frame = (gallery.keep(scene(), 4f / 3, Edit(), Note()) as Keep).frame
        gallery.show(frame, 1080) { }
        // Without the file nothing can be read or finished again, so whatever comes was ready.
        File(RuntimeEnvironment.getApplication().filesDir, "photos/${frame.id}/original.jpg").delete()
        val seen = mutableListOf<Int>()
        val start = System.nanoTime()
        gallery.show(frame.copy(edit = Edit(look = "Pepper", strength = 1f)), 1080) { if (seen.isEmpty()) println("report first picture after ${(System.nanoTime() - start) / 1_000_000} ms with the processor"); seen += it.picture.height }
        println("report sharp one after ${(System.nanoTime() - start) / 1_000_000} ms")
        assertEquals(listOf(360, 1080), seen)
        // The next tap ends the slow half. What came quickly stays.
        seen.clear()
        lateinit var job: kotlinx.coroutines.Job
        job = launch { gallery.show(frame.copy(edit = Edit(look = "Neon")), 1080) { seen += it.picture.height; job.cancel() } }
        job.join()
        assertEquals(listOf(360), seen)
        // Nothing stays in memory once nobody looks.
        gallery.rest(); seen.clear()
        gallery.show(frame, 1080) { seen += it.picture.height }
        assertEquals(emptyList<Int>(), seen)
    }

    @Test fun `photos of one moment are merged once, and that is written down`() = runBlocking {
        // Without any grain there would be nothing to merge for.
        fun grainy(seed: Long): Film {
            val r = java.util.Random(seed); val b = Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888)
            for (y in 0 until 300) for (x in 0 until 400) { val c = IntArray(3) { (120 + 30 * kotlin.math.sin(x / 9f) + r.nextGaussian() * 9).toInt() }; b.setPixel(x, y, Color.rgb(c[0], c[1], c[2])) }
            return Film(ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 97, it) }.toByteArray(), 90, false)
        }
        val f = grainy(1)
        val frame = (gallery.keep(f, 3f / 4, Edit(), Note(dark = true)) as Keep).frame
        assertTrue("safe before anything is done to it", gallery.frames().single().raw)
        gallery.add(frame, listOf(More(grainy(2).jpeg), More(grainy(3).jpeg)))
        gallery.show(frame, 200)
        assertTrue("looking at it does not wait for that", gallery.frames().single().raw)
        assertEquals(3, gallery.finish(frame).frame.note.merged)
        assertEquals(3, gallery.frames().single().note.merged)
        gallery.frames().single().note.let { assertTrue(it.dark); assertTrue("the steps are kept for the phone report", it.work!!.startsWith("merge")) }
        fun files() = File(RuntimeEnvironment.getApplication().filesDir, "photos/${frame.id}").list()!!.toSet()
        assertTrue("all of them stay until it is saved, should its shape turn out wrong", "more-2.jpg" in files())
        gallery.change(frame.copy(edit = Edit(auto = .5f)))
        assertEquals("a later change does not forget it", 3, gallery.frames().single().note.merged)
        assertTrue(gallery.save(gallery.frames().single()).second is Saved)
        assertEquals(setOf("original.jpg", "clean.jpg", "about.json"), files())
    }

    @Test fun `a photo that ends the app twice stays as the camera gave it`() = runBlocking {
        val frame = (gallery.keep(film(90), 3f / 4, Edit(), Note()) as Keep).frame
        val about = File(RuntimeEnvironment.getApplication().filesDir, "photos/${frame.id}/about.json")
        about.writeText(org.json.JSONObject(about.readText()).put("tries", 2).toString())
        val done = gallery.finish(frame).frame
        assertFalse(done.raw); assertNull(done.note.grain); assertNotNull(gallery.show(done, 200))
        assertFalse("and is not tried again", gallery.frames().single().raw)
    }

    @Test fun `a save cut off by closing the app is known at the next start`() = runBlocking {
        val frame = (gallery.keep(film(90), 3f / 4, Edit(), Note()) as Keep).frame
        val about = File(RuntimeEnvironment.getApplication().filesDir, "photos/${frame.id}/about.json")
        about.writeText(org.json.JSONObject(about.readText()).put("saving", true).toString())
        assertTrue(gallery.frames().single().interrupted)
        val (done, result) = gallery.save(gallery.frames().single())
        assertTrue(result is Saved); assertFalse(done.interrupted)
        assertFalse(gallery.frames().single().run { interrupted || raw })
    }

    @Test fun `no room leaves nothing behind`() = runBlocking {
        media.full = true
        assertEquals(NotSaved.NoRoom, save(film(0), 4f / 3).second)
        assertTrue(media.rows.isEmpty())
        assertEquals("the photo itself is still safe in the app", 1, gallery.frames().size)
    }
}
