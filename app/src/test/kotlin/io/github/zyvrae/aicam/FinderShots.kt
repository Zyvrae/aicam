package io.github.zyvrae.aicam

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.zyvrae.aicam.debug.DebugTools
import io.github.zyvrae.aicam.engine.DeviceCapabilities
import io.github.zyvrae.aicam.engine.fake.SampleScene
import io.github.zyvrae.aicam.screen.finder.FinderState
import io.github.zyvrae.aicam.screen.finder.Mode
import io.github.zyvrae.aicam.screen.finder.Preset
import io.github.zyvrae.aicam.screen.finder.Ratio
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Every state on every sample scene, on each kind of phone. Images land in app/build/shots. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class FinderShots(private val phone: String, private val qualifiers: String, private val font: Float, private val scene: SampleScene) {
    @get:Rule val compose = createComposeRule()

    @Test fun states() {
        RuntimeEnvironment.setQualifiers(qualifiers)
        RuntimeEnvironment.setFontScale(font)
        lateinit var state: FinderState
        compose.setContent { Finder(scene) { state = it } }
        Preset.entries.forEach { preset ->
            compose.runOnIdle { runBlocking { state.show(preset) } }
            compose.mainClock.advanceTimeBy(1000)
            compose.onRoot().captureRoboImage("build/shots/$phone-${scene.name}-$preset.png".lowercase())
        }
    }

    @Test fun extras() {
        if (phone != "tall" || scene != SampleScene.Dusk) return
        RuntimeEnvironment.setQualifiers(qualifiers)
        lateinit var state: FinderState
        compose.setContent { Finder(scene) { state = it } }
        fun shoot(name: String) = compose.onRoot().captureRoboImage("build/shots/extra-$name.png")
        compose.runOnIdle { state.take(); state.look = "Pepper"; state.use(DeviceCapabilities.Budget) }
        compose.waitForIdle()
        shoot("look-budget")
        compose.runOnIdle { state.choose(Mode.Video); state.ratio = Ratio.Tall }
        compose.waitForIdle()
        shoot("video")
        compose.runOnIdle { state.choose(Mode.Photo); state.ratio = Ratio.Square; state.look = null; state.timer = 5 }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.runOnIdle { state.press() }
        compose.mainClock.advanceTimeBy(300)
        shoot("countdown")
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0} {3}")
        fun all(): List<Array<Any>> {
            val tall = SampleScene.entries.map { arrayOf<Any>("tall", "w412dp-h915dp-xhdpi", 1f, it) }
            val others = listOf(
                arrayOf<Any>("short", "w360dp-h640dp-xhdpi", 1f, SampleScene.Snow),
                arrayOf<Any>("short", "w360dp-h640dp-xhdpi", 1f, SampleScene.Night),
                arrayOf<Any>("wide", "w915dp-h412dp-land-xhdpi", 1f, SampleScene.Market),
                arrayOf<Any>("wideshort", "w640dp-h360dp-land-xhdpi", 1f, SampleScene.Dusk),
                arrayOf<Any>("tall200", "w412dp-h915dp-xhdpi", 2f, SampleScene.Dusk),
                arrayOf<Any>("short200", "w360dp-h640dp-xhdpi", 2f, SampleScene.Snow),
            )
            return tall + others
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h3300dp-xhdpi")
class GalleryShot {
    @get:Rule val compose = createComposeRule()

    @Test fun components() {
        lateinit var state: FinderState
        compose.setContent {
            val scope = androidx.compose.runtime.rememberCoroutineScope()
            state = androidx.compose.runtime.remember { FinderState(scope, {}) }
            DebugTools(state) {}
        }
        compose.onRoot().captureRoboImage("build/shots/gallery.png")
    }
}
