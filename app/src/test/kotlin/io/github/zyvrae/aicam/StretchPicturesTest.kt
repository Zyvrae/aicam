package io.github.zyvrae.aicam

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import io.github.zyvrae.aicam.engine.fit
import org.junit.Assume.assumeTrue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.Random
import kotlin.math.abs
import kotlin.math.ln

/** Needs the test pictures. Plays a camera that sends right, wide and narrow photos, moved and tilted a little, in other light and with grain. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class StretchPicturesTest {
    @Test fun `no picture is called stretched when it is not, 1`() = check(0)
    @Test fun `no picture is called stretched when it is not, 2`() = check(1)
    @Test fun `no picture is called stretched when it is not, 3`() = check(2)
    @Test fun `no picture is called stretched when it is not, 4`() = check(3)

    private fun check(part: Int) {
        assumeTrue(PictureSet.folder != null)
        val all = PictureSet.entries.filterIndexed { i, _ -> i % 4 == part }.map { it.file }
        val count = sortedMapOf<String, IntArray>()
        val rnd = Random(3L + part); var ms = 0L; var n = 0
        val wrong = mutableListOf<String>()
        for ((k, file) in all.withIndex()) {
            val full = BitmapFactory.decodeFile(file.path)
            val tall = full.height > full.width
            // The largest 4:3 part is what the sensor sees.
            val sw: Int; val sh: Int
            if (tall) { sw = minOf(full.width, full.height * 3 / 4); sh = sw * 4 / 3 } else { sh = minOf(full.height, full.width * 3 / 4); sw = sh * 4 / 3 }
            for (kind in listOf("right", "wide", "live wide", "moved", "zoomed live")) {
                val dx = (rnd.nextFloat() - .5f) * .05f; val dy = (rnd.nextFloat() - .5f) * .05f
                fun part(of: Float, by: Float, ox: Float, oy: Float, tw: Int, th: Int, light: Float, grain: Float): Bitmap {
                    val out = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888)
                    val w = sw * of * .93f; val h = sh * by * .93f
                    val m = Matrix().apply { if (grain > 5) postRotate((rnd.nextFloat() - .5f) * 3, full.width / 2f, full.height / 2f); postTranslate(-(full.width / 2f + ox * sw - w / 2), -(full.height / 2f + oy * sh - h / 2)); postScale(tw / w, th / h) }
                    Canvas(out).drawBitmap(full, m, Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setScale(light, light, light * .9f, 1f) }) })
                    val px = IntArray(tw * th).also { out.getPixels(it, 0, tw, 0, 0, tw, th) }
                    for (i in px.indices) { val g = (rnd.nextGaussian() * grain).toInt(); fun c(s: Int): Int { return ((px[i] shr s and 255) + g).coerceIn(0, 255) shl s }; px[i] = -0x1000000 or c(16) or c(8) or c(0) }
                    return out.apply { setPixels(px, 0, tw, 0, 0, tw, th) }
                }
                val tw = if (tall) 384 else 512; val th = if (tall) 512 else 384
                // A 16:9 cut keeps the long side and three quarters of the short one.
                val cx = if (tall) .75f else 1f; val cy = if (tall) 1f else .75f
                val photo = if (kind == "wide") part(cx, cy, dx, dy, tw, th, 1.15f, 4f) else part(1f, 1f, dx, dy, tw, th, 1.15f, 4f)
                val live = when (kind) {
                    "live wide" -> part(cx, cy, 0f, 0f, tw, th, .9f, 8f)
                    "zoomed live" -> part(.88f, .88f, 0f, 0f, tw, th, .9f, 8f)
                    "moved" -> part(1f, 1f, dx + .3f, dy, tw, th, .9f, 8f)
                    else -> part(1f, 1f, 0f, 0f, tw, th, .9f, 8f)
                }
                val a = seen(photo); val b = seen(live)
                val from = System.nanoTime()
                val f = fit(a, b)
                ms += (System.nanoTime() - from) / 1_000_000; n++
                val truth = when (kind) { "wide" -> if (tall) 4 / 3f else .75f; "live wide" -> if (tall) .75f else 4 / 3f; else -> 1f }
                val c = count.getOrPut(kind) { IntArray(3) }
                if (f == null) c[2]++ else if (abs(ln(f.wide / truth)) < .06f) c[0]++ else { c[1]++; wrong += "$kind ${file.name.take(6)} $f" }
            }
            if (k % 50 == 0) println("report $k")
        }
        count.forEach { (k, c) -> println("report $k: right ${c[0]}, wrong ${c[1]}, not sure ${c[2]}") }
        println("report ${ms / n} ms each"); wrong.forEach { println("report $it") }
        // Most of them must be measured, or this would be of no use.
        assertTrue(count.filterKeys { it == "right" || it == "wide" }.values.all { it[0] > all.size * .6 })
        assertEquals(wrong.joinToString("\n"), 0, wrong.size)
    }
}
