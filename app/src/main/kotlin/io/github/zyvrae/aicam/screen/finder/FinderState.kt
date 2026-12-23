package io.github.zyvrae.aicam.screen.finder

import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import io.github.zyvrae.aicam.coach.CoachEvent
import io.github.zyvrae.aicam.coach.CoachPhase
import io.github.zyvrae.aicam.coach.CoachResult
import io.github.zyvrae.aicam.coach.CoachState
import io.github.zyvrae.aicam.coach.CoachTarget
import io.github.zyvrae.aicam.coach.CoachTuning
import io.github.zyvrae.aicam.coach.directionWords
import io.github.zyvrae.aicam.coach.on
import io.github.zyvrae.aicam.control.RingSpec
import io.github.zyvrae.aicam.control.RingState
import io.github.zyvrae.aicam.design.Feel
import io.github.zyvrae.aicam.design.Glow
import io.github.zyvrae.aicam.design.Haptics
import io.github.zyvrae.aicam.engine.CameraEngine
import io.github.zyvrae.aicam.engine.CameraStatus
import io.github.zyvrae.aicam.engine.CoachEngine
import io.github.zyvrae.aicam.engine.CoachFrame
import io.github.zyvrae.aicam.engine.CoachTimeoutMs
import io.github.zyvrae.aicam.engine.DeviceCapabilities
import io.github.zyvrae.aicam.engine.Glimpse
import io.github.zyvrae.aicam.engine.LongLens
import io.github.zyvrae.aicam.engine.Manual
import io.github.zyvrae.aicam.engine.Memory
import io.github.zyvrae.aicam.engine.PhotoStore
import io.github.zyvrae.aicam.engine.Saved
import io.github.zyvrae.aicam.engine.fake.SampleScene
import io.github.zyvrae.aicam.engine.fake.SceneHeight
import io.github.zyvrae.aicam.engine.fake.SceneWidth
import io.github.zyvrae.aicam.engine.fake.ScriptedCoach
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sqrt

enum class Mode(val title: String) {
    Night("Night"), Portrait("Portrait"), Photo("Photo"), Video("Video"), Pro("Pro");

    val coached get() = this == Photo || this == Night
}

/** [portrait] is width over height with the phone upright. */
enum class Ratio(val title: String, val portrait: Float) { Classic("3:4", 3f / 4), Tall("9:16", 9f / 16), Square("1:1", 1f), Full("Full", 9f / 20) }

enum class Kept {
    /** Of a sample scene: only in memory. */
    Sample,
    Saving, Saved, Failed,
}

/** A photo. [picture] is a small copy to show at once; the full one follows as [saved]. */
@Stable
class Shot(val number: Int, val picture: ImageBitmap, val look: String?, kept: Kept) {
    var kept by mutableStateOf(kept)
    var saved by mutableStateOf<Saved?>(null)
}

/** Where the user tapped, in pixels of the view, and how many exposure steps they have added there. */
data class FocusPoint(val at: Offset, val locked: Boolean, val step: Int = 0)

/** The states the user signs off, and the ones the debug tools can jump to. */
enum class Preset { Idle, Scanning, Guiding, Almost, Merged, Ready, Lost, NothingFound, Offline, LimitReached, Failed, TimedOut, SlowDown, SwitchedOff, AlreadyGood, FirstUse, Recording, Night, Portrait, Pro }

/** The camera needs a moment to arrive at a new zoom. A picture before that shows something else. */
private const val ZoomSettlesMs = 250L
/** The finder at 1x shows this much of the scene. The live picture is measured with the same units. */
private const val ViewShort = 396f
private const val ViewLong = 528f
private const val MessageMs = 7_000L
private const val FocusMs = 5_000L

