package io.github.zyvrae.aicam.screen.finder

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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import io.github.zyvrae.aicam.coach.CoachEvent
import io.github.zyvrae.aicam.coach.CoachPhase
import io.github.zyvrae.aicam.coach.CoachState
import io.github.zyvrae.aicam.coach.directionWords
import io.github.zyvrae.aicam.coach.on
import io.github.zyvrae.aicam.control.RingSpec
import io.github.zyvrae.aicam.control.RingState
import io.github.zyvrae.aicam.design.Feel
import io.github.zyvrae.aicam.design.Glow
import io.github.zyvrae.aicam.design.Haptics
import io.github.zyvrae.aicam.design.Icon
import io.github.zyvrae.aicam.engine.CoachEngine
import io.github.zyvrae.aicam.engine.DeviceCapabilities
import io.github.zyvrae.aicam.engine.fake.SampleScene
import io.github.zyvrae.aicam.engine.fake.SceneHeight
import io.github.zyvrae.aicam.engine.fake.SceneWidth
import io.github.zyvrae.aicam.engine.fake.ScriptedCoach
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign

enum class Mode(val title: String) { Photo("Photo"), Video("Video") }

enum class Flash(val icon: Icon, val spoken: String) {
    Off(Icon.FlashOff, "Flash off"), Auto(Icon.FlashAuto, "Flash automatic"), On(Icon.Flash, "Flash on")
}

/** [portrait] is width over height with the phone upright. */
enum class Ratio(val title: String, val portrait: Float) { Classic("3:4", 3f / 4), Tall("9:16", 9f / 16), Square("1:1", 1f), Full("Full", 9f / 20) }

/** What a photo framed, in scene units. Kept in memory only. */
data class Shot(val number: Int, val scene: SampleScene, val centre: Offset, val size: Size)

/** The states the user signs off, and the ones the debug tools can jump to. */
enum class Preset { Idle, Scanning, Guiding, Almost, Ready, Recording }

private const val Fill = .94f

@Stable
class FinderState(private val scope: CoroutineScope, private val haptics: Haptics, scene: SampleScene = SampleScene.Dusk, coachEngine: CoachEngine? = null) {
    var scene by mutableStateOf(scene); private set
    var capabilities by mutableStateOf(DeviceCapabilities.ThreeLenses); private set
    var zoom by mutableStateOf(zoomRing()); private set
    var coach by mutableStateOf(CoachState()); private set
    var mode by mutableStateOf(Mode.Photo); private set
    var flash by mutableStateOf(Flash.Off)
    var timer by mutableIntStateOf(0)
    var ratio by mutableStateOf(Ratio.Classic)
    var look by mutableStateOf<String?>(null)
    var recording by mutableStateOf(false); private set
    var paused by mutableStateOf(false)
    var seconds by mutableIntStateOf(0); private set
    var countdown by mutableIntStateOf(0); private set
    var shot by mutableStateOf<Shot?>(null); private set

    // Read while drawing, never while composing.
    /** Scene point behind the middle of the finder, from the scene's own middle. */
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

    private val engine: CoachEngine = coachEngine ?: ScriptedCoach { this.scene }
    private var job: Job? = null
    private var timerJob: Job? = null

    val glow by derivedStateOf {
        when {
            recording -> Glow.Ember
            coach.active -> Glow.Orchid
            mode == Mode.Video -> Glow.Indigo
            else -> Glow.Graphite
        }
    }

    private fun zoomRing() = RingState(RingSpec.zoom(capabilities.lenses, capabilities.maxZoom))

    /** Pixels per scene unit. */
    fun scale(size: Size = viewSize): Float = baseScale(size) * zoom.value * coachZoom.value

    private fun baseScale(s: Size) = max(s.width / 396f, s.height / if (s.width > s.height) 396f else 528f)

    /** The coach's crop in scene units, in the shape of the finder. */
    fun crop(size: Size = viewSize): Size {
        val side = (coach.target?.size ?: 212f) * if (size.width > size.height) .78f else 1f
        if (size.minDimension <= 0f) return Size(side, side)
        val aspect = size.width / size.height
        return if (aspect < 1) Size(side, side / aspect) else Size(side * aspect, side)
    }

    /** From the fixed frame to the ghost, in pixels. */
    fun gap(size: Size = viewSize): Offset {
        val t = coach.target ?: return Offset.Zero
        return (Offset(t.x - SceneWidth / 2, t.y - SceneHeight / 2) - pan) * scale(size)
    }

    fun distanceDp() = gap().getDistance() / density

    val direction by derivedStateOf { gap().let { directionWords(it.x, it.y) } }

    /** -1 to 1 for the closeness scale; 0 is merged. */
    fun closeness(): Float = gap().let { g -> hypot(g.x, g.y) / density / 170f * (if (g.x == 0f) 1f else sign(g.x)) }

    fun lookThrough(dx: Float, dy: Float) {
        if (coach.phase == CoachPhase.Merged || coach.phase == CoachPhase.Ready) return
        pan = clamp(pan - Offset(dx, dy) / scale().coerceAtLeast(.01f))
    }

    private fun clamp(p: Offset): Offset {
        val s = scale().coerceAtLeast(.01f)
        val x = max(0f, (SceneWidth - viewSize.width / s) / 2)
        val y = max(0f, (SceneHeight - viewSize.height / s) / 2)
        return Offset(p.x.coerceIn(-x, x), p.y.coerceIn(-y, y))
    }

