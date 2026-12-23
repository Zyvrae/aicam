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
import androidx.compose.ui.unit.dp
import io.github.zyvrae.aicam.coach.CoachPhase
import io.github.zyvrae.aicam.coach.CoachTarget
import io.github.zyvrae.aicam.screen.finder.FinderState
import io.github.zyvrae.aicam.screen.finder.Preset
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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

    private fun open(preset: Preset? = null) {
        compose.setContent { Finder { state = it } }
        if (preset != null) show(preset)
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
        compose.onNodeWithText("Find the shot", useUnmergedTree = true).assertExists()
        compose.onNodeWithContentDescription("Find the shot").performClick()
        compose.waitUntil(8000) { state.coach.phase == CoachPhase.Guiding }
        compose.runOnIdle { state.gap().let { state.lookThrough(-it.x, -it.y) } }
        compose.mainClock.advanceTimeBy(1500)
        compose.waitForIdle()
        assertEquals("gap ${state.gap()} pan ${state.pan}", CoachPhase.Ready, state.coach.phase)
        compose.onNodeWithText("Soft light, hold here", useUnmergedTree = true).assertExists()
    }

    private fun touchTargets(qualifiers: String) {
        RuntimeEnvironment.setQualifiers(qualifiers)
        open()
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

    @Test fun `no subject is named when the coach may not name one`() {
        compose.setContent { Finder(engine = { CoachTarget(400f, 420f, 212f, subject = null, tip = null) }) { state = it } }
        compose.onNodeWithContentDescription("Find the shot").performClick()
        compose.waitUntil(8000) { state.coach.phase == CoachPhase.Guiding }
        compose.onNodeWithText("Demo coach", useUnmergedTree = true).assertExists()
    }
}
