package io.github.zyvrae.aicam

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import io.github.zyvrae.aicam.engine.Film
import io.github.zyvrae.aicam.engine.More
import io.github.zyvrae.aicam.engine.Note
import io.github.zyvrae.aicam.engine.Times
import io.github.zyvrae.aicam.engine.fake.SampleScene
import io.github.zyvrae.aicam.engine.finish.Edit
import io.github.zyvrae.aicam.engine.finish.Moment
import io.github.zyvrae.aicam.engine.live.BitmapPixels
import io.github.zyvrae.aicam.engine.live.Roll
import io.github.zyvrae.aicam.engine.live.Turns
import io.github.zyvrae.aicam.engine.live.steadier
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Random
import kotlin.concurrent.thread

/** The photo shows what was there at the press, and nothing holds deleting up. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class MomentTest {
    private val scene: Bitmap by lazy { BitmapFactory.decodeResource(RuntimeEnvironment.getApplication().resources, SampleScene.Market.image).let { Bitmap.createScaledBitmap(it, 1600, 1600 * it.height / it.width, true) } }
    private val w = 1200; private val h = 900

    /** The scene from a hand that moved by [dx], [dy], with a hand in the picture at [hand], and blur by [shake] pixels. */
    private fun shot(dx: Int = 0, dy: Int = 0, hand: Pair<Float, Float>? = .6f to .55f, shake: Int = 0, seed: Int = 1, far: Float = 1f): Bitmap {
        val b = Bitmap.createBitmap(scene, (100 + dx).coerceAtLeast(0), (60 + dy).coerceAtLeast(0), w, minOf(h, scene.height - 60 - dy)).copy(Bitmap.Config.ARGB_8888, true)
        hand?.let { (x, y) ->
            val p = Paint().apply { color = Color.rgb(198, 142, 104); isAntiAlias = true }
            Canvas(b).apply { scale(far, far, w * x, h * y); drawOval(w * x - 55, h * y - 70, w * x + 55, h * y + 70, p); for (i in -2..2) drawRoundRect(w * x + i * 22 - 9, h * y - 150, w * x + i * 22 + 9, h * y - 30, 9f, 9f, p) }
        }
        val px = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }; val r = Random(seed.toLong()); val out = IntArray(px.size)
        for (y in 0 until b.height) for (x in 0 until b.width) {
            var v = -0x1000000
            for (c in listOf(16, 8, 0)) { var s = 0; for (k in -shake..shake) s += px[y * b.width + (x + k).coerceIn(0, b.width - 1)] shr c and 255; v = v or ((s / (2 * shake + 1) + r.nextGaussian() * 4).toInt().coerceIn(0, 255) shl c) }
            out[y * b.width + x] = v
        }
        return Bitmap.createBitmap(out, b.width, b.height, Bitmap.Config.ARGB_8888)
    }
    private fun jpeg(b: Bitmap) = ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 95, it) }.toByteArray()
    private fun same(a: Bitmap, b: Bitmap) = Moment.same(BitmapPixels(a), BitmapPixels(b))

    @Test fun `an unsteady hand and blur are the same scene, anything that moved is not`() {
        val first = shot(shake = 9)
        assertTrue("only the phone moved", same(first, shot(14, 9, seed = 2)))
        assertFalse("the hand is gone", same(first, shot(14, 9, hand = null, seed = 2)))
        assertFalse("the hand went on", same(first, shot(14, 9, hand = .52f to .55f, seed = 2)))
        assertFalse("nor a small one far away", same(shot(shake = 9, far = .4f), shot(14, 9, hand = null, seed = 2)))
        assertFalse("a hand came", same(shot(shake = 9, hand = null), shot(3, 2, seed = 2)))
    }

    @Test fun `a sharper photo takes over only from a shaken one of the same scene`() {
        fun of(vararg b: Bitmap) = steadier(b.map(::jpeg))
        assertEquals("shaken, and nothing moved", 1, of(shot(shake = 9), shot(6, 4, seed = 2)))
        assertEquals("the moving hand stays where it was", 0, of(shot(shake = 9), shot(6, 4, hand = .4f to .5f, seed = 2)))
        assertEquals("the first one is sharp enough", 0, of(shot(), shot(6, 4, seed = 2)))
    }

    private fun roll() = Roll(File(RuntimeEnvironment.getApplication().filesDir, "photos"), { null })

    @Test fun `the finished photo has the hand where it was at the press`() = runBlocking {
        val roll = roll()
        val first = shot(shake = 7)
        val frame = roll.put(Film(jpeg(first), 0, false), w / h.toFloat(), Edit(on = false), Note())
        roll.add(frame.id, listOf(More(jpeg(shot(5, 3, hand = null, seed = 2))), More(jpeg(shot(8, 5, hand = .3f to .5f, seed = 3)))))
        roll.develop(frame)
        val done = roll.picture(frame.id, null)!!
        fun skin(b: Bitmap, x: Float) = b.getPixel((b.width * x).toInt(), (b.height * .55f).toInt()).let { Color.red(it) - Color.blue(it) }
        assertTrue("still there: ${skin(done, .6f)}", skin(done, .6f) > 60)
        val there = done.getPixel((done.width * .3f).toInt(), (done.height * .5f).toInt()); val was = first.getPixel((first.width * .3f).toInt(), (first.height * .5f).toInt())
        assertTrue("and none came in", kotlin.math.abs(Color.red(there) - Color.red(was)) < 30)
    }

    @Test fun `the screen has the finished photo first, and a new shape does not bring the grain back`() = runBlocking {
        val roll = roll()
        fun files(f: io.github.zyvrae.aicam.engine.Frame) = File(RuntimeEnvironment.getApplication().filesDir, "photos/${f.id}").list()!!.toSet()
        for (aspect in listOf(w / h.toFloat(), 1f)) {
            val large = { b: Bitmap -> jpeg(Bitmap.createScaledBitmap(b, w * 3, h * 3, true)) }
            val frame = roll.put(Film(large(shot()), 0, false), aspect, Edit(on = false), Note())
            roll.add(frame.id, listOf(More(large(shot(1, 1, seed = 2))), More(large(shot(2, 1, seed = 3)))))
            assertTrue(roll.preview(frame)); assertFalse("once", roll.preview(frame))
            val first = roll.lay(frame, 720)!!; assertEquals(1, first.level)
            assertTrue("smaller: ${first.source.width}", minOf(first.source.width, first.source.height) in 650..800)
            assertTrue("not finished yet", roll.all().first { it.id == frame.id }.raw)
            val done = roll.develop(frame).frame
            assertFalse(done.raw); assertEquals(3, done.note.merged)
            assertEquals(2, roll.lay(done, 720)!!.level); assertFalse("screen.jpg" in files(frame))
            // The user says it is too wide.
            val wide = roll.reshape(done, io.github.zyvrae.aicam.engine.Shape(4 / 3f, chosen = true))
            val again = if (wide.raw) roll.develop(wide).frame else wide
            assertEquals("a square needs more of the edges, a whole photo does not", aspect == 1f, wide.raw)
            assertEquals("all photos are still in it", 3, again.note.merged)
            val full = roll.picture(frame.id, null)!!
            assertEquals(again.width to again.height, full.width to full.height)
            assertEquals(if (aspect == 1f) 1f else aspect * .75f, full.width / full.height.toFloat(), .01f)
            roll.slim(frame.id)
            assertEquals(setOf("original.jpg", "clean.jpg", "about.json"), files(frame))
        }
    }

    @Test fun `deleting does not wait for the photo being finished`() {
        val times = Times(); val roll = roll().also { it.times = times }
        val frame = roll.put(Film(jpeg(shot()), 0, false), 4 / 3f, Edit(on = false), Note())
        roll.add(frame.id, (2..4).map { More(jpeg(shot(it, it, seed = it))) })
        val at = thread { runCatching { roll.develop(frame) } }
        Thread.sleep(60)
        val start = System.nanoTime(); roll.forget(frame.id); val took = (System.nanoTime() - start) / 1_000_000
        assertTrue("$took ms", took < 250)
        at.join(20_000)
        assertFalse("nothing comes back", File(RuntimeEnvironment.getApplication().filesDir, "photos/${frame.id}").exists())
        assertTrue(roll().all().isEmpty())
    }

    @Test fun `the open photo is finished first, then the newest`() = runBlocking {
        val turns = Turns(); val order = ArrayList<Int>(); val gate = CompletableDeferred<Unit>(); var open = 0
        val jobs = listOf(launch { turns.take({ 0L }) { gate.await() } }) + (1..4).map { n -> launch { turns.take({ if (n == open) 99L else n.toLong() }) { order += n } } }
        repeat(5) { yield() }
        // Opened while it waited.
        open = 2; gate.complete(Unit)
        jobs.forEach { it.join() }
        assertEquals(listOf(2, 4, 3, 1), order)
    }
}