@Stable
class FinderState(
    private val scope: CoroutineScope, private val haptics: Haptics, scene: SampleScene = SampleScene.Dusk,
    private val coachEngine: CoachEngine? = null, val camera: CameraEngine? = null, private val now: () -> Long = SystemClock::uptimeMillis,
    private val store: PhotoStore? = null, private val memory: Memory = Memory.Short(),
) {
    var scene by mutableStateOf(scene); private set
    /** A pretend phone from the debug tools. */
    var profile by mutableStateOf<DeviceCapabilities?>(null); private set
    /** The real camera is in charge, even if it is not delivering a picture right now. */
    val live by derivedStateOf { camera != null && camera.status != CameraStatus.Off }
    val capabilities by derivedStateOf { profile ?: camera?.capabilities?.takeIf { live } ?: DeviceCapabilities.ThreeLenses }
    private var fitted = capabilities
    var zoom by mutableStateOf(zoomRing()); private set
    var pro by mutableStateOf(ProDials(capabilities.manual)); private set
    var dial by mutableStateOf(Dial.Iso)
    var coach by mutableStateOf(CoachState()); private set
    var tuning by mutableStateOf(CoachTuning())
    var mode by mutableStateOf(Mode.Photo); private set
    var torch by mutableStateOf(false)
    var timer by mutableIntStateOf(0)
    var ratio by mutableStateOf(Ratio.Classic)
    var look by mutableStateOf<String?>(null)
    var recording by mutableStateOf(false); private set
    var paused by mutableStateOf(false)
    var seconds by mutableIntStateOf(0); private set
    var countdown by mutableIntStateOf(0); private set
    var shot by mutableStateOf<Shot?>(null); private set
    /** The last photo is open. */
    var viewing by mutableStateOf(false)
    var focus by mutableStateOf<FocusPoint?>(null); private set
    /** A photo could not be saved. Said for a few seconds. */
    var lost by mutableStateOf(false); private set
    /** Waiting for the user to agree that a scan sends a picture. */
    var asking by mutableStateOf(false); private set
    var autoZoom by mutableStateOf(memory.autoZoom); private set

    var tray by mutableStateOf(false)
    var grid by mutableStateOf(false)
    var levelOn by mutableStateOf(false)
    var histogram by mutableStateOf(false)
    var sixty by mutableStateOf(false)
    var steady by mutableStateOf(false)
    /** Text of a QR code in view. Only the debug tools set it. */
    var qr by mutableStateOf<String?>(null)
    var overlay by mutableStateOf(false)

    // Read while drawing, never while composing.
    /** Scene point behind the middle of the finder, from the scene's own middle. Over the live view: how far the phone has turned. */
    var pan by mutableStateOf(Offset.Zero); private set
    var viewSize by mutableStateOf(Size.Zero)
    var density = 1f
    /** Scripted sound level. No microphone is used in this build. */
    var level by mutableFloatStateOf(.5f)
    val coachZoom = Animatable(1f)
    val framed = Animatable(0f)
    val ghost = Animatable(0f)
    val closed = Animatable(0f)
    val scan = Animatable(0f)
    val gather = Animatable(0f)
    val blink = Animatable(0f)
    val flight = Animatable(1f)

    /** The whole sample drawing, given by the screen that loads it. */
    var picture: Bitmap? = null

    /** Made-up answers, for tests and the debug tools. */
    val scripted = ScriptedCoach({ this.scene }, ::sampleView)
    val hasCoach get() = coachEngine != null
    var scripting by mutableStateOf(coachEngine == null)
    private val engine: CoachEngine get() = if (scripting) scripted else coachEngine ?: scripted
    val lastScan get() = coachEngine?.last

    // The picture the ideas are about: where the view was, how close, and how much of the scene it showed.
    private var seenAt = Offset.Zero
    private var seenZoom = 1f
    private var seen = Size(ViewShort, ViewLong)
    /** Where the coach left the ring. If it is somewhere else now, the user turned it, and their zoom wins. */
    private var leftAt by mutableFloatStateOf(1f)
    private val trail = Trail()
    private var job: Job? = null
    private var timerJob: Job? = null
    private var focusJob: Job? = null
    private var noteJob: Job? = null

    val modes by derivedStateOf {
        val c = capabilities
        Mode.entries.filter {
            when (it) {
                Mode.Night -> c.night
                Mode.Portrait -> c.portrait
                Mode.Pro -> c.manual.any
                else -> true
            }
        }
    }

    val glow by derivedStateOf {
        when {
            recording -> Glow.Ember
            coach.active && !coach.phase.message -> Glow.Orchid
            mode == Mode.Video || mode == Mode.Pro -> Glow.Indigo
            else -> Glow.Graphite
        }
    }

    /** What the camera should be set to now. */
    val manual: Manual get() = when (mode) {
        Mode.Pro -> pro.manual
        Mode.Video -> Manual(frameRate = if (sixty && 60 in capabilities.frameRates) 60 else 30, steady = steady && capabilities.steadyVideo)
        else -> Manual()
    }
    val exposureStep: Int get() = focus?.step ?: if (mode == Mode.Pro) pro.exposureStep else 0

    private fun zoomRing() = RingState(RingSpec.zoom(capabilities.zoomMarks, capabilities.maxZoom))

    /** Call when [capabilities] may have changed: rebuilds the rings and leaves a mode this phone does not have. */
    fun fit() {
        if (fitted == capabilities) return
        fitted = capabilities
        zoom = zoomRing()
        pro = ProDials(capabilities.manual)
        dial = pro.offered.firstOrNull() ?: Dial.Iso
        if (!capabilities.hasFlash) torch = false
        if (mode !in modes) choose(Mode.Photo)
    }

    /** Pixels per scene unit. */
    fun scale(size: Size = viewSize): Float = baseScale(size) * zoom.value * coachZoom.value

    private fun baseScale(s: Size) = max(s.width / ViewShort, s.height / if (s.width > s.height) ViewShort else ViewLong)

    /** The part of the scene the finder shows without the coach's own zoom, in scene units. */
    private fun shown(size: Size = viewSize): Size = size / (baseScale(size) * zoom.value).coerceAtLeast(.01f)

    private fun sampleView(): Rect = shown().let { Rect(Offset(SceneWidth / 2, SceneHeight / 2) + pan - Offset(it.width / 2, it.height / 2), it) }

    /** Zoom the current idea wants, as the camera counts it. */
    private fun wantedZoom(t: CoachTarget): Float = if (autoZoom) (seenZoom * t.zoom).coerceIn(seenZoom, max(seenZoom, capabilities.maxZoom)) else seenZoom

    /** The user turned the ring or pinched since the coach last touched it. */
    val ownZoom get() = abs(zoom.value / leftAt - 1) > .01f

    /** The coach's crop in scene units. It has the shape of the finder. */
    fun crop(): Size = coach.target?.let { seen * (seenZoom / wantedZoom(it)) } ?: seen

    /** The middle of the coach's crop, in the same units as [pan]. */
    private fun aim(t: CoachTarget) = seenAt + Offset((t.x - .5f) * seen.width, (t.y - .5f) * seen.height)

    /** From the fixed frame to the ghost, in pixels. */
    fun gap(size: Size = viewSize): Offset = coach.target?.let { (aim(it) - pan) * scale(size) } ?: Offset.Zero

    /**
     * How far off the phone points, measured in the view the coach saw, so zooming does not change it. A close shot
     * counts more, because the same slip moves it further in the photo.
     */
    fun distanceDp(): Float {
        val t = coach.target ?: return 0f
        return gap().getDistance() / density * seenZoom / (zoom.value * coachZoom.value) * sqrt(wantedZoom(t) / seenZoom)
    }

    private fun inView(): Boolean {
        val g = gap()
        // Coming back takes a little more than leaving, so the words do not flicker at the edge.
        val margin = if (coach.phase == CoachPhase.Lost) 24 * density else 0f
        return abs(g.x) < viewSize.width / 2 - margin && abs(g.y) < viewSize.height / 2 - margin
    }

    val direction by derivedStateOf { gap().let { directionWords(it.x, it.y, if (coach.phase == CoachPhase.Lost) "Go back" else "Move") } }

    /** -1 to 1 for the closeness scale; 0 is merged. */
    fun closeness(): Float = gap().let { g -> distanceDp() / 170f * (if (g.x == 0f) 1f else sign(g.x)) }

    /** The scene moves by this many pixels under a finger. The live view cannot be dragged: the phone has to turn. */
    fun lookThrough(dx: Float, dy: Float) { if (!live) pan = clamp(pan - Offset(dx, dy) / scale().coerceAtLeast(.01f)) }

    /** The phone turned by these angles, in radians: [yaw] to the left and [pitch] upwards. [at] is when, in nanoseconds since the phone started. */
    fun turned(yaw: Float, pitch: Float, at: Long = SystemClock.elapsedRealtimeNanos()) {
        if (trail.before(at)) return
        // The selfie camera looks the other way, so everything in it moves the other way.
        val reach = (camera?.takeIf { live }?.let { if (it.front) -it.focal else it.focal } ?: 1.05f) * ViewLong
        val next = pan - Offset(yaw, pitch) * reach
        pan = if (live) next else clamp(next)
        trail.add(at, pan)
    }

    /** The live picture itself moved, as a share of its width and height. For phones without a gyroscope. */
    fun drifted(x: Float, y: Float, at: Long = SystemClock.elapsedRealtimeNanos()) {
        if (!live || trail.before(at)) return
        val wide = viewSize.width > viewSize.height
        pan -= Offset(x * (if (wide) ViewLong else ViewShort), y * (if (wide) ViewShort else ViewLong)) / (zoom.value * coachZoom.value)
        trail.add(at, pan)
    }

    private fun clamp(p: Offset): Offset {
        val s = scale().coerceAtLeast(.01f)
        val x = max(0f, (SceneWidth - viewSize.width / s) / 2)
        val y = max(0f, (SceneHeight - viewSize.height / s) / 2)
        return Offset(p.x.coerceIn(-x, x), p.y.coerceIn(-y, y))
    }

    /** The user's zoom always wins, also over one the coach is busy with. */
    fun pinch(by: Float) {
        val wanted = zoom.value * coachZoom.value * by
        if (coach.phase == CoachPhase.Merged) { job?.cancel(); send(CoachEvent.Zoomed) }
        scope.launch { coachZoom.snapTo(1f); zoom.follow(wanted) }
    }

    /** The coach zooms, smoothly, and then hands the ring over at the new value. */
    private suspend fun glide(to: Float, ms: Int = 420) {
        coachZoom.animateTo(to / zoom.value, tween(ms, easing = FastOutSlowInEasing))
        handOver()
        leftAt = zoom.value
    }

    /** The ring takes over what the coach added, without a jump. */
    private suspend fun handOver() { zoom.follow(zoom.value * coachZoom.value); coachZoom.snapTo(1f) }

    fun chooseAutoZoom(on: Boolean) {
        autoZoom = on
        memory.autoZoom = on
        val t = coach.target ?: return
        if (coach.phase == CoachPhase.Ready && !ownZoom) { job?.cancel(); job = scope.launch { glide(wantedZoom(t)) } }
    }

    /** The view changed its size. The ideas were made for the old shape, so with another one they are void. */
    fun resized(next: Size) {
        val before = viewSize
        viewSize = next
        if (before.minDimension > 0 && next.minDimension > 0 && coach.active && !coach.phase.message && abs(before.width / before.height * next.height / next.width - 1) > .02f) cancelCoach()
    }

    private fun send(event: CoachEvent) { coach = coach.on(event, tuning) }

    /** What the finder shows now, as the user sees it: cropped to its shape, and mirrored for selfies. */
    private suspend fun visible(): Glimpse? =
        if (live) camera?.grab()?.let { Glimpse(asSeen(it.picture), it.at) } else picture?.let { Glimpse(sampleCrop(it), SystemClock.elapsedRealtimeNanos()) }

    private val aspect get() = if (viewSize.height > 0) viewSize.width / viewSize.height else .75f

    /** What the coach needs to know about the camera, for a picture of [shape] taken at the zoom that is set. */
    private fun frame(picture: Bitmap): CoachFrame {
        if (!live) return CoachFrame(picture, false, autoZoom = autoZoom, most = capabilities.maxZoom / zoom.value)
        val shape = picture.width.toFloat() / picture.height
        // Photos are 4:3 and lose what the finder does not show, then what the zoom cuts away.
        fun left(long: Float, short: Float) = if (shape < 1) min(short, long * shape) to min(long, short / shape) else min(long, short * shape) to min(short, long / shape)
        val z = zoom.value
        val size = camera?.photo?.let { left(it.width.toFloat(), it.height.toFloat()) }
        val lens = capabilities.longLens?.takeIf { it.zoom > z * 1.05f && camera?.front != true }?.let {
            val long = sqrt(it.pixels * 4f / 3)
            val (w, h) = left(long, long * 3 / 4)
            LongLens(it.zoom / z, (w * h).toLong())
        }
        return CoachFrame(
            picture, true, camera?.front == true, autoZoom,
            size?.let { (w, h) -> android.util.Size((w / z).roundToInt().coerceIn(10, 99999), (h / z).roundToInt().coerceIn(10, 99999)) },
            (capabilities.maxZoom / z).coerceAtLeast(1f), lens,
        )
    }

    private fun asSeen(raw: Bitmap): Bitmap {
        val aspect = if (viewSize.height > 0) viewSize.width / viewSize.height else raw.width.toFloat() / raw.height
        val w = min(raw.width.toFloat(), raw.height * aspect).roundToInt().coerceAtLeast(1)
        val h = min(raw.height.toFloat(), raw.width / aspect).roundToInt().coerceAtLeast(1)
        val mirror = if (camera?.front == true) Matrix().apply { postScale(-1f, 1f) } else null
        return Bitmap.createBitmap(raw, (raw.width - w) / 2, (raw.height - h) / 2, w, h, mirror, false)
    }

    private fun sampleCrop(whole: Bitmap): Bitmap {
        val k = whole.width / SceneWidth
        val s = scale().coerceAtLeast(.01f)
        val w = (min(viewSize.width / s, SceneWidth) * k).roundToInt().coerceIn(1, whole.width)
        val h = (min(viewSize.height / s, SceneHeight) * k).roundToInt().coerceIn(1, whole.height)
        val x = ((SceneWidth / 2 + pan.x) * k - w / 2f).roundToInt().coerceIn(0, whole.width - w)
        val y = ((SceneHeight / 2 + pan.y) * k - h / 2f).roundToInt().coerceIn(0, whole.height - h)
        return Bitmap.createBitmap(whole, x, y, w, h)
    }

    fun find() {
        if (coach.active && coach.phase != CoachPhase.Ready && !coach.phase.message) return
        if (!memory.told && !scripting) { asking = true; return }
        tray = false
        unfocus()
        send(CoachEvent.Find)
        job?.cancel()
        job = scope.launch {
            gather.snapTo(0f)
            launch { scan.animateTo(1f, tween(300)) }
            // Back to the whole view first: the coach should see everything, not its last crop.
            coroutineScope {
                launch { ghost.animateTo(0f, tween(120)) }
                launch { closed.animateTo(0f, tween(160)) }
                launch { framed.animateTo(0f, spring(1f, 380f)) }
                launch { coachZoom.animateTo(1f, spring(1f, 380f)) }
                val before = zoom.value
                if (autoZoom) launch { zoom.reset() }
                else if (!ownZoom) launch { zoom.follow(seenZoom) }
                if (live && autoZoom && before > zoom.spec.valueAt(zoom.spec.home.toFloat()) * 1.01f) delay(ZoomSettlesMs + 250)
            }
            leftAt = zoom.value
            seenZoom = zoom.value
            seen = shown()
            val glimpse = visible()
            // The answer will be about this moment. Movement counts from here, also what came while the picture was on its way.
            if (glimpse != null && live) pan -= trail.start(glimpse.at, pan)
            seenAt = if (live) Offset.Zero else pan
            send(CoachEvent.Answered(ask(glimpse?.let { frame(it.picture) })))
            if (coach.phase.message) {
                launch { scan.animateTo(0f, tween(260)) }
                delay(MessageMs)
                if (coach.phase.message) send(CoachEvent.Cancel)
                return@launch
            }
            gather.animateTo(1f, tween(520, easing = FastOutSlowInEasing))
            send(CoachEvent.Gathered)
            if (coach.phase == CoachPhase.Merged) {
                launch { scan.animateTo(0f, tween(260)) }
                merge()
                return@launch
            }
            launch { scan.animateTo(0f, tween(260)) }
            launch { ghost.animateTo(1f, tween(260)) }
            framed.animateTo(1f, spring(1f, 380f))
        }
    }

    private suspend fun ask(frame: CoachFrame?): CoachResult = try {
        if (frame == null) CoachResult.Failed else withTimeoutOrNull(CoachTimeoutMs) { engine.find(frame) } ?: CoachResult.TimedOut
    } catch (e: Exception) {
        // Our own cancel must pass through. Anything the engine throws, its own timeout included, is a failed scan.
        currentCoroutineContext().ensureActive()
        CoachResult.Failed
    }

    /** The answer to "a picture will be sent". */
    fun agree(yes: Boolean) {
        asking = false
        if (yes) { memory.told = true; find() }
    }

    /** The next photo from the same scan. The phone may have moved: it still counts from the same picture. */
    fun another() {
        if (coach.ideas.size < 2 || !coach.phase.tracking) return
        haptics.play(Feel.Detent)
        send(CoachEvent.Next)
        part()
    }

    /** Called steadily while the coach follows a subject, moving or not: holding still counts too. */
    fun follow() {
        if (!coach.phase.tracking || viewSize == Size.Zero) return
        val before = coach.phase
        send(CoachEvent.Distance(distanceDp(), now(), inView()))
        val after = coach.phase
        if (after == before) return
        if (after == CoachPhase.Merged) merge()
        else if (before.merged && !after.merged) part()
    }

    private fun merge() {
        haptics.play(Feel.Merged)
        job?.cancel()
        job = scope.launch {
            val t = coach.target ?: return@launch
            launch { framed.animateTo(1f, tween(120)) }
            launch { ghost.animateTo(0f, tween(180)) }
            launch { closed.animateTo(1f, tween(180)) }
            if (!live) {
                // The drawing can close the last few dp itself. Added to the user's own movement, never instead of it.
                val rest = aim(t) - pan
                var done = 0f
                animate(0f, 1f, animationSpec = tween(140)) { v, _ -> pan += rest * (v - done); done = v }
            }
            // Finish what an earlier zoom left half done. Otherwise the crop would not be the Worker's.
            if (!ownZoom || coachZoom.value != 1f) glide(wantedZoom(t))
            send(CoachEvent.Zoomed)
        }
    }

    /** The frames came apart again: back out, and show two frames. */
    private fun part() {
        job?.cancel()
        job = scope.launch {
            launch { closed.animateTo(0f, tween(160)) }
            launch { ghost.animateTo(1f, tween(200)) }
            launch { framed.animateTo(1f, tween(120)) }
            // A zoom the user chose stays.
            if (ownZoom) handOver() else glide(seenZoom, 300)
        }
    }

    fun cancelCoach() { send(CoachEvent.Cancel); relax() }

    private fun relax() {
        job?.cancel()
        job = scope.launch {
            launch { scan.animateTo(0f, tween(160)) }
            launch { ghost.animateTo(0f, tween(160)) }
            launch { closed.animateTo(0f, tween(200)) }
            launch { framed.animateTo(0f, spring(1f, 380f)) }
            if (!ownZoom) glide(seenZoom, 300)
            pan = if (live) Offset.Zero else clamp(pan)
        }
    }

    /** Tap to focus and set brightness there; hold to keep both. */
    fun focusAt(at: Offset, lock: Boolean) {
        if (!live || camera?.status != CameraStatus.Running) return
        focus = FocusPoint(at, lock)
        camera.focus(at, lock)
        if (lock) haptics.play(Feel.Stop)
        holdFocus()
    }

    private fun holdFocus() {
        focusJob?.cancel()
        if (focus?.locked == false) focusJob = scope.launch { delay(FocusMs); focus = null }
    }

    fun unfocus() {
        focusJob?.cancel()
        if (focus != null) { focus = null; camera?.release() }
    }

    private var dragged = 0f

    /** A finger moved over the view. With a focus point up it is the sun handle; over a sample scene it moves the scene. */
    fun drag(by: Offset) {
        val f = focus
        if (f == null) { dragged = 0f; lookThrough(by.x, by.y); return }
        val most = capabilities.manual.exposureSteps
        dragged -= by.y / (14 * density)
        val steps = dragged.toInt()
        if (steps == 0 || most == 0) return
        dragged -= steps
        val next = (f.step + steps).coerceIn(-most, most)
        if (next != f.step) { haptics.play(if (next == 0) Feel.Stop else Feel.Detent); focus = f.copy(step = next); holdFocus() }
    }

    /** The shutter always works, whatever the coach is doing. */
    fun press() {
        if (mode == Mode.Video) { if (recording) stopRecording() else startRecording(); return }
        if (countdown > 0) { timerJob?.cancel(); countdown = 0; return }
        if (timer == 0) { take(); return }
        timerJob = scope.launch {
            for (n in timer downTo 1) { countdown = n; haptics.play(Feel.Detent); delay(1000) }
            countdown = 0
            take()
        }
    }

    fun take() {
        val coached = coach.active
        asking = false
        if (coached) { job?.cancel(); send(CoachEvent.Shot) }
        val shape = aspect
        val real = live
        scope.launch {
            // First of all: this is the moment the user chose.
            val film = if (real) async(start = CoroutineStart.UNDISPATCHED) { camera?.shoot() } else null
            launch { blink.animateTo(1f, tween(55, easing = LinearEasing)); blink.animateTo(0f, tween(65, easing = LinearEasing)) }
            val seen = visible()
            val taken = seen?.let { Shot((shot?.number ?: 0) + 1, it.picture.asImageBitmap(), look.takeIf { !real }, if (real) Kept.Saving else Kept.Sample) }
            if (taken != null) {
                shot = taken
                launch { flight.snapTo(0f); flight.animateTo(1f, tween(320, easing = FastOutSlowInEasing)) }
            }
            val got = film?.await()
            // Only now: letting go earlier would zoom out before the picture is taken.
            if (coached && !coach.active) relax()
            if (real) {
                val saved = got?.let { store?.save(it, shape) }
                taken?.saved = saved
                taken?.kept = if (saved != null) Kept.Saved else Kept.Failed
                if (saved == null) tellLost()
            }
        }
    }

    private fun tellLost() {
        noteJob?.cancel()
        noteJob = scope.launch { lost = true; delay(5_000); lost = false }
    }

    /** Shows the newest photo in the gallery on the small button, also one from before the app was opened. */
    suspend fun recall() {
        val from = store ?: return
        val now = shot
        if (now?.kept == Kept.Saving || now?.kept == Kept.Sample) return
        val newest = from.latest()
        if (newest == now?.saved) return
        val picture = newest?.let { from.open(it, 480) }
        // A photo taken in the meantime is newer.
        if (shot !== now) return
        shot = if (newest == null || picture == null) null else Shot((now?.number ?: 0) + 1, picture.asImageBitmap(), null, Kept.Saved).apply { saved = newest }
        if (shot == null) viewing = false
    }

    suspend fun open(photo: Saved): Bitmap? = store?.open(photo, 1080)

    /** False if the phone would not let go of it. */
    suspend fun delete(old: Shot): Boolean {
        val file = old.saved
        if (file != null && store?.delete(file) != true) return false
        if (shot === old) { shot = null; viewing = false; recall() }
        return true
    }

    private fun startRecording() { seconds = 0; paused = false; tray = false; recording = true }
    private fun stopRecording() { recording = false; paused = false }
    fun tick() { seconds++ }

    fun choose(next: Mode) {
        if (next == mode) return
        timerJob?.cancel(); countdown = 0
        if (coach.active) cancelCoach()
        stopRecording()
        unfocus()
        val before = mode
        mode = next
        // Faces look better from a step back, so portrait starts at 2x where the phone can.
        val z = zoom
        if (next == Mode.Portrait && z.spec.stops.values.contains("2")) scope.launch { z.turnTo(z.spec.stops.entries.first { it.value == "2" }.key) }
        else if (before == Mode.Portrait) scope.launch { z.reset() }
    }

    /** The screen went away. Nothing may keep running, and a coach that missed the movement would point the wrong way. */
    fun away() {
        timerJob?.cancel(); countdown = 0
        stopRecording()
        torch = false
        unfocus()
        if (coach.active) cancelCoach()
    }

    fun flip() {
        if (coach.active) cancelCoach()
        unfocus()
        if (live) { torch = false; camera?.flip() } else nextScene()
    }

    fun nextScene() = use(SampleScene.entries[(scene.ordinal + 1) % SampleScene.entries.size])
    fun use(next: SampleScene) { if (coach.active) cancelCoach(); scene = next; pan = Offset.Zero }
    fun use(next: DeviceCapabilities?) { profile = next; fit() }

    /** Puts the finder straight into a state, with nothing left to animate. For the debug tools and screenshot tests. */
    suspend fun show(preset: Preset) = coroutineScope {
        job?.cancel(); timerJob?.cancel(); noteJob?.cancel()
        recording = false; paused = false; countdown = 0; coach = CoachState(); mode = Mode.Photo; pan = Offset.Zero; lost = false; asking = false
        zoom.jumpTo(zoom.spec.home)
        listOf(framed, ghost, closed, scan, gather, blink).forEach { it.snapTo(0f) }
        coachZoom.snapTo(1f); flight.snapTo(1f)
        seenAt = Offset.Zero; seenZoom = zoom.value; leftAt = zoom.value; seen = shown()
        // Over a real picture a made-up answer names nothing.
        val ideas = scene.ideas(sampleView()).map { if (live) it.copy(subject = null, tip = null) else it }
        val aim = aim(ideas[0])
        fun put(phase: CoachPhase) { coach = CoachState(phase, ideas) }
        when (preset) {
            Preset.Idle -> Unit
            Preset.Scanning -> { put(CoachPhase.Gathering); scan.snapTo(1f); gather.snapTo(.7f) }
            Preset.Guiding -> { put(CoachPhase.Guiding); framed.snapTo(1f); ghost.snapTo(1f) }
            Preset.Almost -> { put(CoachPhase.Almost); framed.snapTo(1f); ghost.snapTo(1f); pan = aim * .74f }
            Preset.Merged, Preset.Ready -> {
                put(if (preset == Preset.Ready) CoachPhase.Ready else CoachPhase.Merged)
                framed.snapTo(1f); closed.snapTo(1f); pan = aim
                if (preset == Preset.Ready) { zoom.follow(wantedZoom(ideas[0])); leftAt = zoom.value }
            }
            Preset.Lost -> {
                put(CoachPhase.Lost); framed.snapTo(1f); ghost.snapTo(1f)
                pan = Offset(-sign(aim.x), -sign(aim.y)) * 400f
                if (!live) pan = clamp(pan)
            }
            Preset.AlreadyGood -> {
                coach = CoachState(CoachPhase.Ready, listOf(CoachTarget(.5f, .5f, 1f, ideas[0].subject, if (live) null else "Hold still, the light is soft", good = true)))
                framed.snapTo(1f); closed.snapTo(1f)
            }
            Preset.FirstUse -> asking = true
            Preset.TimedOut -> coach = CoachState(CoachPhase.TimedOut)
            Preset.SlowDown -> coach = CoachState(CoachPhase.SlowDown)
            Preset.SwitchedOff -> coach = CoachState(CoachPhase.SwitchedOff)
            Preset.NothingFound -> coach = CoachState(CoachPhase.NothingFound, note = "Turn towards the window")
            Preset.Offline -> coach = CoachState(CoachPhase.Offline)
            Preset.LimitReached -> coach = CoachState(CoachPhase.LimitReached, note = "tomorrow at 9:00")
            Preset.Failed -> coach = CoachState(CoachPhase.Failed)
            Preset.Recording -> { mode = Mode.Video; recording = true; seconds = 12 }
            Preset.Night -> mode = Mode.Night
            Preset.Portrait -> mode = Mode.Portrait
            Preset.Pro -> mode = Mode.Pro
        }
    }
}
