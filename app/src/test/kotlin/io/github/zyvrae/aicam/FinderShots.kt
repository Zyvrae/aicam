package io.github.zyvrae.aicam

import android.hardware.Sensor
import android.hardware.SensorManager
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.zyvrae.aicam.debug.DebugTools
import io.github.zyvrae.aicam.engine.CameraStatus
import io.github.zyvrae.aicam.engine.DeviceCapabilities
import io.github.zyvrae.aicam.engine.LumaGrid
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.SensorEventBuilder
import org.robolectric.shadows.ShadowSensor

/** Every state on each kind of phone, one class per kind so they run side by side. Images land in app/build/shots. */
abstract class FinderShots(private val phone: String, private val qualifiers: String, private val font: Float, private val scene: SampleScene) {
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

    /** What needs a live picture. The stand-in camera shows a drawing, so these are not photos of a real scene. */
    @Test fun live() {
        if (scene !in listOf(SampleScene.Dusk, SampleScene.Snow)) return
        RuntimeEnvironment.setQualifiers(qualifiers)
        RuntimeEnvironment.setFontScale(font)
        val camera = StillCamera(scene)
        lateinit var state: FinderState
        compose.setContent { Finder(scene, camera = camera) { state = it } }
        fun shoot(name: String, set: () -> Unit) {
            compose.runOnIdle(set); compose.waitForIdle(); compose.mainClock.advanceTimeBy(400)
            compose.onRoot().captureRoboImage("build/shots/live-$phone-$name.png")
        }
        listOf(Preset.Idle, Preset.Guiding, Preset.Ready, Preset.Lost, Preset.Night, Preset.Portrait, Preset.Pro, Preset.Recording).forEach {
            shoot("$it".lowercase()) { runBlocking { state.show(it) } }
        }
        shoot("tray") { runBlocking { state.show(Preset.Idle) }; state.tray = true; state.grid = true }
        shoot("focus") {
            state.tray = false
            state.qr = "https://example.com/menu"
            state.focusAt(androidx.compose.ui.geometry.Offset(state.viewSize.width * .4f, state.viewSize.height * .45f), true)
            state.drag(androidx.compose.ui.geometry.Offset(0f, -50f * state.density))
        }
        shoot("firstuse") { state.unfocus(); state.qr = null; state.grid = false; runBlocking { state.show(Preset.FirstUse) } }
        shoot("good") { runBlocking { state.show(Preset.AlreadyGood) } }
        shoot("lastphoto") { runBlocking { state.show(Preset.Idle) }; state.qr = null; state.unfocus(); state.grid = false; state.take(); state.viewing = true }
        shoot("inuse") { state.viewing = false; camera.status = CameraStatus.InUse }
    }

