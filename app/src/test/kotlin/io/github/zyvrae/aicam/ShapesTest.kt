package io.github.zyvrae.aicam

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import io.github.zyvrae.aicam.engine.Film
import io.github.zyvrae.aicam.engine.LiveShape
import io.github.zyvrae.aicam.engine.LumaGrid
import io.github.zyvrae.aicam.engine.Memory
import io.github.zyvrae.aicam.engine.Shape
import io.github.zyvrae.aicam.engine.Shapes
import io.github.zyvrae.aicam.engine.Source
import io.github.zyvrae.aicam.engine.fake.SampleScene
import io.github.zyvrae.aicam.engine.fit
import io.github.zyvrae.aicam.engine.live.develop
import io.github.zyvrae.aicam.engine.live.nextSizes
import io.github.zyvrae.aicam.engine.live.outline
import io.github.zyvrae.aicam.screen.finder.FinderState
import io.github.zyvrae.aicam.screen.gallery.why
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
        compose.waitUntil(20_000) { compose.mainClock.advanceTimeBy(50); store.kept.size > n && !state.busy }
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

    @Test fun `the shape is proven before the first photo, and no test photo is kept`() {
        val camera = StillCamera().apply { squeezes = StillCamera.Sends.Same; good = setOf("small") }
        open(camera)
        prove { camera.setup == "small" && Shapes({ memory.shapes }).proven(camera.source!!) == 1f }
        assertTrue(store.kept.isEmpty() && store.films.isEmpty() && store.photos.isEmpty() && state.items.isEmpty()); assertEquals(0, camera.shots)
        val n = camera.probes; compose.mainClock.advanceTimeBy(20_000); compose.waitForIdle()
        assertEquals("and then it stops", n, camera.probes)
        assertEquals(1f, shoot()!!.stretch, 0f); assertTrue(off() < .05f)
        assertEquals("also after closing the app", "small", Shapes({ memory.shapes }).choose("back", camera.setups))
    }

    @Test fun `a photo that is quicker than the proof measures itself`() {
        val camera = StillCamera().apply { squeezes = StillCamera.Sends.Same; good = setOf("small"); probing = false }
        open(camera)
        val first = shoot()!!
        assertEquals(4 / 3f, first.stretch, .001f); assertEquals(4 / 3f, first.measured!!, .07f)
        assertTrue("round again", off() < .05f)
        assertEquals("other sizes at once", "next", camera.setup)
        assertEquals(4 / 3f, shoot()!!.stretch, .001f)
        assertEquals("small", camera.setup)
        assertEquals(1f, shoot()!!.stretch, 0f); assertTrue(off() < .05f)
        val told = why(store.kept.values.first()).toMap()
        assertTrue("$told", told["Shape"]!!.let { it.endsWith("times too wide. Corrected") && it.startsWith("The camera made it 1.3") })
        assertEquals("photo large", told["Camera sizes"])
    }

    @Test fun `if every size is stretched, each photo is corrected`() {
        val camera = StillCamera().apply { squeezes = StillCamera.Sends.Same }
        open(camera)
        prove { memory.shapes.lines().count { it.endsWith("|u=1.3333334") } == 3 && camera.setup == "large" }
        repeat(2) { assertEquals(4 / 3f, shoot()!!.stretch, .001f); assertTrue(off() < .05f) }
        // Too plain, then moving: what was sure before counts.
        for (hard in listOf(StillCamera.Sends.Plain, StillCamera.Sends.Moving)) {
            camera.squeezes = hard
            val s = shoot()!!
            assertNull("$hard", s.measured); assertTrue(s.remembered); assertEquals(4 / 3f, s.stretch, .001f)
        }
        assertEquals("Corrected as measured on an earlier photo with this lens", why(store.kept.values.last()).toMap()["Shape"])
    }

    /** What the user's bedsheet did to build 8: nothing to measure, so the photo was called right. */
    @Test fun `a photo nobody can measure waits for the truth instead of being called right`() {
        for (hard in listOf(StillCamera.Sends.Plain, StillCamera.Sends.Moving)) assertEquals("$hard", 0, memory.shapes.length)
        val camera = StillCamera().apply { squeezes = StillCamera.Sends.Plain }
        open(camera)
        val s = shoot()!!
        assertEquals("back|large|1.0x|u", s.waits); assertNull(s.measured); assertFalse(s.remembered)
        assertEquals("", memory.shapes)
        assertEquals("Not known yet. It is being measured", why(store.kept.values.last()).toMap()["Shape"])
        compose.mainClock.advanceTimeBy(9_000); compose.waitForIdle()
        assertTrue("safe in the app, but not in the gallery in a shape that may be wrong", store.photos.isEmpty() && state.frames.size == 1)
        // The phone points at something it can measure.
        camera.squeezes = StillCamera.Sends.Same
        prove { store.photos.isNotEmpty() }
        val after = store.kept.values.single().note.shape!!
        assertEquals(4 / 3f, after.stretch, .001f); assertNull(after.waits)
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
                val shapes = Shapes(); val truth = if (stretched) 4 / 3f else 1f
                // Again and again, as the app does until it is sure, with an unsteady hand.
                for (n in 0..7) {
                    val live = seen(pattern(kind)); val photo = pattern(kind, n * 5f, n * 3f).let { seen(if (stretched) squeezed(it) else it) }
                    val s = shapes.judge(photo, live, from(4 / 3f))
                    if (s.waits == null && s.stretch != truth) wrong += "$kind, stretched $stretched, photo $n: ${s.stretch}"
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
            assertTrue("$s", s.waits != null || s.stretch == 4 / 3f)
        }
        compose.mainClock.advanceTimeBy(9_000); compose.waitForIdle()
        for (f in state.frames) if (f.saved != null) assertEquals("only in its true shape", 4 / 3f, store.kept.getValue(f.id).note.shape!!.stretch, .001f)
    }

    @Test fun `a right photo stays as it is`() {
        val camera = StillCamera().apply { squeezes = StillCamera.Sends.Same; good = setOf("large") }
        open(camera)
        val s = shoot()!!
        assertEquals(1f, s.stretch, 0f); assertEquals(1f, s.measured!!, .05f); assertEquals(0, camera.refits)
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
    private fun from(sensor: Float?) = Source("back", "a", "1.0x", "", sensor)

    @Test fun `if the live picture is the stretched one, the photo stays and other sizes are used`() {
        val shapes = Shapes()
        assertEquals(1f, shapes.judge(seen(view(1f, 1f)), seen(view(.75f, 1f)), from(4 / 3f)).stretch, 0f)
        assertEquals(4 / 3f, shapes.live("back", "a")!!, .001f)
        assertEquals("b", shapes.choose("back", listOf("a", "b")))
        assertTrue(shapes.lines().any { "live view: 1.33" in it })
        // On a 16:9 sensor the squeezed picture is the one that shows more.
        assertEquals(4 / 3f, Shapes().judge(seen(view(.75f, 1f)), seen(view(.75f, .75f)), from(16 / 9f)).stretch, 0f)
        val none = Shapes()
        assertEquals("nobody can tell without the sensor's shape", Shape(1f, null, false, "", "back|a|1.0x|u"), none.judge(seen(view(.75f, 1f)), seen(view(1f, 1f)), from(null)))
    }

    @Test fun `both stretched alike shows only against the turning of the phone`() {
        val shapes = Shapes()
        val both = seen(view(.75f, 1f))
        assertEquals(1f, shapes.judge(both, both, from(4 / 3f)).stretch, 0f)
        shapes.liveIs("back", "a", 4 / 3f)
        val s = shapes.judge(both, both, from(4 / 3f))
        assertEquals(4 / 3f, s.stretch, .001f); assertEquals(4 / 3f, s.measured!!, .05f)
    }

    @Test fun `held sideways the same camera makes photos too tall`() {
        val shapes = Shapes()
        assertEquals(.75f, shapes.judge(seen(view(1f, .75f, false)), seen(view(1f, 1f, false)), from(4 / 3f)).stretch, 0f)
        // Learned sideways, used upright.
        assertEquals(4 / 3f, shapes.judge(LumaGrid(96, 128), LumaGrid(96, 128), from(4 / 3f)).stretch, .001f)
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

    @Test fun `other photo sizes keep the shape and most of the pixels`() {
        assertEquals(listOf(3648 to 2736, 3264 to 2448), nextSizes(listOf(4000 to 3000, 4000 to 2250, 3264 to 2448, 3648 to 2736, 1600 to 1200, 3000 to 3000)))
        assertEquals(emptyList<Pair<Int, Int>>(), nextSizes(listOf(1920 to 1080)))
        assertFalse(Shapes().hopeless("back", listOf("a")))
    }
}
