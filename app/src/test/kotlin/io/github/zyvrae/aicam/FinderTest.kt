package io.github.zyvrae.aicam

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import io.github.zyvrae.aicam.coach.CoachPhase
import io.github.zyvrae.aicam.coach.CoachResult
import io.github.zyvrae.aicam.coach.CoachTarget
import io.github.zyvrae.aicam.engine.CameraStatus
import io.github.zyvrae.aicam.engine.CoachEngine
import io.github.zyvrae.aicam.engine.CoachFrame
import io.github.zyvrae.aicam.engine.CoachTimeoutMs
import io.github.zyvrae.aicam.engine.DeviceCapabilities
import io.github.zyvrae.aicam.engine.fake.CoachScript
import io.github.zyvrae.aicam.screen.finder.Dial
import io.github.zyvrae.aicam.screen.finder.FinderState
import io.github.zyvrae.aicam.screen.finder.Mode
import io.github.zyvrae.aicam.screen.finder.Preset
import kotlinx.coroutines.runBlocking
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

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi")
class FinderTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var state: FinderState

    private fun open(engine: CoachEngine? = null, camera: StillCamera? = null, onTurnOn: (() -> Unit)? = null) {
        compose.setContent { Finder(engine = engine, camera = camera, now = { compose.mainClock.currentTime }, onTurnOn = onTurnOn) { state = it } }
        compose.waitForIdle()
    }
    private fun pass(ms: Long) { compose.mainClock.advanceTimeBy(ms); compose.waitForIdle() }
    private fun tap(name: String) { compose.onNodeWithContentDescription(name).performClick(); compose.waitForIdle() }
    private fun says(text: String) = compose.onNodeWithText(text, useUnmergedTree = true).assertExists()
    private fun until(phase: CoachPhase, within: Long = 12_000) {
        var left = within
        while (state.coach.phase != phase && left > 0) { pass(50); left -= 50 }
        assertEquals(phase, state.coach.phase)
    }
    /** Turns the phone so that the subject moves by this many pixels on screen. */
    private fun turn(dx: Float, dy: Float) = compose.runOnIdle {
        val reach = 1.05f * 528f * state.scale()
        state.turned(dx / reach, dy / reach)
    }
    private fun findAndMerge() {
        tap("Find the shot")
        until(CoachPhase.Guiding)
        pass(600)
        compose.runOnIdle { state.gap() }.let { turn(-it.x, -it.y) }
        until(CoachPhase.Ready, 3000)
    }
    private fun show(preset: Preset) { compose.runOnIdle { runBlocking { state.show(preset) } }; compose.waitForIdle() }

    @Test fun `the app cannot reach the internet`() {
        val context: Context = RuntimeEnvironment.getApplication()
        val asked = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty()
        assertFalse(Manifest.permission.INTERNET in asked)
        assertTrue(asked.filter { it.startsWith("android.permission.") }.all { it == Manifest.permission.CAMERA || it == Manifest.permission.VIBRATE })
    }

    @Test fun `the shutter works in every coach state`() {
        open()
        listOf(Preset.Idle, Preset.Scanning, Preset.Guiding, Preset.Almost, Preset.Ready).forEach { preset ->
            show(preset)
            val before = state.shot
            compose.onNode(hasContentDescription("Take photo", substring = true)).performClick()
            compose.waitForIdle()
            assertNotNull(state.shot)
            assertTrue("$preset", state.shot !== before)
            assertEquals(CoachPhase.Idle, state.coach.phase)
        }
    }

    @Test fun `finding, moving the phone and merging ends ready`() {
        open()
        findAndMerge()
        says("Soft light, hold here")
        compose.onNodeWithContentDescription("Scan again").assertExists()
        compose.onNodeWithContentDescription("Cancel").assertDoesNotExist()
    }

    @Test fun `the picture still moves once the shot is found, on both kinds of scene`() {
        open()
        findAndMerge()
        val before = state.pan
        compose.runOnIdle { state.lookThrough(12f, 0f) }
        assertTrue(state.pan != before)
        pass(100)
        assertEquals("a small drift keeps the shot", CoachPhase.Ready, state.coach.phase)
    }

    @Test fun `drifting apart goes back to guiding, zooms out, and can merge again`() {
        open(camera = StillCamera())
        findAndMerge()
        assertTrue(state.coachZoom.value > 1.3f)
        turn(200f, 0f)
        pass(100)
        assertEquals(CoachPhase.Guiding, state.coach.phase)
        pass(1000)
        assertEquals(1f, state.coachZoom.value, .01f)
        assertEquals(1f, state.ghost.value, .01f)
        compose.runOnIdle { state.gap() }.let { turn(-it.x, -it.y) }
        until(CoachPhase.Ready, 3000)
    }

    @Test fun `turning far away loses the subject and coming back finds it`() {
        open(camera = StillCamera())
        findAndMerge()
        turn(3000f, 0f)
        pass(500)
        assertEquals(CoachPhase.Lost, state.coach.phase)
        says("The shot is out of view")
        compose.runOnIdle { state.gap() }.let { turn(-it.x * .8f, 0f) }
        until(CoachPhase.Guiding, 500)
    }

    @Test fun `scan again works from ready`() {
        open()
        findAndMerge()
        // Waiting for idle would sit out the whole scan.
        compose.mainClock.autoAdvance = false
        compose.onNodeWithContentDescription("Scan again").performClick()
        compose.mainClock.advanceTimeBy(600)
        assertEquals(CoachPhase.Scanning, state.coach.phase)
        assertEquals("the coach looks at the whole view again", 1f, state.coachZoom.value, .05f)
        compose.mainClock.autoAdvance = true
        // Nobody moved, so the new answer is already lined up.
        until(CoachPhase.Ready)
    }

    @Test fun `the coach sees the current frame, live or not`() {
        val seen = mutableListOf<CoachFrame>()
        open(engine = { seen += it; CoachResult.NothingFound }, camera = StillCamera())
        tap("Find the shot")
        until(CoachPhase.NothingFound)
        assertTrue(seen.single().live)
        val shape = seen.single().picture.let { it.width.toFloat() / it.height }
        assertEquals("cropped to what the user sees", state.viewSize.width / state.viewSize.height, shape, .01f)
    }

    @Test fun `every answer is shown, the camera stays usable, and messages leave by themselves`() {
        open()
        val words = mapOf(
            CoachScript.NothingFound to "No clear shot here", CoachScript.Offline to "No connection",
            CoachScript.LimitReached to "No scans left today", CoachScript.Failed to "That scan did not work",
        )
        words.forEach { (script, text) ->
            compose.runOnIdle { state.scripted!!.script = script }
            tap("Find the shot")
            until(CoachPhase.valueOf(script.name))
            says(text)
            pass(7500)
            assertEquals(CoachPhase.Idle, state.coach.phase)
        }
    }

    @Test fun `no answer in time counts as failed`() {
        open()
        compose.runOnIdle { state.scripted!!.script = CoachScript.NoAnswer }
        compose.mainClock.autoAdvance = false
        compose.onNodeWithContentDescription("Find the shot").performClick()
        compose.mainClock.advanceTimeBy(CoachTimeoutMs - 500)
        assertEquals(CoachPhase.Scanning, state.coach.phase)
        compose.mainClock.advanceTimeBy(1500)
        assertEquals(CoachPhase.Failed, state.coach.phase)
    }

    @Test fun `an engine that throws counts as failed`() {
        open(engine = { error("broken") })
        tap("Find the shot")
        until(CoachPhase.Failed)
    }

    @Test fun `a one lens phone is never zoomed past 2x by the coach, however small the subject`() {
        open(engine = { CoachResult.Found(CoachTarget(410f, 390f, 60f, null, null)) }, camera = StillCamera(capabilities = DeviceCapabilities.Budget))
        // Phones without a gyroscope follow the picture instead; the test moves it by hand.
        findAndMerge()
        assertTrue("${state.zoom.value * state.coachZoom.value}", state.zoom.value * state.coachZoom.value in 1.5f..2.001f)
        compose.onNodeWithContentDescription("Cancel").assertDoesNotExist()
    }

    @Test fun `the camera is told about zoom, focus, light and manual values`() {
        val camera = StillCamera()
        open(camera = camera)
        compose.runOnIdle { state.pinch(2f) }
        compose.waitForIdle()
        assertEquals(2f, camera.lastZoom, .05f)
        compose.runOnIdle { state.focusAt(Offset(200f, 300f), lock = true); state.drag(Offset(0f, -60f * state.density)) }
        compose.waitForIdle()
        assertEquals(Offset(200f, 300f) to true, camera.lastFocus)
        assertTrue(camera.lastExposure > 0)
        tap("Turn the light on")
        assertTrue(camera.torch)
        compose.runOnIdle { state.choose(Mode.Night) }
        compose.waitForIdle()
        assertTrue(camera.boost)
        assertEquals("changing mode lets go of the exposure", 0, camera.lastExposure)
        compose.runOnIdle { state.choose(Mode.Pro); runBlocking { state.pro.rings.getValue(Dial.Iso).jumpTo(4) } }
        compose.waitForIdle()
        assertEquals(100, camera.lastManual.iso)
        compose.runOnIdle { state.choose(Mode.Photo) }
        compose.waitForIdle()
        assertEquals("leaving Pro gives control back", null, camera.lastManual.iso)
    }

    @Test fun `only what the phone has is shown`() {
        open(camera = StillCamera(capabilities = DeviceCapabilities.Budget.copy(hasFront = false, hasFlash = false)))
        assertEquals(listOf(Mode.Photo, Mode.Video), state.modes)
        listOf("Switch camera", "Turn the light on", "Look, none").forEach { compose.onNodeWithContentDescription(it).assertDoesNotExist() }
        compose.runOnIdle { state.use(DeviceCapabilities.Everything) }
        compose.waitForIdle()
        assertEquals(Mode.entries.toList(), state.modes)
    }

    @Test fun `losing a mode falls back to photo`() {
        open()
        compose.runOnIdle { state.choose(Mode.Pro); state.use(DeviceCapabilities.Budget) }
        assertEquals(Mode.Photo, state.mode)
    }

    @Test fun `leaving the app stops everything`() {
        val camera = StillCamera()
        open(camera = camera)
        tap("Turn the light on")
        compose.runOnIdle { state.choose(Mode.Video); state.press(); state.away() }
        compose.waitForIdle()
        assertFalse(state.recording || camera.torch)
        compose.runOnIdle { state.choose(Mode.Photo) }
        findAndMerge()
        compose.runOnIdle { state.away() }
        assertEquals(CoachPhase.Idle, state.coach.phase)
    }

    @Test fun `another app holding the camera is explained and can be retried`() {
        val camera = StillCamera().apply { status = CameraStatus.InUse }
        open(camera = camera)
        says("Another app has the camera")
        tap("Try again")
        assertEquals(1, camera.retries)
        compose.runOnIdle { camera.status = CameraStatus.Running }
        compose.waitForIdle()
        compose.onNodeWithText("Another app has the camera", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun `a refused camera shows a labelled sample and a way in`() {
        var asked = 0
        open(onTurnOn = { asked++ })
        says("Sample, not saved")
        tap("Turn on the camera")
        assertEquals(1, asked)
    }

    @Test fun `the last photo opens and closes, and says it is not saved`() {
        open(camera = StillCamera())
        compose.onNode(hasContentDescription("Open the last photo", substring = true)).assertDoesNotExist()
        tap("Take photo")
        pass(600)
        compose.onNode(hasContentDescription("Open the last photo", substring = true)).performClick()
        says("Not saved. It is gone when you close the app.")
        tap("Back to the camera")
        assertFalse(state.viewing)
    }

    private fun touchTargets(qualifiers: String) {
        RuntimeEnvironment.setQualifiers(qualifiers)
        open(camera = StillCamera())
        Preset.entries.forEach { preset ->
            show(preset)
            val clickable = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)).fetchSemanticsNodes()
            assertTrue(clickable.size >= 3)
            clickable.forEach {
                val min = with(it.layoutInfo.density) { 48.dp.roundToPx() } - 1
                assertTrue("$preset ${it.config} ${it.size}", it.size.width >= min && it.size.height >= min)
            }
            // Clipping or overlap would also shrink a target: no two controls may share space.
            val boxes = clickable.filter { SemanticsProperties.Selected !in it.config }.map { it.config to it.boundsInRoot }
            boxes.forEachIndexed { i, (nameA, a) ->
                boxes.drop(i + 1).forEach { (nameB, b) ->
                    val overlap = a.intersect(b)
                    assertFalse("$preset $nameA over $nameB by $overlap", overlap.width > 1 && overlap.height > 1)
                }
            }
        }
    }

    @Test fun `targets are 48 dp on a tall phone`() = touchTargets("w412dp-h915dp-xhdpi")
    @Test fun `targets are 48 dp on a short phone`() = touchTargets("w360dp-h640dp-xhdpi")
    @Test fun `targets are 48 dp in landscape`() = touchTargets("w915dp-h412dp-land-xhdpi")
    @Test fun `targets are 48 dp in small landscape`() = touchTargets("w640dp-h360dp-land-xhdpi")

    @Test fun `no subject is ever named over the live camera`() {
        open(camera = StillCamera())
        tap("Find the shot")
        until(CoachPhase.Guiding)
        says("Demo coach")
        assertNull(state.coach.target?.subject)
        assertNull(state.coach.target?.tip)
    }
}
