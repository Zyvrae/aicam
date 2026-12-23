package io.github.zyvrae.aicam

import io.github.zyvrae.aicam.control.RingSpec
import io.github.zyvrae.aicam.control.RingState
import io.github.zyvrae.aicam.engine.DeviceCapabilities
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RingTest {
    @Test fun `every real lens is hit exactly on every phone`() = DeviceCapabilities.Profiles.forEach { phone ->
        val zoom = RingSpec.zoom(phone.lenses, phone.maxZoom)
        assertEquals(phone.lenses.size, zoom.stops.size)
        assertEquals(phone.lenses, zoom.stops.keys.map { zoom.valueAt(it.toFloat()) }.map { (it * 10).toInt() / 10f })
        assertEquals(1f, zoom.valueAt(zoom.home.toFloat()), .001f)
        assertEquals(phone.maxZoom, zoom.valueAt(zoom.detents.last.toFloat()), .001f)
    }

    @Test fun `zoom always grows with the ring`() {
        val zoom = RingSpec.zoom(listOf(.6f, 1f, 2f, 5f), 10f)
        zoom.detents.map { zoom.valueAt(it.toFloat()) }.zipWithNext { a, b -> assertTrue("$a < $b", a < b) }
    }

    @Test fun `settles on a nearby stop, otherwise on a detent`() {
        val ring = RingState(RingSpec.zoom(listOf(.6f, 1f, 2f), 10f))
        assertEquals(10, ring.rest(11.2f))
        assertEquals(15, ring.rest(15.3f))
        assertEquals(ring.spec.detents.last, ring.rest(400f))
    }

    @Test fun `real exposure steps land on whole stops`() {
        val thirds = RingSpec.exposure(9, 1 / 3f)
        assertEquals(setOf(-9, -6, -3, 0, 3, 6, 9), thirds.stops.keys)
        assertEquals("+0.7", thirds.format(2f))
    }

    @Test fun `pinching lands on the wanted zoom`() = kotlinx.coroutines.runBlocking {
        val ring = RingState(RingSpec.zoom(listOf(.6f, 1f, 2f), 10f))
        listOf(.6f, 1f, 1.7f, 4f, 10f).forEach { ring.follow(it); assertEquals(it, ring.value, .02f) }
        ring.follow(99f)
        assertEquals(10f, ring.value, .02f)
    }

    @Test fun `exposure shows a sign, and none at zero`() {
        val ev = RingSpec.exposure()
        assertEquals(listOf("-2.0", "0.0", "+0.3"), listOf(-20f, 0f, 3f).map(ev.format))
    }
}
