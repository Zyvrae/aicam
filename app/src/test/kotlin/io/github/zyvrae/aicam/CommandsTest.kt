package io.github.zyvrae.aicam

import io.github.zyvrae.aicam.coach.Command
import io.github.zyvrae.aicam.coach.understand
import io.github.zyvrae.aicam.coach.wishOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CommandsTest {
    @Test fun `plain orders are understood`() {
        for ((said, want) in listOf(
            "timer ten" to Command.Timer(10), "Set a timer for 3 seconds" to Command.Timer(3), "timer 5s" to Command.Timer(5), "no timer" to Command.Timer(0),
            "flash on" to Command.Light(true), "turn off the light please" to Command.Light(false),
            "zoom two times" to Command.ZoomTo(2f), "zoom 1.5" to Command.ZoomTo(1.5f), "zoom to 3x" to Command.ZoomTo(3f), "zoom in" to Command.ZoomBy(1.5f), "zoom out" to Command.ZoomBy(1 / 1.5f),
            "flip" to Command.Flip(null), "switch camera" to Command.Flip(null), "selfie" to Command.Flip(true), "back camera" to Command.Flip(false),
            "black and white" to Command.BlackWhite(true), "black and white off" to Command.BlackWhite(false), "back to colour" to Command.BlackWhite(false),
            "auto on" to Command.Auto(true), "turn auto shutter off" to Command.Auto(false),
            "take it" to Command.Take, "Take a photo now" to Command.Take, "cheese!" to Command.Take,
        )) assertEquals(said, want, understand(said))
    }

    @Test fun `anything with more in it is a wish, not a guess`() {
        for (said in listOf("my mum in front of the temple, warm, show the whole tower", "zoom in on the red boat", "black and white photo of the bridge", "take a photo of my dog", "the light on the wall", "the lamp", "flash", "auto", "two people", "timer on the wall", "front of the temple", "")) assertNull(said, understand(said))
    }

    @Test fun `a wish is one line of 200 letters at most`() {
        assertEquals("a b", wishOf(" a \n b "))
        assertEquals(200, wishOf("😀".repeat(300)).let { it.codePointCount(0, it.length) })
    }
}