    /** People and what belongs to them. The faces are made up and lie over a drawing: these images only check the layout. */
    @Test fun people() {
        if (scene !in listOf(SampleScene.Dusk, SampleScene.Snow)) return
        RuntimeEnvironment.setQualifiers(qualifiers)
        RuntimeEnvironment.setFontScale(font)
        val camera = StillCamera(scene)
        val store = StillStore()
        lateinit var state: FinderState
        val memory = io.github.zyvrae.aicam.engine.Memory.Short(saveAll = true).apply { autoShutter = true }
        val ears = StillEars()
        compose.setContent { Finder(scene, ears = ears, camera = camera, now = { compose.mainClock.currentTime }, store = store, memory = memory) { state = it } }
        fun save(name: String) = compose.onRoot().captureRoboImage("build/shots/people-$phone-$name.png")
        fun see(ms: Int, vararg f: io.github.zyvrae.aicam.coach.Face) = repeat(ms / 80) {
            compose.runOnIdle { state.shaken(.01f); camera.faceWatcher?.invoke(io.github.zyvrae.aicam.engine.FaceFrame(f.toList(), android.os.SystemClock.elapsedRealtimeNanos() + it, .75f, LumaGrid(48, 64), 33, 384, f.size)) }
            compose.mainClock.advanceTimeBy(80); compose.waitForIdle()
        }
        see(1_000, face(.42f, .4f, .2f), face(.93f, .42f, .19f, id = 2)); save("cut")
        compose.runOnIdle { state.hideFrame() }
        see(3_000)
        see(1_000, face(.4f, .9f, .055f), face(.52f, .9f, .05f, id = 2), face(.62f, .92f, .04f, id = 3)); save("view")
        compose.runOnIdle { state.hideFrame() }
        see(3_000)
        see(1_050, face(.3f, .5f, .055f), face(.42f, .5f, .05f, id = 2)); save("closer")
        see(3_000)
        see(1_050, face(.5f, .37f, .17f)); save("filling")
        see(1_300, face(.5f, .37f, .17f)); save("saved")
        compose.runOnIdle { state.hideFrame() }
        see(3_000)
        see(600, face(.04f, .4f, .3f), face(.96f, .4f, .3f, id = 2)); save("hint")
        see(3_000)
        fun set(name: String, change: () -> Unit) { compose.runOnIdle(change); compose.waitForIdle(); compose.mainClock.advanceTimeBy(400); compose.waitForIdle(); save(name) }
        set("lock") { state.focusAt(androidx.compose.ui.geometry.Offset(state.viewSize.width * .6f, state.viewSize.height * .4f), false) }
        set("trouble") { state.unfocus(); store.full = true; state.take() }
        set("tray") { state.letGo(); state.tray = true }
        set("telling") { state.tray = false; state.openTalk() }
        set("listening") { state.agreeVoice(); ears.words("my mum in front of the temple, warm, show the") }
        set("wish-edit") { ears.end(io.github.zyvrae.aicam.engine.Heard.Said("My mum in front of the temple, warm, show the whole tower")) }
        set("wish") { state.useWish() }
        set("settings") { state.clearWish(); state.settings = true }
        set("gallery") { state.settings = false; store.full = false; state.take() }
        set("gallery") { state.viewing = true }
        compose.onNodeWithContentDescription("Auto 100%").performClick(); set("photo-auto") { }
        compose.onNodeWithContentDescription("Look").performClick(); set("photo-look") { state.heart("Slate"); state.change(state.frames.first(), io.github.zyvrae.aicam.engine.finish.Edit(look = "Pepper")) }
        compose.onNodeWithContentDescription("Grade").performClick(); set("grade") { }
        compose.onNodeWithContentDescription("Grade it for me").performClick(); set("grade-ideas") { }
        compose.onNodeWithContentDescription("Moody").performClick(); set("grade-moody") { }
        compose.onNodeWithContentDescription("Wheels").performScrollTo().performClick(); set("grade-wheels") { }
        compose.onNodeWithContentDescription("Single colours").performScrollTo().performClick(); set("grade-colours") { }
        compose.onNodeWithContentDescription("Brush").performScrollTo().performClick(); set("grade-brush") { }
        compose.onNodeWithContentDescription("Paint on the photo").performTouchInput { down(center); moveBy(androidx.compose.ui.geometry.Offset(30f, 20f)); moveBy(androidx.compose.ui.geometry.Offset(40f, 0f)); up() }; set("grade-painted") { }
        compose.onNodeWithContentDescription("Pepper").performClick(); set("photo-look-2") { }
        compose.onNodeWithContentDescription("More about this photo").performClick(); set("photo-menu") { }
        compose.onNodeWithContentDescription("Why this photo").performClick(); set("photo-why") { }
        fun wait(what: () -> Boolean) = compose.waitUntil(10_000) { compose.mainClock.advanceTimeBy(100); what() }
        fun there(name: String) = wait { compose.onAllNodes(androidx.compose.ui.test.hasContentDescription(name, substring = true)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Photo shape").performClick(); there("As it came"); set("photo-shape") { }
        compose.onNodeWithContentDescription("75% wide").performClick(); wait { !state.busy && store.kept.values.last().note.shape?.chosen == true }; set("photo-shape-chosen") { }
        compose.runOnIdle { state.chooseShape(state.frames.first(), null); state.viewing = false; state.settings = true }; there("As it came")
        compose.onNodeWithContentDescription("As it came", substring = true).performScrollTo(); set("settings-shape") { }
        set("closed") { state.settings = false }
        compose.runOnIdle { state.viewing = false; state.chooseSaveAll(false); state.take() }; compose.waitForIdle(); compose.mainClock.advanceTimeBy(400); set("review") { }
        compose.runOnIdle { state.take() }; compose.waitForIdle(); compose.mainClock.advanceTimeBy(400)
        set("waiting") { state.leaveReview() }
        set("waiting-row") { state.start = null; state.viewing = true }
        set("party-ready") { state.viewing = false; state.choose(Mode.Auto) }
        set("party-people") { state.choose(io.github.zyvrae.aicam.coach.Party.People) }
        set("party-on") { state.choose(io.github.zyvrae.aicam.coach.Party.Fireworks); state.press() }
        set("party-off") { state.stopParty() }
        set("white") { state.viewing = false; state.choose(Mode.Pro); state.dial = io.github.zyvrae.aicam.screen.finder.Dial.White }
        io.github.zyvrae.aicam.screen.finder.Dial.entries.forEach { d -> set("ring-$d".lowercase()) { state.dial = d } }
    }

    /** Level and histogram need sensor and picture data, which this test makes up. */
    @Test fun measuring() {
        if (phone != "tall" || scene != SampleScene.Dusk) return
        RuntimeEnvironment.setQualifiers(qualifiers)
        val sensors = RuntimeEnvironment.getApplication().getSystemService(SensorManager::class.java)
        val gravity = ShadowSensor.newInstance(Sensor.TYPE_GRAVITY)
        shadowOf(sensors).addSensor(gravity)
        val camera = StillCamera(scene)
        lateinit var state: FinderState
        compose.setContent {
            androidx.compose.foundation.layout.Box { Finder(scene, camera = camera) { state = it }; io.github.zyvrae.aicam.debug.DebugOverlay(state) }
        }
        compose.runOnIdle { state.levelOn = true; state.histogram = true }
        compose.waitForIdle()
        fun lean(degrees: Double) {
            val e = SensorEventBuilder.newBuilder().setSensor(gravity)
                .setValues(floatArrayOf((9.8 * Math.sin(Math.toRadians(degrees))).toFloat(), (9.8 * Math.cos(Math.toRadians(degrees))).toFloat(), 0f)).build()
            compose.runOnIdle { shadowOf(sensors).sendSensorEventToListeners(e) }
            compose.waitForIdle()
        }
        compose.runOnIdle {
            camera.watcher!!(LumaGrid(96, 128).apply { for (i in cells.indices) cells[i] = (128 + 90 * Math.sin(i / 700.0) * Math.cos(i / 90.0)).toInt().toByte() })
        }
        lean(7.0)
        compose.onRoot().captureRoboImage("build/shots/measure-$phone-tilted.png")
        lean(.3)
        compose.runOnIdle { state.overlay = true }
        compose.mainClock.advanceTimeBy(100)
        compose.onRoot().captureRoboImage("build/shots/measure-$phone-level.png")
    }

    /** The two shapes whose controls lie on the picture. */
    @Test fun whole() {
        if (scene !in listOf(SampleScene.Dusk, SampleScene.Snow)) return
        RuntimeEnvironment.setQualifiers(qualifiers)
        RuntimeEnvironment.setFontScale(font)
        val camera = StillCamera(scene)
        lateinit var state: FinderState
        val memory = io.github.zyvrae.aicam.engine.Memory.Short()
        compose.setContent { Finder(scene, camera = camera, now = { compose.mainClock.currentTime }, memory = memory) { state = it } }
        fun shoot(name: String, set: () -> Unit) {
            compose.runOnIdle(set); compose.waitForIdle(); compose.mainClock.advanceTimeBy(500); compose.waitForIdle()
            compose.onRoot().captureRoboImage("build/shots/whole-$phone-${scene.name}-$name.png".lowercase())
        }
        for (r in listOf(Ratio.Full, Ratio.Tall)) {
            listOf(Preset.Idle, Preset.Guiding, Preset.Ready, Preset.Pro).forEach { shoot("${r.name}-$it") { state.ratio = r; runBlocking { state.show(it) } } }
            shoot("${r.name}-tray") { runBlocking { state.show(Preset.Idle) }; state.tray = true }
            shoot("${r.name}-review") { state.tray = false; state.take() }
            compose.runOnIdle { state.leaveReview() }
        }
    }

    @Test fun refused() {
        if (scene != SampleScene.Dusk && scene != SampleScene.Snow) return
        RuntimeEnvironment.setQualifiers(qualifiers)
        RuntimeEnvironment.setFontScale(font)
        compose.setContent { Finder(scene, onTurnOn = {}) { } }
        compose.onRoot().captureRoboImage("build/shots/refused-$phone-${scene.name}.png".lowercase())
    }
}

private const val Tall = "w412dp-h915dp-xhdpi"
private const val Short = "w360dp-h640dp-xhdpi"

@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class TallShots(phone: String, qualifiers: String, font: Float, scene: SampleScene) : FinderShots(phone, qualifiers, font, scene) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0} {3}")
        fun all(): List<Array<Any>> = SampleScene.entries.map { arrayOf("tall", Tall, 1f, it) }
    }
}

@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class ShortShots(phone: String, qualifiers: String, font: Float, scene: SampleScene) : FinderShots(phone, qualifiers, font, scene) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0} {3}")
        fun all(): List<Array<Any>> = listOf(SampleScene.Snow, SampleScene.Night).map { arrayOf("short", Short, 1f, it) }
    }
}

@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class WideShots(phone: String, qualifiers: String, font: Float, scene: SampleScene) : FinderShots(phone, qualifiers, font, scene) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0} {3}")
        fun all(): List<Array<Any>> = listOf(
            arrayOf("wide", "w915dp-h412dp-land-xhdpi", 1f, SampleScene.Snow),
            arrayOf("wideshort", "w640dp-h360dp-land-xhdpi", 1f, SampleScene.Dusk),
        )
    }
}

@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class LargeTextShots(phone: String, qualifiers: String, font: Float, scene: SampleScene) : FinderShots(phone, qualifiers, font, scene) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0} {3}")
        fun all(): List<Array<Any>> = listOf(
            arrayOf("tall200", Tall, 2f, SampleScene.Dusk),
            arrayOf("short200", Short, 2f, SampleScene.Snow),
        )
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h3250dp-xhdpi")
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
