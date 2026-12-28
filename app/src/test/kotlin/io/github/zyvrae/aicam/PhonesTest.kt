package io.github.zyvrae.aicam

import android.content.ClipboardManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.zyvrae.aicam.engine.DeviceCapabilities
import io.github.zyvrae.aicam.engine.FaceFrame
import io.github.zyvrae.aicam.engine.LumaGrid
import io.github.zyvrae.aicam.engine.Memory
import io.github.zyvrae.aicam.engine.fake.SampleScene
import io.github.zyvrae.aicam.screen.finder.FinderState
import io.github.zyvrae.aicam.screen.finder.Mode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The same day out with every made-up phone. */
abstract class Phones(private val phone: DeviceCapabilities, private val screen: Pair<String, String>) {
    @get:Rule val compose = createComposeRule()

    @Test fun `everything offered works, and nothing else is offered`() {
        RuntimeEnvironment.setQualifiers(screen.second)
        val camera = StillCamera(SampleScene.Dusk, phone); val store = StillStore()
        lateinit var state: FinderState
        compose.setContent { Finder(camera = camera, now = { compose.mainClock.currentTime }, store = store, memory = Memory.Short(saveAll = true).apply { autoShutter = true }) { state = it } }
        compose.waitForIdle()
        val name = "${phone.name} on ${screen.first}"
        assertEquals(name, phone.portrait, Mode.Portrait in state.modes); assertEquals(name, phone.night, Mode.Night in state.modes); assertEquals(name, phone.manual.any, Mode.Pro in state.modes)
        fun shown(what: String) = compose.onAllNodes(hasContentDescription(what)).fetchSemanticsNodes().isNotEmpty()
        assertEquals(name, phone.hasFront && phone.hasBack, shown("Switch camera")); assertEquals(name, phone.hasFlash, shown("Turn the light on"))
        assertTrue(name, state.zoom.spec.valueAt(state.zoom.spec.detents.last.toFloat()) <= phone.maxZoom + .01f)

        // In every mode: all controls on the screen, large enough, and apart from each other.
        val whole = compose.onRoot().fetchSemanticsNode().boundsInRoot
        state.modes.forEach { mode ->
            compose.runOnIdle { state.choose(mode) }; compose.mainClock.advanceTimeBy(500); compose.waitForIdle()
            val all = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)).fetchSemanticsNodes().filter { SemanticsProperties.Selected !in it.config }
            all.forEach { n ->
                val what = "$name, $mode: ${n.config.getOrNull(SemanticsProperties.ContentDescription)}"; val least = with(n.layoutInfo.density) { 48.dp.roundToPx() } - 1
                assertTrue("$what is ${n.size}", n.size.width >= least && n.size.height >= least)
                assertTrue("$what at ${n.positionInRoot}", n.positionInRoot.x >= -1 && n.positionInRoot.y >= -1 && n.positionInRoot.x + n.size.width <= whole.right + 1 && n.positionInRoot.y + n.size.height <= whole.bottom + 1)
            }
            all.forEachIndexed { i, a -> all.drop(i + 1).forEach { b -> a.boundsInRoot.intersect(b.boundsInRoot).let { assertFalse("$name, $mode: ${a.config} over ${b.config}", it.width > 1 && it.height > 1) } } }
        }
        compose.runOnIdle { state.choose(Mode.Photo) }; compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/shots/phone-${screen.first}-${phone.name.filter { it.isLetter() }}.png")

        // By hand, and by itself: one photo of one scene.
        compose.runOnIdle { state.take() }; compose.mainClock.advanceTimeBy(600); compose.waitForIdle()
        assertEquals(name, 1, store.kept.size)
        fun see(ms: Int, vararg f: io.github.zyvrae.aicam.coach.Face) = repeat(ms / 80) {
            compose.runOnIdle { camera.faceWatcher?.invoke(FaceFrame(f.toList(), android.os.SystemClock.elapsedRealtimeNanos() + it, .75f, LumaGrid(48, 64), 33, 384, f.size)) }
            compose.mainClock.advanceTimeBy(80); compose.waitForIdle()
        }
        see(8_000, face(.5f, .37f, .17f))
        assertTrue("$name: a good moment is seen, missing ${state.missing}", state.goodShot || store.kept.size == 2)
        assertEquals(name, 2, store.kept.size)
    }

    companion object {
        val Screens = listOf("small" to "w320dp-h533dp-hdpi", "phone" to "w412dp-h915dp-xhdpi", "tablet" to "w800dp-h1280dp-xhdpi", "fold" to "w673dp-h841dp-xhdpi", "tabletwide" to "w1280dp-h800dp-land-xhdpi", "cover" to "w384dp-h960dp-xhdpi", "foldwide" to "w841dp-h673dp-land-xhdpi")
        /** Every phone on a usual screen, and every screen with one phone that has a lot and one that has little. */
        val All = DeviceCapabilities.Profiles.map { arrayOf<Any>(it, Screens[1]) } + Screens.filter { it.first != "phone" }.flatMap { s -> listOf(DeviceCapabilities.Galaxy, DeviceCapabilities.Budget).map { arrayOf<Any>(it, s) } }
    }
}

@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class NewPhones(phone: DeviceCapabilities, screen: Pair<String, String>) : Phones(phone, screen) {
    companion object { @JvmStatic @ParameterizedRobolectricTestRunner.Parameters fun all() = All }
}

/** Android 8. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [26])
class OldPhones(phone: DeviceCapabilities, screen: Pair<String, String>) : Phones(phone, screen) {
    companion object { @JvmStatic @ParameterizedRobolectricTestRunner.Parameters fun all() = listOf(DeviceCapabilities.Old, DeviceCapabilities.Budget).flatMap { p -> Screens.take(2).map { arrayOf<Any>(p, it) } } }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [26, 36])
class PhoneReportTest {
    @get:Rule val compose = createComposeRule()

    @Test fun `the report is about the phone and nothing else`() {
        val memory = Memory.Short(saveAll = true).apply { shapes = "back|large|1.0x=1.3333334" }
        lateinit var state: FinderState
        compose.setContent { Finder(camera = StillCamera(capabilities = DeviceCapabilities.Galaxy).apply { squeezes = StillCamera.Sends.Same }, memory = memory, ears = StillEars(private = true)) { state = it } }
        compose.runOnIdle { state.type(); state.edit("my secret wish"); state.useWish(); state.settings = true }
        compose.waitForIdle()
        compose.onNodeWithText("Copy phone report", useUnmergedTree = true).performScrollTo()
        compose.onNodeWithContentDescription("Copy phone report").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Copied", useUnmergedTree = true).assertExists()
        val text = RuntimeEnvironment.getApplication().getSystemService(ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.toString()
        for (part in listOf("Android ", "Zoom: 0.6x, 1.0x, 3.0x, 5.0x", "face focus", "gyroscope", "Live view: 1440 x 1080, 30 a second", "Speech: on the phone", "Shape, back, large, lens 1.0x: photo 1.33 times too wide", "Sizes: photo large", "Last error: none")) assertTrue("$part in\n$text", part in text)
        assertFalse("my secret wish" in text)
        println("report\n$text")
    }
}