    private fun send(event: CoachEvent) { coach = coach.on(event) }

    fun find() {
        if (coach.active) return
        send(CoachEvent.Find)
        job?.cancel()
        job = scope.launch {
            gather.snapTo(0f); closed.snapTo(0f)
            launch { scan.animateTo(1f, tween(300)) }
            launch { zoom.reset() }
            val target = engine.find()
            send(CoachEvent.Found(target))
            gather.animateTo(1f, tween(520, easing = FastOutSlowInEasing))
            send(CoachEvent.Gathered)
            launch { scan.animateTo(0f, tween(260)) }
            launch { ghost.animateTo(1f, tween(260)) }
            framed.animateTo(1f, spring(1f, 380f))
        }
    }

    /** Called whenever the picture moves while the two frames are apart. */
    fun moved() {
        if (!coach.aligning || viewSize == Size.Zero) return
        send(CoachEvent.Distance(distanceDp()))
        if (coach.phase == CoachPhase.Merged) merge()
    }

    private fun merge() {
        haptics.play(Feel.Merged)
        job?.cancel()
        job = scope.launch {
            val t = coach.target ?: return@launch
            val from = pan
            val to = Offset(t.x - SceneWidth / 2, t.y - SceneHeight / 2)
            launch { framed.animateTo(1f, tween(120)) }
            launch { ghost.animateTo(0f, tween(180)) }
            launch { closed.animateTo(1f, tween(180)) }
            animate(0f, 1f, animationSpec = tween(140)) { v, _ -> pan = lerp(from, to, v) }
            coachZoom.animateTo(fillZoom(), tween(420, easing = FastOutSlowInEasing))
            send(CoachEvent.Zoomed)
        }
    }

    private fun fillZoom() = viewSize.width / (crop().width * baseScale(viewSize) * zoom.value) * Fill

    fun cancelCoach() { send(CoachEvent.Cancel); relax() }

    private fun relax() {
        job?.cancel()
        job = scope.launch {
            launch { scan.animateTo(0f, tween(160)) }
            launch { ghost.animateTo(0f, tween(160)) }
            launch { closed.animateTo(0f, tween(200)) }
            launch { framed.animateTo(0f, spring(1f, 380f)) }
            coachZoom.animateTo(1f, spring(1f, 380f))
            pan = clamp(pan)
        }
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
        val s = scale().coerceAtLeast(.01f)
        shot = Shot(
            (shot?.number ?: 0) + 1,
            scene, Offset(SceneWidth / 2, SceneHeight / 2) + pan,
            Size(min(viewSize.width / s, SceneWidth), min(viewSize.height / s, SceneHeight)),
        )
        scope.launch {
            flight.snapTo(0f)
            blink.animateTo(1f, tween(55, easing = LinearEasing))
            if (coach.active) { send(CoachEvent.Shot); relax() }
            launch { flight.animateTo(1f, tween(320, easing = FastOutSlowInEasing)) }
            blink.animateTo(0f, tween(65, easing = LinearEasing))
        }
    }

    private fun startRecording() { seconds = 0; paused = false; recording = true }
    private fun stopRecording() { recording = false; paused = false }
    fun tick() { seconds++ }

    fun choose(next: Mode) {
        if (next == mode) return
        timerJob?.cancel(); countdown = 0
        if (coach.active) cancelCoach()
        stopRecording()
        mode = next
    }

    fun nextScene() = use(SampleScene.entries[(scene.ordinal + 1) % SampleScene.entries.size])
    fun use(next: SampleScene) { if (coach.active) cancelCoach(); scene = next; pan = Offset.Zero }
    fun use(next: DeviceCapabilities) { capabilities = next; zoom = zoomRing() }

    /** Puts the finder straight into a state, with nothing left to animate. For the debug tools and screenshot tests. */
    suspend fun show(preset: Preset) = coroutineScope {
        job?.cancel(); timerJob?.cancel()
        recording = false; paused = false; countdown = 0; coach = CoachState(); mode = Mode.Photo; pan = Offset.Zero
        zoom.jumpTo(zoom.spec.home)
        listOf(framed, ghost, closed, scan, gather, blink).forEach { it.snapTo(0f) }
        coachZoom.snapTo(1f); flight.snapTo(1f)
        val target = scene.target
        when (preset) {
            Preset.Idle -> Unit
            Preset.Scanning -> { coach = CoachState(CoachPhase.Gathering, target); scan.snapTo(1f); gather.snapTo(.7f) }
            Preset.Guiding -> { coach = CoachState(CoachPhase.Guiding, target); framed.snapTo(1f); ghost.snapTo(1f) }
            Preset.Almost -> {
                coach = CoachState(CoachPhase.Almost, target); framed.snapTo(1f); ghost.snapTo(1f)
                pan = Offset(target.x - SceneWidth / 2, target.y - SceneHeight / 2) * .74f
            }
            Preset.Ready -> {
                coach = CoachState(CoachPhase.Ready, target); framed.snapTo(1f); closed.snapTo(1f)
                pan = Offset(target.x - SceneWidth / 2, target.y - SceneHeight / 2)
                coachZoom.snapTo(fillZoom())
            }
            Preset.Recording -> { mode = Mode.Video; recording = true; seconds = 12 }
        }
    }
}
