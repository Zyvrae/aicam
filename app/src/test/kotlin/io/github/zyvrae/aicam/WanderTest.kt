package io.github.zyvrae.aicam

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.performSemanticsAction
import io.github.zyvrae.aicam.engine.Memory
import io.github.zyvrae.aicam.engine.fake.SampleScene
import io.github.zyvrae.aicam.screen.finder.FinderState
import io.github.zyvrae.aicam.screen.finder.Mode
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Someone who taps everything there is, in any order. Nothing may break, and there is always a way back to a working shutter. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class WanderTest(private val screen: String, private val font: Float, private val seed: Long) {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun `tapping everything breaks nothing`() {
        RuntimeEnvironment.setQualifiers(screen); RuntimeEnvironment.setFontScale(font)
        val camera = StillCamera(SampleScene.Dusk); val store = StillStore(); lateinit var state: FinderState
        compose.setContent { Finder(camera = camera, now = { compose.mainClock.currentTime }, store = store, memory = Memory.Short(), ears = StillEars()) { state = it } }
        compose.waitForIdle()
        val r = Random(seed); val told = ArrayList<String>()
        fun name(n: androidx.compose.ui.semantics.SemanticsNode) = n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString() ?: n.config.getOrNull(SemanticsProperties.Text)?.joinToString() ?: "?"
        try {
            repeat(140) {
                if (r.nextInt(12) == 0) { told += "back"; compose.runOnIdle { compose.activity.onBackPressedDispatcher.let { b -> if (b.hasEnabledCallbacks()) b.onBackPressed() } } }
                else {
                    val all = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)); val nodes = all.fetchSemanticsNodes()
                    assertTrue("something can be tapped", nodes.isNotEmpty())
                    val i = r.nextInt(nodes.size); told += name(nodes[i]); all[i].performSemanticsAction(SemanticsActions.OnClick)
                }
                compose.mainClock.advanceTimeBy(if (r.nextInt(4) == 0) 1_500 else 120); compose.waitForIdle()
            }
            // Home again.
            repeat(8) { compose.runOnIdle { compose.activity.onBackPressedDispatcher.let { b -> if (b.hasEnabledCallbacks()) b.onBackPressed() } }; compose.mainClock.advanceTimeBy(500); compose.waitForIdle() }
            compose.runOnIdle { state.away() }; compose.mainClock.advanceTimeBy(2_000); compose.waitForIdle()
            assertTrue("a way back", !state.viewing && !state.settings && !state.recording && !state.partyOn)
            compose.runOnIdle { state.choose(Mode.Photo); state.timer = 0 }; compose.mainClock.advanceTimeBy(1_000); compose.waitForIdle()
            val before = camera.shots
            compose.runOnIdle { state.take() }; compose.mainClock.advanceTimeBy(1_500); compose.waitForIdle()
            assertTrue("the shutter works", camera.shots > before)
            assertEquals("every waiting photo is kept once", state.frames.size, state.frames.map { it.id }.toSet().size)
        } catch (e: Throwable) { throw AssertionError("after ${told.takeLast(14)}: $e", e) }
    }

    companion object {
        @JvmStatic @ParameterizedRobolectricTestRunner.Parameters(name = "{0} {1} {2}")
        fun all() = listOf("w360dp-h640dp-xhdpi" to 1f, "w360dp-h640dp-xhdpi" to 2f, "w412dp-h915dp-xhdpi" to 1f, "w640dp-h360dp-land-xhdpi" to 1f).flatMap { (q, f) -> (1L..4L).map { arrayOf<Any>(q, f, it) } }
    }
}
