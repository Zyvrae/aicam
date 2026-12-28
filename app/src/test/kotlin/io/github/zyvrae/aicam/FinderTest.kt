package io.github.zyvrae.aicam

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.onRoot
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
import io.github.zyvrae.aicam.engine.Held
import io.github.zyvrae.aicam.engine.Memory
import io.github.zyvrae.aicam.engine.Saved
import io.github.zyvrae.aicam.engine.live.readReply
import io.github.zyvrae.aicam.screen.finder.Kept
import io.github.zyvrae.aicam.engine.fake.CoachScript
import io.github.zyvrae.aicam.screen.finder.Dial
import io.github.zyvrae.aicam.screen.finder.FinderState
import io.github.zyvrae.aicam.screen.finder.Mode
import io.github.zyvrae.aicam.screen.finder.Preset
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import io.github.zyvrae.aicam.engine.FaceEngine
import io.github.zyvrae.aicam.engine.FaceFrame
import io.github.zyvrae.aicam.engine.Film
import io.github.zyvrae.aicam.coach.Face
import io.github.zyvrae.aicam.engine.LumaGrid
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.json.JSONObject
import java.io.File
import java.time.ZonedDateTime
import kotlin.math.abs
import kotlinx.coroutines.delay

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi")
class FinderTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var state: FinderState

    private fun open(engine: CoachEngine? = null, camera: StillCamera? = null, store: StillStore? = StillStore(), memory: Memory = Memory.Short(saveAll = true), onTurnOn: (() -> Unit)? = null, ears: StillEars? = null) {
        compose.setContent { Finder(engine = engine, camera = camera, now = { compose.mainClock.currentTime }, onTurnOn = onTurnOn, store = store, memory = memory, ears = ears) { state = it } }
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

    @Test fun `the app may only use the internet for the coach, and asks for nothing it does not need`() {
        val context: Context = RuntimeEnvironment.getApplication()
        val asked = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty()
        assertEquals(
            setOf(Manifest.permission.CAMERA, Manifest.permission.VIBRATE, Manifest.permission.INTERNET, Manifest.permission.RECORD_AUDIO),
            asked.filter { it.startsWith("android.permission.") && it != Manifest.permission.WRITE_EXTERNAL_STORAGE }.toSet(),
        )
        val address = java.net.URI(BuildConfig.COACH_ADDRESS)
        assertEquals("https", address.scheme)
        val rules = context.resources.getXml(R.xml.network)
        val hosts = mutableListOf<String>()
        while (rules.next() != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
            if (rules.eventType != org.xmlpull.v1.XmlPullParser.START_TAG) continue
            if (rules.name.endsWith("-config") && rules.name != "network-security-config") assertFalse(rules.getAttributeBooleanValue(null, "cleartextTrafficPermitted", true))
            if (rules.name == "domain") { rules.next(); hosts += rules.text }
        }
        assertEquals("only our Worker is trusted", listOf(address.host), hosts)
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
        assertEquals("no more than a good photo allows", 1.5f, state.zoom.value, .02f)
        turn(200f, 0f)
        pass(100)
        assertEquals(CoachPhase.Guiding, state.coach.phase)
        pass(1000)
        assertEquals(1f, state.zoom.value * state.coachZoom.value, .01f)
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
        compose.runOnIdle { state.gap() }.let { turn(-it.x * .9f, 0f) }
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
        assertEquals("the coach looks at the whole view again", 1f, state.zoom.value * state.coachZoom.value, .05f)
        compose.mainClock.autoAdvance = true
        // Nobody moved, so the new answer is already lined up.
        until(CoachPhase.Ready)
    }

    @Test fun `the coach sees the current frame, live or not`() {
        val seen = mutableListOf<CoachFrame>()
        open(engine = { seen += it; CoachResult.NothingFound() }, camera = StillCamera())
        tap("Find the shot"); found()
        assertTrue(seen.single().live)
        val shape = seen.single().picture.let { it.width.toFloat() / it.height }
        assertEquals("cropped to what the user sees", state.viewSize.width / state.viewSize.height, shape, .01f)
    }

    private fun nothing(wait: Long, answer: CoachResult) {
        var asked = 0
        open(engine = { asked++; delay(wait); answer }, camera = StillCamera())
        tap("Find the shot"); found()
        val first = state.coach.ideas
        assertTrue(first.isNotEmpty() && first.all { it.own })
        pass(5_000)
        assertEquals("the AI has answered", 1, asked); assertFalse(state.improving)
        assertEquals("and the phone's framing is still there", first, state.coach.ideas); assertTrue(state.coach.phase.tracking)
    }
    @Test fun `nothing found leaves the phone's own framing`() = nothing(0, CoachResult.NothingFound())
    @Test fun `nothing found after three seconds leaves it too`() = nothing(2_999, CoachResult.NothingFound("Turn on a light"))
    @Test fun `so does an empty answer`() = nothing(500, CoachResult.Found(emptyList()))

    @Test fun `every answer is shown, the camera stays usable, and messages leave by themselves`() {
        open()
        val words = mapOf(
            CoachScript.NothingFound to "No clear shot here", CoachScript.Offline to "No connection",
            CoachScript.LimitReached to "No scans left today", CoachScript.Failed to "No picture to look at",
            CoachScript.TimedOut to "That took too long", CoachScript.SlowDown to "Too many scans", CoachScript.SwitchedOff to "Scanning is switched off",
        )
        words.forEach { (script, text) ->
            compose.runOnIdle { state.scripted.script = script }
            tap("Find the shot")
            until(CoachPhase.valueOf(script.name))
            says(text)
            pass(7500)
            assertEquals(CoachPhase.Idle, state.coach.phase)
        }
    }

    @Test fun `no answer in time is said`() {
        open()
        compose.runOnIdle { state.scripted.script = CoachScript.NoAnswer }
        compose.mainClock.autoAdvance = false
        compose.onNodeWithContentDescription("Find the shot").performClick()
        compose.mainClock.advanceTimeBy(CoachTimeoutMs - 500)
        assertEquals(CoachPhase.Scanning, state.coach.phase)
        compose.mainClock.advanceTimeBy(1500)
        assertEquals(CoachPhase.TimedOut, state.coach.phase)
    }

    /** Lets real threads and the pretend clock go on until the phone has an answer. Gives how much of the pretend clock that took. */
    private fun found(): Long {
        val start = compose.mainClock.currentTime
        compose.waitUntil(10_000) { if (state.coach.phase == CoachPhase.Scanning) Thread.sleep(2); compose.mainClock.advanceTimeBy(16); state.coach.phase.tracking }
        compose.waitForIdle()
        return compose.mainClock.currentTime - start
    }

    /** Whatever the AI does, the phone's own framing is there within a second and stays. */
    @Test fun `finding a shot never ends in an error`() {
        var answer: suspend () -> CoachResult = { CoachResult.Offline }
        val camera = StillCamera()
        open(engine = { answer() }, camera = camera)
        val all = listOf<Pair<String, suspend () -> CoachResult>>(
            "offline" to { CoachResult.Offline }, "failed" to { CoachResult.Failed }, "slow down" to { CoachResult.SlowDown }, "off" to { CoachResult.SwitchedOff },
            "throws" to { error("broken") }, "too slow" to { kotlinx.coroutines.awaitCancellation() },
        )
        for ((name, a) in all) {
            answer = a
            compose.runOnIdle { state.cancelCoach() }; pass(400)
            compose.mainClock.autoAdvance = false
            compose.onNodeWithContentDescription("Find the shot").performClick()
            val took = found()
            assertTrue("$name after $took ms", took <= 1_000)
            compose.mainClock.autoAdvance = true
            pass(CoachTimeoutMs + 500)
            assertTrue("$name ends in ${state.coach.phase}", state.coach.phase.tracking && state.coach.ideas.isNotEmpty())
            assertFalse(state.improving); assertNull("$name says ${state.said}", state.said)
            assertNull("the phone never says what it cannot know", state.coach.target!!.subject)
        }
        answer = { CoachResult.LimitReached("tomorrow at 9:00") }
        compose.runOnIdle { state.cancelCoach() }; pass(400)
        tap("Find the shot"); found(); pass(400)
        assertEquals("only a real limit is said", "No AI scans left. Try again tomorrow at 9:00", state.said)
        assertTrue(state.coach.phase.tracking)
        answer = { CoachResult.NothingFound("Turn on a light") }
        compose.runOnIdle { state.cancelCoach() }; pass(6_000)
        tap("Find the shot"); found(); pass(9_000)
        assertTrue(state.coach.phase.tracking); assertNull(state.said)
    }

    @Test fun `the AI's answer takes the place of the phone's own when it comes in time, but not after the photo`() {
        val better = CoachTarget(.32f, .4f, 1.4f, "Red awning", "Move closer", reason = "It glows")
        var answer = kotlinx.coroutines.CompletableDeferred<Unit>()
        open(engine = { answer.await(); CoachResult.Found(listOf(better)) }, camera = StillCamera())
        tap("Find the shot"); found()
        assertNull(state.coach.target!!.subject); assertTrue(state.improving)
        answer.complete(Unit); pass(1_500)
        assertEquals("Red awning", state.coach.target!!.subject); assertFalse(state.improving)
        assertTrue(state.coach.phase.tracking)
        compose.runOnIdle { state.cancelCoach() }; turn(700f, 0f); pass(400); answer = kotlinx.coroutines.CompletableDeferred()
        tap("Find the shot"); found(); tap(shutterName()); pass(500); answer.complete(Unit); pass(1_500)
        assertEquals("the photo is taken, nothing comes up any more", CoachPhase.Idle, state.coach.phase)
    }

    // ---- Deleting ----

    @Test fun `a photo is gone at once, even while it is being finished, and does not come back`() {
        val camera = StillCamera(); val store = StillStore().apply { gate = kotlinx.coroutines.CompletableDeferred() }
        open(camera = camera, store = store, memory = Memory.Short())
        compose.runOnIdle { state.take() }; pass(1_500)
        assertEquals("being finished", listOf("1"), store.finished)
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { state.delete(state.items.single()); assertTrue("in the very same moment", state.items.isEmpty()); assertNull(state.review); assertNull(state.shot) }
        compose.mainClock.autoAdvance = true
        store.gate!!.complete(Unit); pass(1_500)
        assertTrue(state.items.isEmpty()); assertTrue(store.kept.isEmpty() || state.frames.isEmpty()); assertTrue("never saved after all", store.photos.isEmpty())
        compose.runOnIdle { runBlocking { state.recall() } }
        assertTrue(state.items.isEmpty())
    }

    @Test fun `if the phone will not delete a saved photo, it comes back and that is said`() {
        val store = StillStore().apply { holdsOn = true }
        open(camera = StillCamera(), store = store)
        tap("Take photo"); pass(1_500)
        assertEquals(1, store.photos.size)
        compose.runOnIdle { state.delete(state.items.single()) }; pass(300)
        assertEquals(1, state.items.size); assertEquals("The phone would not delete it", state.said)
    }

    // ---- Within a second ----

    @Test fun `everything is taken within a second of the press, with fewer photos on a slow phone`() {
        val camera = StillCamera().apply { takes = 120 }; val store = StillStore()
        open(camera = camera, store = store)
        for ((takes, some) in listOf(120L to 3..3, 400L to 2..2, 900L to 1..1)) {
            camera.takes = takes; camera.shots = 0
            compose.runOnIdle { state.take() }; pass(3_000)
            assertTrue("$takes ms each: ${camera.shots}", camera.shots in some)
        }
    }

    @Test fun `in little light up to eight photos, two and a half seconds at most, and hold still until the last one`() {
        val camera = StillCamera().apply { dim = true }; val store = StillStore()
        open(camera = camera, store = store, memory = Memory.Short(saveAll = false))
        for ((takes, some) in listOf(200L to 8..8, 460L to 5..5, 900L to 2..2)) {
            camera.takes = takes; camera.shots = 0
            compose.runOnIdle { state.take() }; pass(700)
            says("Hold still"); assertNull("the big picture would hide it", state.review)
            pass(2_400)
            assertTrue("$takes ms each: ${camera.shots}", camera.shots in some)
            compose.waitUntil(20_000) { compose.mainClock.advanceTimeBy(50); state.review != null }
            assertNull(state.said); assertTrue(store.kept.values.last().note.dark)
            compose.runOnIdle { state.leaveReview() }; pass(300)
        }
        // The phone's light is on: nothing special.
        compose.runOnIdle { state.torch = true }; camera.takes = 200; camera.shots = 0
        compose.runOnIdle { state.take() }; pass(3_000); assertEquals(3, camera.shots)
    }

    @Test fun `no Look is put on by itself, and only gently if that was asked for`() {
        val better = CoachTarget(.5f, .5f, 1f, "Courtyard", null, good = true, scene = "Building", mood = "Warm")
        val store = StillStore()
        open(engine = { CoachResult.Found(listOf(better)) }, camera = StillCamera(), store = store, memory = Memory.Short())
        tap("Find the shot"); improved()
        compose.runOnIdle { state.take() }; pass(1_500)
        assertNull(store.kept.values.single().edit.look); assertEquals("but it helps to suggest some", "Building", store.kept.values.single().note.scene)
        compose.runOnIdle { state.leaveReview(); state.chooseAutoLook(true); state.take() }; pass(1_500)
        val edit = store.kept.values.last().edit
        assertEquals("Brass", edit.look); assertTrue(edit.strength <= .35f)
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
        says("Focus and brightness locked")
        compose.runOnIdle { state.unfocus(); camera.holds = Held(focus = true); state.focusAt(Offset(200f, 300f), lock = true); state.drag(Offset(0f, -60f * state.density)) }
        says("Focus locked")
        compose.runOnIdle { camera.holds = Held(); state.focusAt(Offset(200f, 300f), lock = true); state.drag(Offset(0f, -60f * state.density)) }
        compose.onNodeWithText("locked", substring = true, useUnmergedTree = true).assertDoesNotExist()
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
        assertEquals(listOf(Mode.Photo, Mode.Auto, Mode.Video), state.modes)
        listOf("Switch camera", "Turn the light on", "Look, none").forEach { compose.onNodeWithContentDescription(it).assertDoesNotExist() }
        compose.runOnIdle { state.use(DeviceCapabilities.Everything) }
        compose.waitForIdle()
        assertEquals(Mode.entries.toList(), state.modes)
    }

    @Test fun `auto photos of fireworks takes bursts, keeps the best and cleans nothing`() {
        val w = 300; val h = 400
        fun sky(size: Int) = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888).apply {
            eraseColor(0xFF080808.toInt())
            val c = android.graphics.Canvas(this); val p = android.graphics.Paint().apply { color = 0xFFFF6030.toInt(); strokeWidth = 2f }
            for (k in 0 until 40) { val a = k * 6.283 / 40; c.drawLine(150f, 160f, 150 + (Math.cos(a) * size).toFloat(), 160 + (Math.sin(a) * size).toFloat(), p) }
        }
        val camera = StillCamera(own = sky(130)); camera.dim = true; val store = StillStore()
        open(camera = camera, store = store)
        compose.runOnIdle { state.choose(Mode.Auto) }; compose.waitForIdle()
        assertEquals("until it starts the user can see to aim", null, camera.lastManual.iso)
        compose.onNodeWithContentDescription("Start Auto photos").performClick(); compose.waitForIdle()
        assertTrue(state.partyOn); assertEquals("low ISO, one shutter, far focus", Triple(200, 1_000_000_000L / 30, 0f), camera.lastManual.let { Triple(it.iso, it.shutterNs, it.focus) })
        compose.onNodeWithContentDescription("Stop Auto photos").assertExists()
        fun light(v: Int) { compose.runOnIdle { camera.watcher!!(io.github.zyvrae.aicam.engine.LumaGrid(48, 64).apply { for (i in cells.indices) cells[i] = (if (i % 6 == 0) v else 8).toByte() }) }; compose.mainClock.advanceTimeBy(80); compose.waitForIdle() }
        fun until(what: () -> Boolean) = compose.waitUntil(10_000) { compose.mainClock.advanceTimeBy(50); what() }
        compose.mainClock.advanceTimeBy(1_000)
        repeat(20) { light(8) }
        assertEquals("nothing happens in a dark sky", 0, camera.shots)
        light(120); light(220)
        until { state.picked == 1 }
        assertEquals("three in a row", 3, camera.shots); assertEquals("one of them stays", 1, store.kept.size)
        val f = store.kept.values.single()
        assertTrue(f.note.byItself && f.note.sparks && !f.note.dark && store.beside.isEmpty())
        assertEquals("nothing is saved unasked", 0, store.photos.size)
        compose.onNodeWithContentDescription("Stop Auto photos").performClick()
        until { state.said != null }
        assertEquals("1 photo waits in your photos", state.said); assertEquals(null, camera.watcher); assertEquals("the camera decides again", null, camera.lastManual.iso)
        assertEquals("never merged or cleaned", emptyList<String>(), store.finished)
    }

    @Test fun `grade it for me asks once, falls back to the phone, and every step can be undone`() {
        var asked = 0
        val engine = object : CoachEngine {
            override suspend fun find(frame: io.github.zyvrae.aicam.engine.CoachFrame) = io.github.zyvrae.aicam.coach.CoachResult.Failed
            override suspend fun grade(picture: android.graphics.Bitmap, people: Boolean, privateOnly: Boolean): List<io.github.zyvrae.aicam.engine.finish.Suggestion>? { asked++; assertTrue("private, and not known means people", privateOnly && people); return null }
        }
        val store = StillStore(); open(engine = engine, camera = StillCamera(), store = store, memory = Memory.Short(saveAll = true).apply { told = false }); compose.runOnIdle { state.scripting = false }
        tap("Take photo"); compose.waitUntil(5_000) { compose.mainClock.advanceTimeBy(50); state.frames.isNotEmpty() }
        compose.runOnIdle { state.leaveReview(); state.viewing = true }; compose.waitForIdle()
        tap("Grade"); assertEquals("opening it sends nothing", 0, asked)
        tap("Grade it for me"); assertEquals("not before the user knows", 0, asked)
        tap("Send it"); compose.waitUntil(5_000) { compose.mainClock.advanceTimeBy(50); state.graded != null }
        assertEquals("one tap, one question", 1, asked); says("No answer from the AI. This phone suggests these.")
        fun edit() = state.frames.first().edit
        tap("Golden"); assertTrue(edit().grade != null); tap("Clear"); val clear = edit().grade
        tap("Undo"); assertTrue(edit().grade != null && edit().grade != clear); tap("Undo"); assertEquals(null, edit().grade)
        tap("Golden"); tap("Save as my Look"); pass(100); assertTrue("My Look" in state.ownLooks)
        tap("Reset"); assertEquals(null, edit().grade)
    }

    @Test fun `leaving the app ends auto photos`() {
        open(camera = StillCamera()); compose.runOnIdle { state.choose(Mode.Auto) }; compose.runOnIdle { state.press() }; compose.waitForIdle()
        assertTrue(state.partyOn); compose.runOnIdle { state.away() }; assertEquals(false, state.partyOn)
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

    @Test fun `the last photo is the saved one, and can be deleted`() {
        val store = StillStore()
        open(camera = StillCamera(), store = store)
        compose.onNodeWithContentDescription("Open the last photo").assertDoesNotExist()
        tap("Take photo")
        pass(600)
        assertEquals(1, store.photos.size)
        assertEquals(Kept.Saved, state.shot?.kept)
        tap("Take photo")
        pass(600)
        tap("Open the last photo")
        compose.onNodeWithContentDescription("Share").assertExists()
        tap("Delete")
        says("Delete this photo from your phone?")
        tap("Keep")
        assertEquals(2, store.photos.size)
        tap("Delete"); tap("Delete")
        assertEquals("the one before is next", store.photos.keys.single(), state.shot?.saved)
        assertTrue("still in the gallery", state.viewing)
        tap("Back to the camera")
        assertFalse(state.viewing)
    }

    @Test fun `the user decides what is saved, and nothing is lost on the way`() {
        val store = StillStore(); val camera = StillCamera()
        open(camera = camera, store = store, memory = Memory.Short())
        tap("Take photo"); pass(700)
        assertNotNull("shown finished", state.review)
        assertTrue("nothing saved without a yes", store.photos.isEmpty())
        tap("Save"); pass(300)
        assertEquals(1, store.photos.size); assertNull(state.review)
        // Pressing the shutter keeps the one before.
        tap("Take photo"); pass(700)
        tap("Take photo"); pass(700)
        assertEquals(2, state.waiting.size); assertEquals("three laid over each other for each", 9, camera.shots)
        tap("Later")
        assertNull(state.review); assertEquals(2, state.waiting.size)
        tap("Open the last photo")
        says("Not saved yet")
        tap("Save"); pass(300)
        assertEquals(1, state.waiting.size); assertEquals(2, store.photos.size)
        tap("Back to the camera")
        tap("Take photo"); pass(700)
        tap("Delete"); says("Delete it for good?"); tap("Delete"); pass(300)
        assertNull(state.review); assertEquals(1, state.waiting.size); assertEquals(1, state.waiting.size)
        assertEquals("the copies in the gallery stay", 2, store.photos.size)
    }

    @Test fun `photos that take themselves wait, without a card`() {
        val camera = StillCamera(); val store = StillStore()
        people(camera, store, memory = Memory.Short().apply { autoShutter = true })
        see(camera, 2_600) { listOf(face(.5f, .36f, .17f)) }
        assertEquals(1, state.waiting.size)
        assertNull(state.review); assertTrue(store.photos.isEmpty())
        // Another start of the app finds it again.
        compose.runOnIdle { runBlocking { state.recall() } }
        assertEquals(1, state.waiting.size)
    }

    @Test fun `why this photo tells only what really happened`() {
        val store = StillStore()
        open(camera = StillCamera(), store = store)
        tap("Take photo"); pass(700)
        tap("Open the last photo"); tap("More about this photo"); tap("Why this photo")
        says("Taken by"); says("Full size"); says("Contrast"); says("12%")
        compose.onNodeWithText("Reason", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText("Score", useUnmergedTree = true).assertDoesNotExist()
        tap("Close"); tap("Delete"); tap("Delete"); pass(200)
        assertTrue("its notes go with it", store.kept.isEmpty())
        val all = io.github.zyvrae.aicam.screen.gallery.why(
            io.github.zyvrae.aicam.engine.Frame("1", io.github.zyvrae.aicam.engine.finish.Edit(), io.github.zyvrae.aicam.engine.Note(
                service = "groq", idea = "Red cabin", reason = "The path leads to it", score = 86, parts = listOf("Level" to 90), wish = "warm", zoom = 1.4f, lens = "main lens", outOf = 4)),
        ).toMap()
        assertEquals("Groq", all["Framed by"]); assertEquals("The path leads to it", all["Reason"]); assertEquals("86 of 100", all["Score"])
        assertEquals("warm", all["You asked for"]); assertEquals("1.4x, main lens", all["Zoom"]); assertEquals("4 photos in a row", all["Chosen from"])
        assertFalse("no size before it is known", "Size" in all)
    }

    @Test fun `a sample is never saved, and says so`() {
        val store = StillStore()
        open(store = store)
        tap("Take photo")
        pass(600)
        tap("Open the last photo")
        says("A sample, not saved")
        compose.onNodeWithContentDescription("Share").assertDoesNotExist()
        assertTrue(store.photos.isEmpty())
    }

    @Test fun `a photo that cannot be saved is said`() {
        val store = StillStore().apply { full = true }
        val camera = StillCamera()
        open(camera = camera, store = store)
        tap("Take photo")
        says("Photo not saved. The phone is full. Make some room first")
        assertEquals(Kept.Failed, state.shot?.kept)
        pass(20_000)
        assertNotNull("stays until answered", state.trouble)
        store.full = false
        tap("Try again")
        assertEquals("the very same photo, not a new one", 3, camera.shots)
        assertEquals(1, store.photos.size)
        assertEquals(Kept.Saved, state.shot?.kept)
        assertNull(state.trouble)
        camera.broken = true
        tap("Take photo")
        says("Photo not saved. The camera gave no picture")
        camera.broken = false
        tap("Try again")
        assertEquals(2, store.photos.size)
    }

    // ---- People ----

    private var clock = 0L
    /** Shows these faces to the app for [ms], twelve times a second, with the phone turning at [speed]. */
    private fun see(camera: StillCamera, ms: Long, speed: Float = .01f, grid: LumaGrid = LumaGrid(48, 64), faces: () -> List<Face>) {
        var t = 0L
        while (t < ms) {
            compose.runOnIdle {
                state.shaken(speed)
                camera.faceWatcher?.invoke(FaceFrame(faces(), android.os.SystemClock.elapsedRealtimeNanos() + ++clock, .75f, grid))
            }
            pass(80); t += 80
        }
    }

    private class Chooser(val people: List<Face> = emptyList()) : FaceEngine {
        override suspend fun find(picture: android.graphics.Bitmap, least: Float) = people
    }

    private fun people(camera: StillCamera, store: StillStore = StillStore(), memory: Memory = Memory.Short(saveAll = true).apply { autoShutter = true }, engine: CoachEngine? = null, chooser: Chooser = Chooser()) {
        compose.setContent { Finder(engine = engine, camera = camera, now = { compose.mainClock.currentTime }, store = store, memory = memory, faces = chooser) { state = it } }
        compose.waitForIdle()
    }

    @Test fun `someone who stands well is photographed without a touch`() {
        val camera = StillCamera(); val store = StillStore(); 
        people(camera, store)
        see(camera, 700) { listOf(face(.5f, .36f, .17f)) }
        assertEquals("nothing to improve, so no frame", CoachPhase.Idle, state.coach.phase)
        assertTrue(state.autoArmed)
        assertEquals("not yet", 0, camera.shots)
        see(camera, 1_600) { listOf(face(.5f, .36f, .17f)) }
        assertTrue("a burst of 3 to 5, was ${camera.shots}", camera.shots in 3..5)
        assertEquals("one photo, the others beside it", 1, store.photos.size)
        see(camera, 6_000) { listOf(face(.5f, .36f, .17f)) }
        assertEquals("once is enough for one view", 1, store.photos.size)
        see(camera, 5_000) { listOf(face(.5f, .36f, .17f), face(.2f, .4f, .16f, id = 2)) }
        assertEquals("someone joined: a new photo", 2, store.photos.size)
    }

    @Test fun `the auto button is off at first, says what it does, and remembers`() {
        val memory = Memory.Short(saveAll = true); val camera = StillCamera()
        people(camera, memory = memory)
        see(camera, 6_000) { listOf(face(.5f, .36f, .17f)) }
        assertEquals("off until asked", 0, camera.shots)
        tap("Auto shutter, off")
        says("Takes the photo when it looks good")
        assertTrue(memory.autoShutter)
        assertEquals("a press of the shutter is one photo at its best, also with Auto on", "Full size", camera.way)
        see(camera, 4_000) { listOf(face(.5f, .36f, .17f)) }
        assertTrue(camera.shots >= 3)
        tap("Auto shutter, on")
        assertFalse(memory.autoShutter)
    }

    @Test fun `it says the one thing that is missing, and good shot only when it is`() {
        val camera = StillCamera(); val store = StillStore()
        people(camera, store)
        see(camera, 5_000) { listOf(face(.5f, .36f, .17f, light = 30f)) }
        assertEquals(io.github.zyvrae.aicam.coach.Part.Light, state.missing)
        compose.onNodeWithText("Good shot, hold still", useUnmergedTree = true).assertDoesNotExist()
        assertEquals(0, camera.shots)
        see(camera, 900) { listOf(face(.5f, .36f, .17f, light = 140f)) }
        says("Good shot, hold still")
        see(camera, 1_500) { listOf(face(.5f, .36f, .17f, light = 140f)) }
        val note = store.kept.values.single().note
        assertTrue("$note", note.byItself && note.score!! >= 80 && note.parts.any { it.first == "Light on the face" })
        assertNull("no service was asked", note.service)
    }

    @Test fun `movement, a tap and the switch all stop it`() {
        val camera = StillCamera()
        people(camera)
        see(camera, 4_000, speed = .4f) { listOf(face(.5f, .36f, .17f)) }
        assertEquals(0, camera.shots)
        see(camera, 1_700) { listOf(face(.5f, .36f, .17f)) }
        assertTrue(state.filling)
        compose.runOnIdle { state.focusAt(Offset(state.viewSize.width * .1f, state.viewSize.height * .9f), false) }
        see(camera, 1_500) { listOf(face(.5f, .36f, .17f)) }
        assertEquals("the tap cancelled it", 0, camera.shots)
        compose.runOnIdle { state.unfocus(); state.chooseAutoShutter(false) }
        see(camera, 12_000) { listOf(face(.5f, .36f, .17f)) }
        assertEquals(0, camera.shots)
        assertFalse(state.autoArmed)
    }

    @Test fun `a better frame appears by itself, leads there, and goes with them`() {
        val camera = StillCamera()
        people(camera)
        // They are far to the right. Turning the phone brings them in.
        fun x() = 1.02f - state.pan.x / (state.viewSize.width / state.scale())
        see(camera, 300) { listOf(face(x(), .4f, .2f)) }
        assertFalse("not in a hurry", state.coach.active)
        see(camera, 700) { listOf(face(x(), .4f, .2f)) }
        assertEquals(CoachPhase.Guiding, state.coach.phase)
        assertTrue(state.coach.local)
        assertEquals("Move right", state.direction)
        assertEquals("The face is cut off", state.coach.target?.subject)
        var turns = 0
        while (!state.coach.phase.merged && turns++ < 200) {
            compose.runOnIdle { state.turned(if (state.gap().x > 0) -.012f else .012f, 0f) }
            see(camera, 80) { listOf(face(x(), .4f, .2f)) }
        }
        assertTrue("merged after $turns turns, x ${x()}", state.coach.phase.merged)
        assertTrue("all of the face is in", x() < .9f)
        see(camera, 2_000) { emptyList() }
        see(camera, 2_000) { emptyList() }
        assertFalse("nobody there any more", state.coach.active)
    }

    @Test fun `a family that stands well can still have a closer photo`() {
        val camera = StillCamera()
        people(camera)
        val family = listOf(face(.3f, .5f, .055f), face(.42f, .5f, .05f, id = 2))
        see(camera, 700, speed = .5f) { family }
        assertEquals("the view as it is needs no frame", CoachPhase.Idle, state.coach.phase)
        tap("Closer")
        assertEquals("Closer", state.coach.target?.subject)
        assertTrue(state.crop().width < state.viewSize.width / state.scale())
        see(camera, 500, speed = .5f) { family }
        assertEquals("stays the chosen idea", "Closer", state.coach.target?.subject)
        compose.onNodeWithContentDescription("Find the shot").assertExists()
    }

    @Test fun `hiding the frame keeps it away until something changes`() {
        val camera = StillCamera()
        people(camera)
        see(camera, 1_000) { listOf(face(.95f, .4f, .2f)) }
        assertTrue(state.coach.local)
        tap("Hide the frame")
        see(camera, 4_000) { listOf(face(.95f, .4f, .2f)) }
        assertFalse(state.coach.active)
        assertNull(state.hint)
        see(camera, 3_000) { listOf(face(.05f, .4f, .2f)) }
        assertTrue(state.coach.local)
    }

    @Test fun `focus and brightness follow the faces, and a tap wins`() {
        val camera = StillCamera()
        people(camera)
        val bright = LumaGrid(48, 64).apply { cells.fill(200.toByte()) }
        see(camera, 4_000, speed = .5f, grid = bright) { listOf(face(.5f, .36f, .17f, light = 30f)) }
        assertTrue(camera.followed.single().contains(Offset(.5f, .36f)))
        assertTrue("against the light", camera.lastExposure > 3)
        compose.runOnIdle { state.focusAt(Offset(state.viewSize.width * .5f, state.viewSize.height * .36f), false) }
        pass(100)
        assertEquals(0, camera.lastExposure)
        tap("Hold focus and brightness")
        assertTrue(state.focus!!.locked); assertEquals(true, camera.lastFocus?.second)
        pass(20_000)
        assertTrue(state.focus!!.locked)
        tap("Let go of focus and brightness")
        assertNull(state.focus); assertNull(camera.lastFocus)
    }

    @Test fun `a scan carries the faces, and people without any scans left are framed on the phone`() {
        val camera = StillCamera()
        val asked = ArrayList<CoachFrame>()
        val engine = object : CoachEngine { override suspend fun find(frame: CoachFrame): CoachResult { asked += frame; return CoachResult.LimitReached("tomorrow") } }
        val someone = listOf(face(.95f, .4f, .2f))
        people(camera, engine = engine, chooser = Chooser(people = listOf(face(.5f, .4f, .2f), face(.2f, .4f, .1f).copy(score = .5f))))
        see(camera, 1_000) { someone }
        tap("Hide the frame")
        // The camera goes on while the picture is compared on another thread, so the clock may not run ahead of it.
        compose.mainClock.autoAdvance = false
        compose.onNodeWithContentDescription("Find the shot").performClick()
        see(camera, 300) { someone }
        for (n in 1..40) { if (state.said != null && state.coach.phase.tracking) break; Thread.sleep(25); see(camera, 80) { someone } }
        assertEquals("only faces it is sure of", 1, asked.single().faces.size)
        assertTrue(asked.single().people); assertTrue(asked.single().privateOnly)
        assertTrue(state.coach.phase.tracking)
        assertEquals("No AI scans left. Try again tomorrow", state.said)
    }

    @Test fun `a tapped thing is the subject of the next scan`() {
        val camera = StillCamera()
        val asked = ArrayList<CoachFrame>()
        val engine = object : CoachEngine { override suspend fun find(frame: CoachFrame): CoachResult { asked += frame; return CoachResult.Failed } }
        people(camera, engine = engine)
        compose.runOnIdle { state.focusAt(Offset(state.viewSize.width * .25f, state.viewSize.height * .75f), false) }
        tap("Find the shot")
        pass(500)
        assertEquals(.25f, asked.single().tap!!.x, .01f); assertEquals(.75f, asked.single().tap!!.y, .01f)
        assertFalse("nobody in it", asked.single().people)
    }

    // ---- One clean photo from several ----

    @Test fun `the shutter acts when the finger comes down, once`() {
        val camera = StillCamera(); val store = StillStore()
        open(camera = camera, store = store)
        compose.onNodeWithContentDescription("Take photo").performTouchInput { down(center) }; pass(300)
        assertEquals(1, store.films.size)
        compose.onNodeWithContentDescription("Take photo").performTouchInput { up() }; pass(600)
        assertEquals("not again when it leaves", 1, store.films.size)
        assertEquals("the others lie beside the first", 2, store.beside.values.single().size)
        assertEquals(3, store.kept.values.single().note.merged)
    }

    @Test fun `photos left undone when the app was closed are finished, and saved if that was wanted`() {
        val store = StillStore(); val film = kotlinx.coroutines.runBlocking { StillCamera().shoot()!! }
        fun left(id: String, saving: Boolean) { store.films[id] = film to .75f; store.kept[id] = io.github.zyvrae.aicam.engine.Frame(id, io.github.zyvrae.aicam.engine.finish.Edit(), raw = true, interrupted = saving) }
        left("1", true); left("2", false)
        open(camera = StillCamera(), store = store, memory = Memory.Short())
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { state.recall() }; pass(600)
        assertEquals(setOf("1", "2"), store.finished.toSet())
        assertEquals("only the one on its way to the gallery", 1, store.photos.size)
        assertNotNull(store.kept.getValue("1").saved)
    }

    // ---- The phone's own processing ----

    @Test fun `with the phone's own processing one photo is enough, without it several are merged, by day too`() {
        val camera = StillCamera(); val store = StillStore()
        open(camera = camera, store = store)
        assertEquals(io.github.zyvrae.aicam.engine.Enhance.Photo, camera.kind)
        tap("Take photo"); pass(600)
        assertEquals("by day", 3, camera.shots)
        compose.runOnIdle { camera.dim = true; camera.shots = 0 }; tap("Take photo"); pass(600)
        assertEquals("more in little light", 8, camera.shots)
        compose.runOnIdle { camera.shots = 0; camera.enhanced = "HDR by the phone" }; compose.waitForIdle()
        tap("Take photo"); pass(600)
        assertEquals(1, camera.shots)
        assertEquals("said in Why this photo", "HDR by the phone", store.kept.values.last().note.way)
        pass(5_000); compose.runOnIdle { state.choose(Mode.Night) }; compose.waitForIdle()
        assertEquals(io.github.zyvrae.aicam.engine.Enhance.Night, camera.kind); says("Your phone's night mode is on")
        compose.runOnIdle { state.choose(Mode.Pro) }; compose.waitForIdle()
        assertEquals("never over the user's own settings", io.github.zyvrae.aicam.engine.Enhance.None, camera.kind)
        // The camera started again: everything is set once more.
        compose.runOnIdle { state.choose(Mode.Photo); state.pinch(2f) }; compose.waitForIdle()
        compose.runOnIdle { camera.lastZoom = 1f; camera.session++ }; compose.waitForIdle()
        assertEquals(2f, camera.lastZoom, .05f)
    }

    // ---- Saying what you want ----

    @Test fun `the mic tells once where the voice goes, asks on first use, and the words can be corrected`() {
        val ears = StillEars(); val memory = Memory.Short(saveAll = true).apply { told = true }
        val asked = mutableListOf<CoachFrame>()
        open(engine = object : CoachEngine { override suspend fun find(frame: CoachFrame): CoachResult { asked += frame; return CoachResult.NothingFound() } }, camera = StillCamera(), memory = memory, ears = ears)
        assertEquals("not before the first tap", 0, ears.asked)
        tap("Say what you want")
        says("Your phone's speech service turns your voice into words. Your voice may go to its provider. AI Cam never gets it.")
        assertEquals(0, ears.asked); assertFalse(ears.listening)
        tap("Use my voice")
        assertTrue(ears.listening)
        compose.runOnIdle { ears.words("my mom in front") }; compose.waitForIdle(); says("my mom in front")
        tap("Stop"); assertFalse(ears.listening)
        compose.runOnIdle { ears.end(io.github.zyvrae.aicam.engine.Heard.Said("my mom in front of the tempo")) }; compose.waitForIdle()
        compose.runOnIdle { state.edit("my mum in front of the temple"); state.edit("x".repeat(201)) }
        tap("Use it")
        assertEquals("a longer text than fits is not taken", "my mum in front of the temple", state.wish)
        compose.onNodeWithContentDescription("Change: my mum in front of the temple").assertExists()
        tap("Find the shot"); pass(600)
        assertEquals("my mum in front of the temple", asked.single().wish)
        tap("Clear the wish"); assertNull(state.wish)
        compose.runOnIdle { state.cancelCoach() }; pass(400)
        // Told once.
        tap("Say what you want"); assertTrue(ears.listening)
        tap("Cancel"); assertFalse("never in the background", ears.listening); assertNull(state.talk)
    }

    @Test fun `simple words are done on the phone, and a refusal leaves typing`() {
        val ears = StillEars(private = true); val camera = StillCamera(); val store = StillStore()
        open(camera = camera, store = store, ears = ears)
        fun hear(words: String) { tap("Say what you want"); compose.runOnIdle { ears.end(io.github.zyvrae.aicam.engine.Heard.Said(words)) }; compose.waitForIdle(); assertNull(words, state.talk) }
        hear("set the timer to five seconds"); assertEquals(5, state.timer)
        hear("Timer off."); assertEquals(0, state.timer)
        hear("turn the flash on"); assertTrue(state.torch)
        hear("zoom to 2x"); assertEquals(2f, state.zoom.value * state.coachZoom.value, .05f)
        hear("black and white"); assertEquals("Pepper", state.look)
        tap("Back to colour"); assertNull(state.look)
        hear("auto on"); assertTrue(state.autoShutter)
        hear("auto off"); assertFalse(state.autoShutter)
        hear("flip the camera"); assertTrue(camera.front)
        hear("take a photo"); pass(600); assertEquals(1, store.kept.size)
        assertNull("none of it is a wish", state.wish)
        ears.allowed = false
        tap("Say what you want"); says("The microphone is not allowed. Type it instead")
        // Leaving the app never leaves it listening.
        ears.allowed = true
        tap("Say it"); assertTrue(ears.listening)
        compose.runOnIdle { state.away() }; assertFalse(ears.listening)
    }

    // ---- Settings, saving, rings ----

    @Test fun `settings say who gets the pictures and how many scans are left`() {
        val memory = Memory.Short(saveAll = true).apply { left = 7; leftDay = Math.floorDiv(System.currentTimeMillis(), 86_400_000L).toInt() }
        open(camera = StillCamera(), memory = memory)
        tap("Options"); tap("Settings")
        says("Scans go only to AI services that don't train on your pictures.")
        says("About 7 scans left today")
    }

    /** Settings say so. The Worker's list has to keep that promise. */
    @Test fun `no service that is on may train on pictures`() {
        val text = File("../worker/wrangler.jsonc").readText()
        val list = text.substringAfter("\"PROVIDERS\": [").split(Regex("""(?=\{\s*"id")""")).filter { "\"trains\"" in it }
        assertTrue(list.size >= 4)
        val open = list.filter { Regex(""""on":\s*true""").containsMatchIn(it) && !Regex(""""trains":\s*"no"""").containsMatchIn(it) }
        assertEquals(emptyList<String>(), open)
    }

    @Test fun `the first photo says where it went, later ones only that it is saved`() {
        val memory = Memory.Short(saveAll = true).apply { album = false }
        open(camera = StillCamera(), memory = memory)
        tap("Take photo")
        says("Saved in your gallery, in the AI Cam album")
        pass(7_000)
        assertNull(state.said)
        tap("Take photo")
        says("Saved")
    }

    @Test fun `steady is offered only where the lens can do it`() {
        val camera = StillCamera()
        open(camera = camera)
        tap("Options"); tap("Steady")
        assertEquals(false, camera.lastManual.steadyPhoto)
        compose.runOnIdle { state.use(DeviceCapabilities.Budget) }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Steady").assertDoesNotExist()
        assertNull(camera.lastManual.steadyPhoto)
    }

    @Test fun `the newest photo is on the button after a restart, and leaves with its file`() {
        val store = StillStore()
        store.photos[Saved(android.net.Uri.parse("content://test/old"))] = android.graphics.Bitmap.createBitmap(30, 40, android.graphics.Bitmap.Config.ARGB_8888)
        open(camera = StillCamera(), store = store)
        compose.runOnIdle { runBlocking { state.recall() } }
        assertEquals(Kept.Saved, state.shot?.kept)
        store.photos.clear()
        compose.runOnIdle { runBlocking { state.recall() } }
        assertNull(state.shot)
    }

    /** The Worker's own reply, from the file its tests produce. */
    /** The Worker's own crops, as these tests are about reaching a crop. Without the subject's place the phone keeps to them. */
    private fun ideas() = (readReply(JSONObject(File("../contract/scan.json").readText()), ZonedDateTime.now()) as CoachResult.Found).ideas.map { it.copy(thing = null) }
    private fun crop(i: Int) = JSONObject(File("../contract/scan.json").readText()).getJSONArray("ideas").getJSONObject(i).getJSONObject("crop").let { c ->
        listOf("x", "y", "width", "height").map { c.getDouble(it).toFloat() }
    }
    private fun answering() = CoachEngine { CoachResult.Found(ideas()) }

    /** The part of the scanned picture on screen now, as shares of it. */
    private fun onScreen(): List<Float> {
        val z = state.zoom.value * state.coachZoom.value
        val x = .5f + state.pan.x / 396f
        val y = .5f + state.pan.y / 528f
        return listOf(x - .5f / z, y - .5f / z, 1 / z, 1 / z)
    }

    @Test fun `ready shows exactly the crop the worker sent, for every idea`() {
        val camera = StillCamera()
        open(answering(), camera)
        tap("Find the shot")
        until(CoachPhase.Guiding)
        (0..2).forEach { i ->
            pass(600)
            compose.runOnIdle { state.gap() }.let { turn(-it.x, -it.y) }
            until(CoachPhase.Ready, 3000)
            onScreen().zip(crop(i)).forEach { (a, b) -> assertEquals("idea $i", b, a, .004f) }
            assertEquals("and the camera was told", 1 / crop(i)[2], camera.lastZoom, .01f)
            tap("Another idea, showing ${i + 1} of 3")
        }
        assertEquals("comes round", 0, state.coach.index)
        assertEquals("one scan was enough", CoachPhase.Guiding, state.coach.phase)
    }

    private fun near(a: Bitmap, b: Bitmap): Float {
        val s = Bitmap.createScaledBitmap(a, 60, 80, true); val t = Bitmap.createScaledBitmap(b, 60, 80, true)
        var sum = 0L
        for (y in 0 until 80) for (x in 0 until 60) for (shift in listOf(0, 8, 16)) sum += abs((s.getPixel(x, y) shr shift and 255) - (t.getPixel(x, y) shr shift and 255))
        return sum / (60f * 80 * 3)
    }

    private fun savedMatches(front: Boolean, turn: Int) {
        val z = 1.45f
        val store = StillStore()
        val camera = StillCamera().apply { this.front = front; this.turn = turn }
        lateinit var seen: Bitmap
        // In the middle, as this pretend camera cannot turn.
        open({ seen = it.picture; CoachResult.Found(listOf(CoachTarget(.5f, .5f, z, "Apples", null))) }, camera, store)
        tap("Find the shot"); improved()
        until(CoachPhase.Ready)
        tap("Take photo, the shot is ready".takeIf { n -> compose.onAllNodes(hasContentDescription(n)).fetchSemanticsNodes().isNotEmpty() } ?: shutterName())
        pass(800)
        val got = store.photos.values.single()
        val want = Bitmap.createBitmap(seen, (seen.width * (.5f - .5f / z)).toInt(), (seen.height * (.5f - .5f / z)).toInt(), (seen.width / z).toInt(), (seen.height / z).toInt())
        assertEquals("shape", state.viewSize.width / state.viewSize.height, got.width.toFloat() / got.height, .01f)
        assertTrue("differs by ${near(got, want)}", near(got, want) < 6f)
        val flipped = Bitmap.createBitmap(want, 0, 0, want.width, want.height, android.graphics.Matrix().apply { postScale(-1f, 1f) }, false)
        assertTrue("the test can tell a mirrored one", near(got, flipped) > 12f)
        assertEquals("and the view is wide again", 1f, state.zoom.value * state.coachZoom.value, .02f)
    }
    /** Until the AI has answered too, and what it found is lined up. */
    private fun improved() { found(); compose.waitUntil(10_000) { compose.mainClock.advanceTimeBy(16); !state.improving }; pass(900) }
    private fun shutterName() = compose.onNode(hasContentDescription("Take photo", substring = true)).fetchSemanticsNode().config[SemanticsProperties.ContentDescription].first()

    @Test fun `the saved photo is what ready showed`() = savedMatches(front = false, turn = 90)
    @Test fun `the saved selfie is what ready showed`() = savedMatches(front = true, turn = 270)
    @Test fun `the saved photo is what ready showed, held sideways`() {
        RuntimeEnvironment.setQualifiers("w915dp-h412dp-land-xhdpi")
        savedMatches(front = false, turn = 0)
    }

    @Test fun `the user's zoom wins over the coach's`() {
        open(answering(), StillCamera())
        findAndMerge()
        compose.runOnIdle { state.pinch(1.5f) }
        pass(600)
        val mine = 1.5f / crop(0)[2]
        assertEquals(mine, state.zoom.value, .03f)
        assertEquals(CoachPhase.Ready, state.coach.phase)
        turn(400f, 0f)
        pass(1000)
        assertEquals("drifting apart does not take it away", mine, state.zoom.value, .03f)
        compose.runOnIdle { state.gap() }.let { turn(-it.x, -it.y) }
        until(CoachPhase.Ready, 3000)
        assertEquals("nor does coming back", mine, state.zoom.value, .03f)
    }

    @Test fun `without auto zoom the zoom stays where the user left it`() {
        val seen = mutableListOf<CoachFrame>()
        val memory = Memory.Short(autoZoom = false)
        open({ seen += it; CoachResult.Found(listOf(CoachTarget(.8f, .5f, 2f, "Tree", null))) }, StillCamera(), memory = memory)
        compose.runOnIdle { state.pinch(2f) }
        compose.waitForIdle()
        findAndMerge()
        assertFalse(seen.single().autoZoom)
        assertEquals("photo as large as what is left at 2x", 1500, seen.single().photo!!.width)
        assertEquals(2f, state.zoom.value * state.coachZoom.value, .02f)
        compose.runOnIdle { state.chooseAutoZoom(true) }
        pass(600)
        assertTrue(memory.autoZoom)
        assertEquals("turned on, it goes as close as a good photo allows", 3f, state.zoom.value, .05f)
    }

    @Test fun `the same view is not scanned twice, unless something else is asked`() {
        var scans = 0
        val thing = io.github.zyvrae.aicam.coach.Thing(.7f, .6f, .9f, .8f, io.github.zyvrae.aicam.coach.Kind.Thing)
        open({ scans++; CoachResult.Found(listOf(CoachTarget(.5f, .5f, 1f, "Sea", "Go lower", good = true, thing = thing, scene = "Nature", mood = "Calm"))) }, StillCamera())
        tap("Find the shot"); until(CoachPhase.Guiding, 4000)
        assertTrue("the phone found a closer framing than the whole view", state.coach.target!!.let { it.own && it.zoom > 1.3f })
        compose.runOnIdle { state.cancelCoach() }
        tap("Find the shot"); until(CoachPhase.Guiding, 4000)
        assertEquals(1, scans); assertEquals("Same view, no scan used", state.said)
        compose.runOnIdle { state.cancelCoach(); state.type(); state.edit("the boat"); state.useWish() }
        tap("Find the shot"); until(CoachPhase.Guiding, 4000)
        assertEquals("a wish is another question", 2, scans)
    }

    @Test fun `a view that is already good goes straight to ready and says so`() {
        open({ CoachResult.Found(listOf(CoachTarget(.5f, .5f, 1f, "Sea", "Hold still", good = true))) }, StillCamera())
        tap("Find the shot")
        until(CoachPhase.Ready, 3000)
        says("Good shot"); says("Hold still")
        assertEquals(1f, state.zoom.value, .001f)
    }

    @Test fun `movement counts from the moment of the picture, not of the answer`() {
        val go = kotlinx.coroutines.CompletableDeferred<Unit>()
        open({ go.await(); CoachResult.Found(ideas()) }, StillCamera())
        compose.mainClock.autoAdvance = false
        compose.onNodeWithContentDescription("Find the shot").performClick()
        compose.mainClock.advanceTimeBy(1500)
        assertEquals(Offset.Zero, state.pan)
        turn(-40f, 0f)
        go.complete(Unit)
        compose.mainClock.autoAdvance = true
        until(CoachPhase.Guiding)
        val c = crop(0)
        val s = state.scale()
        assertEquals((c[0] + c[2] / 2 - .5f) * state.viewSize.width - 40f, state.gap().x * state.viewSize.width / (396f * s), 3f)
    }

    @Test fun `the first scan asks once, and only once agreed is a picture sent`() {
        var scans = 0
        val memory = Memory.Short(told = false)
        open({ scans++; CoachResult.NothingFound() }, StillCamera(), memory = memory)
        val line = "A small copy of this view is sent to an AI to find the shot. AI Cam does not store it."
        tap("Find the shot"); says(line)
        tap("Not now")
        found()
        assertEquals("the phone frames it alone", 0, scans); assertFalse(memory.told)
        tap(shutterName())
        tap("Find the shot"); found()
        assertEquals("asked once only", 0, scans)
        compose.onNodeWithText(line, useUnmergedTree = true).assertDoesNotExist()
        // Agreed after all.
        compose.runOnIdle { state.cancelCoach() }; pass(500)
        compose.runOnIdle { state.agree(true) }; found(); pass(500)
        assertEquals(1, scans)
        tap(shutterName()); pass(500)
        tap("Find the shot"); found()
        compose.onNodeWithText(line, useUnmergedTree = true).assertDoesNotExist()
        assertTrue(scans in 1..2 && memory.told)
    }

    @Test fun `both answers to the first question are in sight at 200 percent text`() {
        RuntimeEnvironment.setQualifiers("w360dp-h640dp-xhdpi")
        RuntimeEnvironment.setFontScale(2f)
        open({ CoachResult.NothingFound() }, StillCamera(), memory = Memory.Short(told = false))
        tap("Find the shot")
        compose.onNodeWithContentDescription("Continue").assertIsDisplayed()
        compose.onNodeWithContentDescription("Not now").assertIsDisplayed()
    }

    @Test fun `another picture shape ends the coach, whose crop was for the old one`() {
        open(answering(), StillCamera())
        findAndMerge()
        compose.runOnIdle { state.ratio = io.github.zyvrae.aicam.screen.finder.Ratio.Square }
        compose.waitForIdle()
        assertEquals(CoachPhase.Idle, state.coach.phase)
    }

    private fun touchTargets(qualifiers: String, ratio: io.github.zyvrae.aicam.screen.finder.Ratio = io.github.zyvrae.aicam.screen.finder.Ratio.Classic) {
        RuntimeEnvironment.setQualifiers(qualifiers)
        open(camera = StillCamera())
        compose.runOnIdle { state.ratio = ratio }; compose.waitForIdle()
        Preset.entries.forEach { preset ->
            show(preset)
            val clickable = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)).fetchSemanticsNodes()
            // While Auto photos is on there is only the button that stops it, and the photos.
            assertTrue(clickable.size >= if (preset == Preset.Party) 1 else 3)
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
    @Test fun `targets are 48 dp with controls on the picture`() = touchTargets("w360dp-h640dp-xhdpi", io.github.zyvrae.aicam.screen.finder.Ratio.Full)
    @Test fun `targets are 48 dp with controls on the picture, in landscape`() = touchTargets("w640dp-h360dp-land-xhdpi", io.github.zyvrae.aicam.screen.finder.Ratio.Tall)

    @Test fun `Full is the whole screen, and the photo is what it shows`() = whole("w412dp-h915dp-xhdpi")
    @Test fun `the same on a short phone`() = whole("w360dp-h640dp-xhdpi")
    private fun whole(qualifiers: String) {
        RuntimeEnvironment.setQualifiers(qualifiers)
        val store = StillStore()
        open(camera = StillCamera(), store = store)
        run {
            compose.runOnIdle { state.ratio = io.github.zyvrae.aicam.screen.finder.Ratio.Full }; compose.waitForIdle()
            val root = compose.onRoot().fetchSemanticsNode().size
            assertEquals(root.width.toFloat(), state.viewSize.width, 1f); assertEquals(root.height.toFloat(), state.viewSize.height, 1f)
            compose.runOnIdle { state.take() }; pass(1_500)
            assertEquals(root.width.toFloat() / root.height, store.films.values.last().second, .002f)
            compose.runOnIdle { state.ratio = io.github.zyvrae.aicam.screen.finder.Ratio.Tall }; compose.waitForIdle()
            assertEquals("as wide as the screen", root.width.toFloat(), state.viewSize.width, 1f); assertEquals(9f / 16, state.viewSize.width / state.viewSize.height, .002f)
        }
    }
    @Test fun `targets are 48 dp in small landscape`() = touchTargets("w640dp-h360dp-land-xhdpi")

    @Test fun `names come from the ai, and made-up answers over the live camera say so`() {
        open(answering(), StillCamera())
        tap("Find the shot")
        until(CoachPhase.Guiding)
        says("Red cabin")
        compose.runOnIdle { state.cancelCoach(); state.scripting = true }
        compose.waitForIdle()
        tap("Find the shot")
        until(CoachPhase.Guiding)
        says("Made-up answer")
        assertNull(state.coach.target?.subject)
    }
}
