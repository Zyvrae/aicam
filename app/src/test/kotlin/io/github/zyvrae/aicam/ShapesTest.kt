package io.github.zyvrae.aicam

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import io.github.zyvrae.aicam.engine.DeviceCapabilities
import io.github.zyvrae.aicam.engine.Film
import io.github.zyvrae.aicam.engine.Keep
import io.github.zyvrae.aicam.engine.LiveShape
import io.github.zyvrae.aicam.engine.LumaGrid
import io.github.zyvrae.aicam.engine.Memory
import io.github.zyvrae.aicam.engine.Note
import io.github.zyvrae.aicam.engine.PhoneMemory
import io.github.zyvrae.aicam.engine.finish.Edit
import io.github.zyvrae.aicam.engine.Shape
import io.github.zyvrae.aicam.engine.Shapes
import io.github.zyvrae.aicam.engine.Source
import io.github.zyvrae.aicam.engine.fake.SampleScene
import io.github.zyvrae.aicam.engine.fit
import io.github.zyvrae.aicam.engine.live.develop
import io.github.zyvrae.aicam.engine.live.outline
import io.github.zyvrae.aicam.screen.finder.FinderState
import io.github.zyvrae.aicam.screen.gallery.why
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.sin

/** A pretend camera that squeezes a 16:9 cut into a 4:3 file, as some phones do. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi")
class ShapesTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var state: FinderState
    private val memory = Memory.Short(saveAll = true)
    private val store = StillStore()

    private fun open(camera: StillCamera, store: StillStore = this.store, memory: Memory = this.memory) {
        compose.setContent { Finder(camera = camera, now = { compose.mainClock.currentTime }, store = store, memory = memory) { state = it } }
        compose.waitForIdle()
    }

    /** Takes a photo and waits until it is kept: shapes are measured on another thread. */
    private fun shoot(): Shape? {
        val n = store.kept.size
        compose.onNode(hasContentDescription("Take photo", substring = true)).performClick()
        compose.waitUntil(20_000) { compose.mainClock.advanceTimeBy(50); store.kept.size > n && !state.busy && store.kept.keys.last() in store.finished }
        compose.waitForIdle()
        return store.kept.values.last().note.shape
    }

    /** The newest photo beside a right one of the same scene: how much too wide it still is. */
    private fun off(): Float {
        val (film, aspect) = store.films.values.last()
        val live = film.seen!!.let { g -> if (!film.mirror) g else LumaGrid(g.width, g.height).also { m -> for (y in 0 until g.height) for (x in 0 until g.width) m.cells[y * g.width + x] = g.cells[y * g.width + g.width - 1 - x] } }
        val photo = develop(film, aspect)!!
        return abs(ln(fit(seen(photo), live)!!.wide))
    }

    /** Lets the app look for proof until [done]. */
    private fun prove(done: () -> Boolean) { compose.waitUntil(20_000) { compose.mainClock.advanceTimeBy(100); Thread.sleep(2); done() }; compose.waitForIdle() }

    @Test fun `the shape is proven before the first photo, no test photo is kept, and the camera never starts again`() {
        val camera = StillCamera().apply { squeezes = StillCamera.Sends.Same; sees = StillCamera.Live.Piece }
        open(camera)
        prove { Shapes({ memory.shapes }).proven(camera.source!!) == 4 / 3f }
        assertTrue(store.kept.isEmpty() && store.films.isEmpty() && store.photos.isEmpty() && state.items.isEmpty()); assertEquals(0, camera.shots)
        val n = camera.probes; compose.mainClock.advanceTimeBy(20_000); compose.waitForIdle()
        assertEquals("and then it stops", n, camera.probes)
        repeat(3) { assertEquals(4 / 3f, shoot()!!.stretch, .001f); assertTrue(off() < .05f) }
        assertEquals("the live view stays on", 0, camera.session + camera.retries)
        assertEquals("also after closing the app", 4 / 3f, Shapes({ memory.shapes }).proven("back|large|1.0x")!!, .001f)
        // Too plain, then moving: what was sure before counts.
        for (hard in listOf(StillCamera.Sends.Plain, StillCamera.Sends.Moving)) {
            camera.squeezes = hard
            val s = shoot()!!
            assertNull("$hard", s.measured); assertTrue(s.remembered); assertEquals(4 / 3f, s.stretch, .001f)
        }
        assertEquals("Corrected as measured on an earlier photo with this lens", why(store.kept.values.last()).toMap()["Shape"])
    }

    @Test fun `a photo that is quicker than the proof measures itself`() {
        val camera = StillCamera().apply { squeezes = StillCamera.Sends.Same; probing = false }
        open(camera)
        val first = shoot()!!
        assertEquals(4 / 3f, first.stretch, .001f); assertEquals(4 / 3f, first.measured!!, .07f)
        assertTrue("round again", off() < .05f)
        val told = why(store.kept.values.first()).toMap()
        assertTrue("$told", told["Shape"]!!.let { it.endsWith("times too wide. Corrected") && it.startsWith("The camera made it 1.3") })
        assertEquals("photo large", told["Camera sizes"])
        assertEquals(0, camera.session + camera.retries)
    }

    @Test fun `what build 9 wrote down is forgotten`() {
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences("aicam", 0).edit().putString("proven_shapes", "back|large|1.0x|u=1.0\nback|large|live=1.3333334").commit()
        val phone = PhoneMemory(app)
        assertEquals("", phone.shapes)
        Shapes({ phone.shapes }, { phone.shapes = it }).liveIs("back", "large", 1f)
        assertEquals("back|large|live=1.0", phone.shapes); assertFalse(app.getSharedPreferences("aicam", 0).contains("proven_shapes"))
    }

    /** What the user's bedsheet did to build 8: nothing to measure, so the photo was called right. */
    @Test fun `a photo nobody can measure waits for the truth instead of being called right`() {
        for (hard in listOf(StillCamera.Sends.Plain, StillCamera.Sends.Moving)) assertEquals("$hard", 0, memory.shapes.length)
        val camera = StillCamera().apply { squeezes = StillCamera.Sends.Plain }
        open(camera)
        val s = shoot()!!
        assertTrue(s.waits); assertEquals("back|large|1.0x", s.from); assertNull(s.measured); assertFalse(s.remembered)
        assertEquals("", memory.shapes)
        assertEquals("Not known yet. It is being measured", why(store.kept.values.last()).toMap()["Shape"])
        compose.mainClock.advanceTimeBy(9_000); compose.waitForIdle()
        assertTrue("safe in the app, but not in the gallery in a shape that may be wrong", store.photos.isEmpty() && state.frames.size == 1)
        // The phone points at something it can measure.
        camera.squeezes = StillCamera.Sends.Same
        prove { store.photos.isNotEmpty() }
        val after = store.kept.values.single().note.shape!!
        assertEquals(4 / 3f, after.stretch, .001f); assertFalse(after.waits)
        assertEquals("the photo itself was made right", 4 / 3f, store.films.values.single().first.stretch, .001f)
    }

    // ---- Patterns that repeat ----

    /** 3:4, drawn by us: [across] and [down] shift the camera a little, as between the live frame and the photo. */
    private fun pattern(kind: String, across: Float = 0f, down: Float = 0f): Bitmap {
        val b = IntArray(600 * 800); val rnd = java.util.Random((across * 100).toLong())
        for (y in 0 until 800) for (x in 0 until 600) {
            val u = x + across; val v = y + down
            val l = when (kind) {
                "diamonds" -> if ((((u + v) / 34).toInt() + ((u - v + 2000) / 34).toInt()) % 2 == 0) 170 else 96
                "stripes" -> if ((u / 22).toInt() % 2 == 0) 176 else 100
                "rows" -> if ((v / 22).toInt() % 2 == 0) 176 else 100
                "checks" -> if (((u / 28).toInt() + (v / 28).toInt()) % 2 == 0) 180 else 90
                "tiles" -> if (u % 52 < 4 || v % 52 < 4) 70 else 150
                else -> (130 + 40 * sin(u / 7f) * sin(v / 7f)).toInt()
            }
            b[y * 600 + x] = -0x1000000 or ((l + rnd.nextInt(7)).coerceIn(0, 255) * 0x10101)
        }
        return Bitmap.createBitmap(b, 600, 800, Bitmap.Config.ARGB_8888)
    }
    /** As that phone does it: a 16:9 cut of the sensor in a 4:3 file. Upright the cut is narrower. */
    private fun squeezed(b: Bitmap) = Bitmap.createScaledBitmap(Bitmap.createBitmap(b, b.width / 8, 0, b.width * 3 / 4, b.height), b.width, b.height, true)

    @Test fun `a repeating pattern never proves a wrong shape`() {
        val wrong = ArrayList<String>()
        for (kind in listOf("diamonds", "stripes", "rows", "checks", "tiles", "weave")) {
            for (stretched in listOf(false, true)) {
                val shapes = Shapes().apply { liveIs("back", "a", 1f) }; val truth = if (stretched) 4 / 3f else 1f
                // Again and again, as the app does until it is sure, with an unsteady hand.
                for (n in 0..7) {
                    val live = seen(pattern(kind)); val photo = pattern(kind, n * 5f, n * 3f).let { seen(if (stretched) squeezed(it) else it) }
                    val s = shapes.judge(photo, live, from())
                    if (!s.waits && s.stretch != truth) wrong += "$kind, stretched $stretched, photo $n: ${s.stretch}"
                }
            }
        }
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
    }

    @Test fun `a bedsheet through a stretching camera, with nothing known, is not saved stretched`() {
        val camera = StillCamera(own = pattern("diamonds")).apply { squeezes = StillCamera.Sends.Same }
        open(camera)
        repeat(2) {
            val s = shoot()!!
            assertTrue("$s", s.waits || s.stretch == 4 / 3f)
        }
        compose.mainClock.advanceTimeBy(9_000); compose.waitForIdle()
        for (f in state.frames) if (f.saved != null) assertEquals("only in its true shape", 4 / 3f, store.kept.getValue(f.id).note.shape!!.stretch, .001f)
    }

    @Test fun `a right photo stays as it is, once the live view is known to be right`() {
        memory.shapes = "back|large|live=1.0"
        val camera = StillCamera().apply { squeezes = StillCamera.Sends.Same; squeezed = false }
        open(camera)
        val s = shoot()!!
        assertEquals(1f, s.stretch, 0f); assertEquals(1f, s.measured!!, .05f); assertFalse(s.waits)
    }

    @Test fun `a photo like a live view nobody has checked is not proven, and becomes right or corrected later`() {
        for ((live, truth) in listOf(1f to 1f, 4 / 3f to 4 / 3f)) {
            val shapes = Shapes(); val both = seen(view(1f, 1f))
            repeat(3) { assertTrue(shapes.judge(both, both, from()).waits) }
            assertNull(shapes.proven(from())); assertTrue("more photos would not help", shapes.alike("back|a|1.0x"))
            shapes.liveIs("back", "a", live)
            assertEquals(truth, shapes.proven(from())!!, .001f)
        }
        // In the app: finished without waiting, but not called right, and not in the gallery yet.
        val camera = StillCamera().apply { squeezes = StillCamera.Sends.Same; squeezed = false }
        open(camera)
        assertTrue(shoot()!!.waits)
        compose.mainClock.advanceTimeBy(9_000); compose.waitForIdle()
        assertTrue(store.photos.isEmpty() && store.finished.isNotEmpty()); assertEquals("Not known yet. It is being measured", why(store.kept.values.last()).toMap()["Shape"])
    }

    @Test fun `a phone that cannot check its live view still saves by itself`() {
        val camera = StillCamera(capabilities = DeviceCapabilities.Everything.copy(gyroscope = false)).apply { squeezes = StillCamera.Sends.Same; squeezed = false }
        open(camera)
        shoot(); prove { store.photos.isNotEmpty() }
        assertTrue("and still does not say it is proven", store.kept.values.last().note.shape!!.waits)
    }

    // ---- Every picture shape, and the real amount ----

    /** A busy wall with a round white sticker with a dark rim in the middle. Drawn by us. */
    private fun sticker(): Bitmap {
        val rnd = java.util.Random(5); val b = Bitmap.createBitmap(900, 1200, Bitmap.Config.ARGB_8888); val c = android.graphics.Canvas(b); val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        c.drawColor(0xFF606870.toInt())
        repeat(260) { p.color = -0x1000000 or (40 + rnd.nextInt(150)).let { v -> v * 0x10101 }; val x = rnd.nextInt(900).toFloat(); val y = rnd.nextInt(1200).toFloat(); c.drawRect(x, y, x + 20 + rnd.nextInt(90), y + 15 + rnd.nextInt(70), p) }
        p.color = 0xFF101010.toInt(); c.drawCircle(450f, 600f, 150f, p); p.color = -1; c.drawCircle(450f, 600f, 120f, p)
        return b
    }
    /** Its width by its height in the finished cut: 1 is round. */
    private fun round(): Float {
        val (film, aspect) = store.films.values.last(); val b = develop(film, aspect)!!
        fun white(x: Int, y: Int) = b.getPixel(x, y).let { (it and 255) > 200 && (it shr 8 and 255) > 200 }
        val cx = b.width / 2; val cy = b.height / 2; assertTrue(white(cx, cy))
        var l = cx; while (l > 0 && white(l - 1, cy)) l--; var r = cx; while (r < b.width - 1 && white(r + 1, cy)) r++
        var t = cy; while (t > 0 && white(cx, t - 1)) t--; var d = cy; while (d < b.height - 1 && white(cx, d + 1)) d++
        return (r - l + 1f) / (d - t + 1)
    }

    @Test fun `a round sticker stays round in every shape, zoomed, in the dark and with a camera that stretches`() {
        val camera = StillCamera(own = sticker()); open(camera, memory = Memory.Short(saveAll = false).apply { shapes = "back|large|live=1.0" })
        val wrong = ArrayList<String>()
        for (own in listOf(false, true)) for (stretches in listOf(true, false)) for (ratio in io.github.zyvrae.aicam.screen.finder.Ratio.entries) for (dim in listOf(false, true)) {
            compose.runOnIdle { camera.squeezes = StillCamera.Sends.Same; camera.squeezed = stretches; camera.hasTall = own; camera.dim = dim; state.ratio = ratio; if (state.viewing) state.leaveReview() }
            compose.mainClock.advanceTimeBy(600); compose.waitForIdle()
            val s = shoot()!!; compose.runOnIdle { state.leaveReview() }
            val r = round()
            if (abs(ln(r)) > .05f) wrong += "$ratio, stretches $stretches, own size $own, dim $dim: $r, $s"
        }
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
    }

    @Test fun `the real amount is measured, not the nearest usual one`() {
        for (keeps in listOf(.83f, .87f, .79f)) {
            val shapes = Shapes().apply { liveIs("back", "a", 1f) }; val whole = sticker()
            val w = (whole.width * keeps).toInt(); val cut = Bitmap.createScaledBitmap(Bitmap.createBitmap(whole, (whole.width - w) / 2, 0, w, whole.height), whole.width, whole.height, true)
            repeat(2) { shapes.judge(seen(cut), seen(whole), from()) }
            val s = shapes.judge(seen(cut), seen(whole), from())
            assertEquals("$keeps", 1 / keeps, s.stretch, .035f)
        }
    }

    @Test fun `what a photo clearly says about itself beats what others said`() {
        val shapes = Shapes().apply { liveIs("back", "a", 1f) }; val whole = sticker()
        val cut = Bitmap.createScaledBitmap(Bitmap.createBitmap(whole, whole.width / 8, 0, whole.width * 3 / 4, whole.height), whole.width, whole.height, true)
        repeat(3) { assertEquals(4 / 3f, shapes.judge(seen(cut), seen(whole), from()).stretch, .001f) }
        assertEquals("not made narrow by a memory", 1f, shapes.judge(seen(whole), seen(whole), from()).stretch, 0f)
        assertNull("and now nobody knows about the next one", shapes.proven(from()))
        assertNull("in another light nothing is taken for granted", shapes.proven(from().copy(way = "dim")))
    }

    @Test fun `a camera known to stretch uses the sensor's own size for 9 to 16 and Full, a right one is left alone`() {
        val camera = StillCamera(own = sticker()).apply { squeezes = StillCamera.Sends.Same; hasTall = true }
        open(camera, memory = Memory.Short(saveAll = false).apply { shapes = "back|large|live=1.0\nback|large|1.0x=1.3333334" })
        assertFalse(camera.tall)
        compose.runOnIdle { state.ratio = io.github.zyvrae.aicam.screen.finder.Ratio.Tall }; compose.waitForIdle(); assertTrue(camera.tall)
        val s = shoot()!!; assertEquals("nothing to correct, and not corrected", 1f, s.stretch, 0f); assertEquals(1f, round(), .03f); compose.runOnIdle { state.leaveReview() }
        // What the user said about 4:3 photos does not count for these.
        compose.runOnIdle { state.chooseShape(state.frames.last(), 4 / 3f) }
        compose.runOnIdle { state.ratio = io.github.zyvrae.aicam.screen.finder.Ratio.Square }; compose.waitForIdle(); assertFalse(camera.tall)
        assertFalse(Shapes({ "back|a|1.0x=1.0" }).wantsTall("back", "1.0x"))
        assertFalse("stretched there too", Shapes({ "back|a|1.0x=1.33\nback|a|1.0x~16:9=1.2" }).wantsTall("back", "1.0x"))
    }

    // ---- What the user says ----

    @Test fun `the user's choice beats the measuring, counts for that camera and for photos not saved, and can be undone`() {
        val memory = Memory.Short(saveAll = false)
        val camera = StillCamera().apply { squeezes = StillCamera.Sends.Same; sees = StillCamera.Live.Piece }
        open(camera, memory = memory)
        shoot(); compose.runOnIdle { state.leaveReview() }; shoot(); compose.runOnIdle { state.leaveReview() }
        fun shapes() = store.kept.values.map { it.note.shape!!.stretch }
        assertEquals(listOf(4 / 3f, 4 / 3f), shapes())
        compose.runOnIdle { camera.front = true }; compose.waitForIdle(); shoot(); compose.runOnIdle { state.leaveReview(); camera.front = false }
        compose.runOnIdle { state.chooseShape(state.frames.last(), 1f) }
        prove { shapes() == listOf(1f, 1f, 4 / 3f) }
        assertEquals("As it came, chosen by you", why(store.kept.values.first()).toMap()["Shape"])
        assertEquals("the next one too, whatever is measured", 1f, shoot()!!.stretch, 0f); compose.runOnIdle { state.leaveReview() }
        assertEquals("after closing the app", 1f, Shapes({ memory.shapes }, {}, { memory.ownShapes }).proven(camera.source!!)!!, 0f)
        compose.runOnIdle { state.chooseShape(state.frames.last(), .75f) }
        prove { shapes().count { it == .75f } == 3 }
        val f = state.frames.last(); val (w, h) = develop(store.films.getValue(f.id).first, 3 / 4f)!!.let { it.width to it.height }
        assertEquals("133% as wide", 1f, w.toFloat() / h, .02f)
        compose.runOnIdle { state.chooseShape(f, null) }
        prove { shapes().all { it == 4 / 3f } }
        assertNull(state.chosenShape(f)); assertEquals("", memory.ownShapes)
    }

    @Test fun `with automatic saving the copy in the gallery follows the choice`() {
        val camera = StillCamera().apply { squeezes = StillCamera.Sends.Same; sees = StillCamera.Live.Piece }
        open(camera); shoot(); prove { store.kept.values.single().saved != null }
        val before = store.photos.values.first().let { it.width.toFloat() / it.height }
        compose.runOnIdle { state.chooseShape(state.frames.single(), .75f) }
        prove { store.photos.size == 1 && store.photos.values.first().let { it.width.toFloat() / it.height } > before * 1.2f }
    }

    @Test fun `a choice counts for a phone held either way`() {
        val shapes = Shapes(); shapes.choose("back|a|1.0x", 4 / 3f)
        assertEquals(.75f, shapes.proven("back|b|1.0x", false)!!, 0f); assertEquals(4 / 3f, shapes.proven("back|b|1.0x", true)!!, 0f)
        assertNull(shapes.proven("back|a|2.0x")); assertNull(shapes.proven("front|a|1.0x"))
    }

    @Test fun `photos from before build 10 can be put right too`() {
        val memory = Memory.Short(saveAll = false); val camera = StillCamera().apply { squeezes = StillCamera.Sends.Same; probing = false }
        // As build 9 left it: called right, and without its camera.
        val old = runBlocking { (store.keep(camera.shoot()!!, 3 / 4f, Edit(), Note(lens = "main lens", shape = Shape(1f, 1f))) as Keep).frame }
        open(camera, memory = memory)
        compose.runOnIdle { runBlocking { state.recall() } }
        compose.runOnIdle { state.chooseShape(state.frames.single(), 4 / 3f) }
        prove { store.kept.values.single().note.shape!!.stretch == 4 / 3f }
        assertEquals(4 / 3f, store.films.getValue(old.id).first.stretch, .001f)
    }

    @Test fun `the same with the front camera, merged, zoomed and with the phone's own HDR`() {
        val camera = StillCamera().apply { squeezes = StillCamera.Sends.Same; probing = false }
        open(camera)
        compose.runOnIdle { camera.front = true }; compose.waitForIdle()
        assertEquals(4 / 3f, shoot()!!.stretch, .001f); assertTrue(off() < .05f)
        assertTrue("known for the front camera only", memory.shapes.lines().all { it.startsWith("front|") })
        compose.runOnIdle { camera.front = false; camera.enhanced = "HDR by the phone" }; compose.waitForIdle()
        assertEquals(4 / 3f, shoot()!!.stretch, .001f); assertTrue(off() < .05f)
        assertTrue(memory.shapes.lines().last().startsWith("back hdr|"))
        compose.runOnIdle { camera.enhanced = null; camera.dim = true; camera.shots = 0 }; compose.waitForIdle()
        assertEquals(4 / 3f, shoot()!!.stretch, .001f); assertTrue(off() < .05f)
        assertTrue("several, merged", camera.shots > 1)
        compose.runOnIdle { camera.dim = false; state.pinch(1.4f) }; compose.waitForIdle()
        assertEquals(4 / 3f, shoot()!!.stretch, .001f); assertTrue(off() < .05f)
    }

    // ---- Which of the two is wrong ----

    private val scene: Bitmap by lazy { BitmapFactory.decodeResource(RuntimeEnvironment.getApplication().resources, SampleScene.Market.image) }
    /** The middle of the scene, [w] x [h] shares of a 4:3 view, in a file of 300 x 400 or 400 x 300. */
    private fun view(w: Float, h: Float, tall: Boolean = true): Bitmap {
        val u = minOf(scene.width / 4, scene.height / 4) * .8f
        val cw = (u * (if (tall) 3 else 4) * w).toInt(); val ch = (u * (if (tall) 4 else 3) * h).toInt()
        return Bitmap.createScaledBitmap(Bitmap.createBitmap(scene, (scene.width - cw) / 2, (scene.height - ch) / 2, cw, ch), if (tall) 300 else 400, if (tall) 400 else 300, true)
    }
    private fun from() = Source("back", "a", "1.0x", "")

    /** Found on a real phone with build 9: the photo is a 16:9 cut squeezed into 4:3, the live picture a right 4:3 piece of that same cut. So the wrong one shows more. */
    @Test fun `a stretched photo that shows more than the live picture is still the stretched one`() {
        val photo = seen(view(.75f, 1f)); val live = seen(view(.75f, .75f))
        val f = fit(photo, live)!!
        assertEquals("the same across", 1f, f.across, .05f); assertEquals("and more down", 4 / 3f, f.down, .07f)
        val shapes = Shapes(); val s = shapes.judge(photo, live, from())
        assertEquals(4 / 3f, s.stretch, .001f); assertEquals(4 / 3f, s.measured!!, .07f); assertFalse(s.waits)
        assertEquals("the live picture is fine", 1f, shapes.live("back", "a")!!, 0f)
        assertEquals(4 / 3f, shapes.proven(from())!!, .001f)
    }

    @Test fun `a photo narrower than the live picture is right, and the live picture is stretched`() {
        // However much each of them shows.
        for ((photo, live) in listOf(view(1f, 1f) to view(.75f, 1f), view(.75f, .75f) to view(.75f, 1f))) {
            val shapes = Shapes(); val s = shapes.judge(seen(photo), seen(live), from())
            assertEquals(1f, s.stretch, 0f); assertFalse(s.waits)
            assertEquals(4 / 3f, shapes.live("back", "a")!!, .001f)
            assertTrue(shapes.lines().toString(), shapes.lines().any { "photo right, live view 1.33" in it })
        }
        for (live in listOf(view(1f, 1f), view(.75f, .75f))) assertEquals(4 / 3f, Shapes().judge(seen(view(.75f, 1f)), seen(live), from()).stretch, 0f)
    }

    @Test fun `both stretched alike shows only against the turning of the phone`() {
        val shapes = Shapes()
        val both = seen(view(.75f, 1f))
        assertTrue(shapes.judge(both, both, from()).waits)
        shapes.liveIs("back", "a", 4 / 3f)
        val s = shapes.judge(both, both, from())
        assertEquals(4 / 3f, s.stretch, .001f); assertEquals(4 / 3f, s.measured!!, .05f)
        shapes.liveIs("back", "a", .75f)
        assertEquals("too tall is not possible", 4 / 3f, shapes.live("back", "a")!!, .001f)
    }

    @Test fun `held sideways the same camera makes photos too tall`() {
        val shapes = Shapes()
        assertEquals(.75f, shapes.judge(seen(view(1f, .75f, false)), seen(view(1f, 1f, false)), from()).stretch, 0f)
        // The live picture the wrong one.
        val other = Shapes(); assertEquals(1f, other.judge(seen(view(1f, 1f, false)), seen(view(1f, .75f, false)), from()).stretch, 0f); assertEquals(4 / 3f, other.live("back", "a")!!, .001f)
        // The user's phone held sideways: the photo shows more.
        assertEquals(.75f, Shapes().judge(seen(view(1f, .75f, false)), seen(view(.75f, .75f, false)), from()).stretch, 0f)
        // Learned sideways, used upright.
        assertEquals(4 / 3f, shapes.judge(LumaGrid(96, 128), LumaGrid(96, 128), from()).stretch, .001f)
        val jpeg = ByteArrayOutputStream().also { view(1f, .75f, false).compress(Bitmap.CompressFormat.JPEG, 95, it) }.toByteArray()
        val photo = develop(Film(jpeg, 0, false).apply { stretch = .75f }, 4 / 3f)!!
        assertEquals(16 / 9f, photo.width.toFloat() / photo.height, .01f)
        assertEquals(1f, fit(seen(photo), seen(view(1f, 1f, false)))!!.wide, .05f)
        assertNotNull(outline(Film(jpeg, 90, false))!!.let { it.width == 96 })
    }

    @Test fun `turning the phone tells whether the live picture is stretched`() {
        for ((squeeze, wide) in listOf(1f to 1f, .75f to 4 / 3f)) {
            val live = LiveShape(); val rnd = java.util.Random(4)
            val f = 134f; var yaw = 0f; var pitch = 0f; var at = 1_000_000_000L
            assertNull(live.wide())
            val big = Bitmap.createScaledBitmap(scene, 480, 480 * scene.height / scene.width, true)
            var n = 0
            while (live.wide() == null && n++ < 1500) {
                val along = (n / 100) % 2 == 0
                val dy = if (along) sin(n / 16f) * .006f else 0f; val dp = if (along) 0f else sin(n / 16f) * .006f
                yaw += dy; pitch += dp; at += 20_000_000
                if (n % 5 == 0) {
                    val g = LumaGrid(96, 128).apply { this.at = at }
                    for (y in 0 until 128) for (x in 0 until 96) {
                        // One cell sideways is less of the scene where a narrower cut was pulled wide.
                        val c = big.getPixel((240 + (x - 48) * squeeze + yaw * f).toInt().coerceIn(0, 479), (big.height / 2 + y - 64 + pitch * f).toInt().coerceIn(0, big.height - 1))
                        g.cells[y * 96 + x] = ((c shr 8 and 255) + rnd.nextInt(5)).coerceAtMost(255).toByte()
                    }
                    live.frame(g)
                }
                live.turned(dy, dp, at)
            }
            assertEquals("after $n", wide, live.wide()!!, .001f)
        }
    }
}
