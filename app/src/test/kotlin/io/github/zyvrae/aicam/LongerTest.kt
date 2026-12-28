package io.github.zyvrae.aicam

import io.github.zyvrae.aicam.engine.live.longer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LongerTest {
    private val t = 33_000_000L

    @Test fun `a phone on a stand takes in much more light, as bright as before`() {
        val (time, iso) = longer(t, 3200, .0005f, 1_000_000_000, 100)!!
        assertTrue(time in t * 5..250_000_000L); assertEquals(t * 3200.0, time * iso.toDouble(), t * 3200 * .01)
    }
    @Test fun `a hand that moves keeps the camera's own shutter`() = assertNull(longer(t, 3200, .05f, 1_000_000_000, 100))
    @Test fun `never below what the sensor can do`() = assertNull(longer(t, 120, .0005f, 1_000_000_000, 100))
}
