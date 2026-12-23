package io.github.zyvrae.aicam

import androidx.camera.core.CameraState
import io.github.zyvrae.aicam.engine.CameraStats
import io.github.zyvrae.aicam.engine.CameraStatus
import io.github.zyvrae.aicam.engine.DeviceCapabilities
import io.github.zyvrae.aicam.engine.LumaGrid
import io.github.zyvrae.aicam.engine.PictureMotion
import io.github.zyvrae.aicam.engine.detectLenses
import io.github.zyvrae.aicam.engine.live.FrameCounter
import io.github.zyvrae.aicam.engine.live.cameraStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import kotlin.random.Random

class CameraMathTest {
    @Test fun `macro and depth cameras are not lenses`() {
        assertEquals(listOf(1f), detectLenses(1f, 8f, listOf(.95f, 1.1f, 1.4f)))
        assertEquals(listOf(.6f, 1f, 2f), detectLenses(.6f, 10f, listOf(.61f, 1f, 2.1f)))
        assertEquals(listOf(.5f, 1f, 3f, 5f), detectLenses(.5f, 30f, listOf(.5f, 2.9f, 3.1f, 5f)))
        assertEquals("a long lens zoom cannot reach is not shown", listOf(1f), detectLenses(1f, 4f, listOf(5f)))
    }

    @Test fun `one lens gets a 2x mark`() {
        assertEquals(listOf(1f, 2f), DeviceCapabilities.Budget.zoomMarks)
        assertEquals(listOf(.6f, 1f, 2f), DeviceCapabilities.ThreeLenses.zoomMarks)
    }

    /** A 4 x 2 sensor picture whose brightest cell is its top left. */
    private fun turned(rotation: Int, mirror: Boolean = false): Pair<Int, Int> {
        val y = ByteBuffer.wrap(ByteArray(12)).apply { put(0, 200.toByte()) } // 4 wide with a stride of 6
        val upright = rotation % 180 == 0
        val g = LumaGrid(if (upright) 4 else 2, if (upright) 2 else 4).apply { fill(y, 6, 4, 2, rotation, mirror) }
        val i = g.cells.indexOfFirst { it.toInt() != 0 }
        return i % g.width to i / g.width
    }

    @Test fun `the picture is turned upright`() {
        assertEquals(0 to 0, turned(0))
        assertEquals(1 to 0, turned(90))
        assertEquals(3 to 1, turned(180))
        assertEquals(0 to 3, turned(270))
        assertEquals(3 to 0, turned(0, mirror = true))
    }

    private fun scene(dx: Int, dy: Int, light: Int = 0) = LumaGrid(96, 128).apply {
        val r = Random(3); val blocks = List(40) { intArrayOf(r.nextInt(-20, 110), r.nextInt(-20, 140), r.nextInt(6, 26), r.nextInt(40, 200)) }
        for (y in 0 until height) for (x in 0 until width) {
            val v = blocks.lastOrNull { (bx, by, s, _) -> x - dx in bx..bx + s && y - dy in by..by + s }?.get(3) ?: 90
            cells[y * width + x] = (v + light).coerceIn(0, 255).toByte()
        }
    }

    @Test fun `movement is read from the picture alone`() {
        val motion = PictureMotion()
        motion.follow(scene(0, 0))
        val (x, y) = motion.follow(scene(5, -7))
        assertEquals(5f / 96, x, .8f / 96)
        assertEquals(-7f / 128, y, .8f / 128)
    }

    @Test fun `brighter light is not movement, and neither is a blank wall`() {
        val motion = PictureMotion()
        motion.follow(scene(0, 0))
        val (x, y) = motion.follow(scene(0, 0, light = 30))
        assertTrue(x * 96 in -.6f..0.6f && y * 128 in -.6f..0.6f)
        val wall = PictureMotion().apply { follow(LumaGrid(96, 128)) }
        assertEquals(0f to 0f, wall.follow(LumaGrid(96, 128)))
    }

    @Test fun `the histogram puts black left and white right`() {
        val g = LumaGrid(4, 4).apply { cells.fill(255.toByte(), 8, 16) }
        val h = g.histogram(8)
        assertEquals(1f, h.first()); assertEquals(1f, h.last()); assertEquals(0f, h[4])
    }

    @Test fun `camera trouble is sorted into what the user can do about it`() {
        val open = CameraState.Type.OPENING
        assertEquals(CameraStatus.InUse, cameraStatus(open, CameraState.ERROR_CAMERA_IN_USE))
        assertEquals(CameraStatus.InUse, cameraStatus(CameraState.Type.PENDING_OPEN, null))
        assertEquals(CameraStatus.Blocked, cameraStatus(open, CameraState.ERROR_CAMERA_DISABLED))
        assertEquals(CameraStatus.Failed, cameraStatus(open, CameraState.ERROR_CAMERA_FATAL_ERROR))
        assertEquals(CameraStatus.Running, cameraStatus(CameraState.Type.OPEN, null))
        assertEquals("coming back from the background is not an error", CameraStatus.Starting, cameraStatus(CameraState.Type.CLOSED, null))
    }

    @Test fun `dropped frames are counted, slow ones in the dark are not`() {
        val ms = 1_000_000L
        var stats = CameraStats()
        val counter = FrameCounter { stats = it }
        var t = 5_000 * ms
        fun frames(n: Int, every: Long) = repeat(n) { counter.frame(t, every * ms); counter.frame(t, every * ms); t += every * ms }
        frames(20, 33)
        t += 66 * ms // two missing
        frames(20, 33)
        frames(20, 66) // the camera itself slowed down
        assertEquals(2, stats.dropped)
        assertTrue("both streams count once: ${stats.frames}", stats.frames <= 60)
    }

    @Test fun `frame rate is right`() {
        var stats = CameraStats()
        val counter = FrameCounter { stats = it }
        for (i in 1..70) counter.frame(i * 33_333_333L, 33_333_333L)
        assertEquals(30f, stats.fps, .1f)
        assertEquals(0, stats.dropped)
    }

    @Test fun `the phone's own mode is used only if it takes nothing away`() {
        val had = .6f..10f
        fun lost(zoom: ClosedFloatingPointRange<Float>? = had, exposure: Boolean = true, pixels: Long = 12_000_000) = io.github.zyvrae.aicam.engine.live.whatIsLost(zoom, had, exposure, true, pixels, 12_000_000)
        assertEquals(null, lost())
        assertEquals("the wide lens is gone", "zoom", lost(1f..10f))
        assertEquals("zoom", lost(.6f..1f)); assertEquals("zoom", lost(null))
        assertEquals("exposure", lost(exposure = false)); assertEquals("photo size", lost(pixels = 3_000_000))
    }
}
