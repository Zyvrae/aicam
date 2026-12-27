package io.github.zyvrae.aicam

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import io.github.zyvrae.aicam.coach.allowedZoom
import io.github.zyvrae.aicam.engine.Film
import io.github.zyvrae.aicam.engine.live.develop
import io.github.zyvrae.aicam.screen.finder.Ratio
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream

/** Round things stay round, from the sensor to the file. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [26, 36])
class StretchTest {
    private fun circle(w: Int, h: Int, turn: Int, mirror: Boolean): Film {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(b).apply { drawColor(Color.BLACK); drawCircle(w / 2f, h / 2f, h * .2f, Paint().apply { color = Color.WHITE; isAntiAlias = true }) }
        return Film(ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 97, it) }.toByteArray(), turn, mirror)
    }

    private fun Bitmap.lit(x: Int, y: Int) = Color.green(getPixel(x, y)) > 127

    @Test fun `a circle stays a circle in every shape, turn and camera`() {
        for ((w, h) in listOf(1600 to 1200, 1601 to 1201, 1920 to 1080)) for (ratio in Ratio.entries) for (turn in listOf(0, 90, 180, 270)) for (mirror in listOf(false, true)) {
            // Held upright the sensor lies on its side. Held sideways it does not.
            val aspect = if (turn % 180 != 0) ratio.portrait else 1 / ratio.portrait
            val photo = develop(circle(w, h, turn, mirror), aspect)!!
            val name = "$w x $h ${ratio.title} $turn $mirror"
            val across = (0 until photo.width).count { photo.lit(it, photo.height / 2) }
            val down = (0 until photo.height).count { photo.lit(photo.width / 2, it) }
            assertEquals(name, h * .4f, across.toFloat(), 2.5f)
            assertEquals(name, h * .4f, down.toFloat(), 2.5f)
            assertEquals(name, aspect, photo.width.toFloat() / photo.height, aspect * .005f)
        }
    }

    @Test fun `zoom by itself stays small, unless a real lens does it`() {
        val one = listOf(1f); val three = listOf(.6f, 1f, 3f)
        assertEquals(1.5f, allowedZoom(4f, one, dim = false), 0f)
        assertEquals(1.2f, allowedZoom(4f, one, dim = true), 0f)
        assertEquals(1.3f, allowedZoom(1.3f, one, dim = false), 0f)
        assertEquals("between the lenses", 1.5f, allowedZoom(2.4f, three, dim = false), 0f)
        assertEquals("the long lens itself", 3f, allowedZoom(3f, three, dim = false), 0f)
        assertEquals(4.5f, allowedZoom(8f, three, dim = false), 0f)
        assertEquals("no long lens in the dark", 1.2f, allowedZoom(8f, three, dim = true), 0f)
        assertEquals("the camera's own end", 2f, allowedZoom(8f, three, dim = false, most = 2f), 0f)
    }
}
