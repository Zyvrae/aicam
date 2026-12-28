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
import io.github.zyvrae.aicam.engine.finish.Suggestion
import io.github.zyvrae.aicam.engine.finish.Merge
import io.github.zyvrae.aicam.engine.live.glance
import io.github.zyvrae.aicam.engine.LumaGrid
import io.github.zyvrae.aicam.coach.fireworks
import io.github.zyvrae.aicam.coach.PeoplePick
import io.github.zyvrae.aicam.coach.Party
import io.github.zyvrae.aicam.coach.Pick
import io.github.zyvrae.aicam.coach.Best
import io.github.zyvrae.aicam.coach.BurstWatch
import io.github.zyvrae.aicam.coach.CoachEvent
import io.github.zyvrae.aicam.coach.Command
import io.github.zyvrae.aicam.coach.LongestWish
import io.github.zyvrae.aicam.coach.checked
import io.github.zyvrae.aicam.coach.understand
import io.github.zyvrae.aicam.coach.wishOf
import io.github.zyvrae.aicam.engine.Ears
import io.github.zyvrae.aicam.engine.Heard
import io.github.zyvrae.aicam.engine.phoneReport
import io.github.zyvrae.aicam.coach.AutoShutter
import io.github.zyvrae.aicam.coach.Burst
import io.github.zyvrae.aicam.coach.CoachPhase
import io.github.zyvrae.aicam.coach.CoachResult
import io.github.zyvrae.aicam.coach.CoachState
import io.github.zyvrae.aicam.coach.CoachTarget
import io.github.zyvrae.aicam.coach.CoachTuning
import io.github.zyvrae.aicam.coach.Face
import io.github.zyvrae.aicam.coach.FaceTracker
import io.github.zyvrae.aicam.coach.Framings
import io.github.zyvrae.aicam.coach.Interest
import io.github.zyvrae.aicam.coach.PeopleFraming
import io.github.zyvrae.aicam.coach.SameView
import io.github.zyvrae.aicam.engine.finish.LookBook
import io.github.zyvrae.aicam.engine.live.BitmapPixels
import io.github.zyvrae.aicam.coach.StepCloser
import io.github.zyvrae.aicam.coach.allowedZoom
import io.github.zyvrae.aicam.coach.PeopleLight
import io.github.zyvrae.aicam.coach.PeoplePlan
import io.github.zyvrae.aicam.coach.Part
import io.github.zyvrae.aicam.coach.ShotJudge
import io.github.zyvrae.aicam.coach.ShotScore
import io.github.zyvrae.aicam.coach.framingOf
import io.github.zyvrae.aicam.coach.peopleTip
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
import io.github.zyvrae.aicam.engine.FaceEngine
import io.github.zyvrae.aicam.engine.FaceFrame
import io.github.zyvrae.aicam.engine.Film
import io.github.zyvrae.aicam.engine.Frame
import io.github.zyvrae.aicam.engine.Keep
import io.github.zyvrae.aicam.engine.NoKeep
import io.github.zyvrae.aicam.engine.Note
import io.github.zyvrae.aicam.engine.finish.Edit
import io.github.zyvrae.aicam.engine.Glimpse
import io.github.zyvrae.aicam.engine.LiveShape
import io.github.zyvrae.aicam.engine.LongLens
import io.github.zyvrae.aicam.engine.Manual
import io.github.zyvrae.aicam.engine.Memory
import io.github.zyvrae.aicam.engine.More
import io.github.zyvrae.aicam.engine.NotSaved
import io.github.zyvrae.aicam.engine.PhotoStore
import io.github.zyvrae.aicam.engine.Saved
import io.github.zyvrae.aicam.engine.Shown
import io.github.zyvrae.aicam.engine.Shapes
import io.github.zyvrae.aicam.engine.Shape
import io.github.zyvrae.aicam.engine.Times
import io.github.zyvrae.aicam.engine.fake.SampleScene
import io.github.zyvrae.aicam.engine.fake.SceneHeight
import io.github.zyvrae.aicam.engine.fake.SceneWidth
import io.github.zyvrae.aicam.engine.fake.ScriptedCoach
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.CompletableJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import io.github.zyvrae.aicam.engine.live.outline
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sqrt
import kotlin.math.tan

enum class Mode(val title: String) {
    Night("Night"), Portrait("Portrait"), Photo("Photo"), /** "Auto photos": good moments by themselves. */ Auto("Auto"), Video("Video"), Pro("Pro");

    val coached get() = this == Photo || this == Night
}

private const val HoldStill = "Hold still"
/** Auto photos ends by itself after this. */
private const val PartyMs = 30 * 60_000L

/** [portrait] is width over height with the phone upright. */
enum class Ratio(val title: String, val portrait: Float) { Classic("3:4", 3f / 4), Tall("9:16", 9f / 16), Square("1:1", 1f), /** The whole screen, whatever its shape is. The view's own size says which. */ Full("Full", 9f / 20) }

enum class Kept {
    /** Of a sample scene: only in memory. */
    Sample,
    /** The camera is done, the finished photo not yet. */
    Finishing,
    /** Finished and safe in the app, but not in the phone's gallery. */
    Waiting,
    Saving, Saved, Failed,
}

/** The newest photo. [picture] is a preview frame for the small button, until the finished photo takes its place. */
@Stable
class Shot(val number: Int, picture: ImageBitmap, val look: String?, kept: Kept) {
    var picture by mutableStateOf(picture)
    var kept by mutableStateOf(kept)
    var frame by mutableStateOf<Frame?>(null)
    var saved by mutableStateOf<Saved?>(null)
}

/** One page of the gallery. A photo from before build 5 has no [frame], and one that waits has no [saved]. */
data class Item(val frame: Frame?, val saved: Saved?) { val key get() = frame?.id ?: saved.toString() }

/** A photo that is not safe yet, and why. [again] tries with this very photo. Null if the camera gave none. */
class Trouble(val reason: NotSaved, val again: (() -> Unit)?)

/** Saying or typing what you want. */
sealed interface Talk {
    /** That the voice may go to the provider of the phone's speech service. Once. */
    data object Telling : Talk
    data class Listening(val words: String) : Talk
    data class Editing(val text: String, val note: String? = null) : Talk
}

/** The black and white Look. */
const val Mono = "Pepper"

/** Where the user tapped, in pixels of the view, and how many exposure steps they have added there. */
data class FocusPoint(val at: Offset, val locked: Boolean, val step: Int = 0)

/** The states the user signs off, and the ones the debug tools can jump to. */
enum class Preset { Idle, Scanning, Guiding, Almost, Merged, Ready, Lost, NothingFound, Offline, LimitReached, Failed, TimedOut, SlowDown, SwitchedOff, AlreadyGood, FirstUse, Recording, Night, Portrait, Pro, Party }

/** The camera needs a moment to arrive at a new zoom. A picture before that shows something else. */
private const val ZoomSettlesMs = 250L
/** The finder at 1x shows this much of the scene. The live picture is measured with the same units. */
private const val ViewShort = 396f
private const val ViewLong = 528f
private const val MessageMs = 7_000L
private const val FocusMs = 5_000L
/** A better frame must be there this long before it is shown, and a worse one this long before it counts. */
private const val AppearMs = 500L
private const val WorseMs = 900L
/** An unchanged view keeps its answer this long. */
private const val SameForMs = 180_000L
private const val GoneMs = 1_200L
private const val SpotMs = 10_000L
private const val ThumbSide = 720 // As `screen.jpg` in Roll.

@Stable
class FinderState(
    private val scope: CoroutineScope, private val haptics: Haptics, scene: SampleScene = SampleScene.Dusk,
    private val coachEngine: CoachEngine? = null, val camera: CameraEngine? = null, private val now: () -> Long = SystemClock::uptimeMillis,
    private val store: PhotoStore? = null, private val memory: Memory = Memory.Short(),
    private val faceEngine: FaceEngine? = null, private val ears: Ears? = null,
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
    /** The photo the gallery opens on. Null for the newest. */
    var start: String? = null
    /** The gallery is open. */
    var viewing by mutableStateOf(false)
    var settings by mutableStateOf(false)
    /** The finished photo that was just taken, waiting for Save or Delete. It is safe in the app all the while. */
    var review by mutableStateOf<String?>(null); private set
    var saveAll by mutableStateOf(memory.saveAll); private set
    /** Everything in our album, newest first. */
    var photos by mutableStateOf<List<Saved>>(emptyList()); private set
    /** Every photo whose original is still here, newest first. */
    var frames by mutableStateOf<List<Frame>>(emptyList()); private set
    /** Photos nobody has decided about. */
    val waiting by derivedStateOf { frames.filter { it.saved == null } }
    /** What the gallery shows: first what waits, then the album. */
    val items by derivedStateOf { val by = frames.associateBy { it.saved }; waiting.map { Item(it, null) } + photos.map { Item(by[it.uri], it) } }
    var focus by mutableStateOf<FocusPoint?>(null); private set
    /** What the user asked for in words. Goes with every scan until it is cleared. */
    var wish by mutableStateOf<String?>(null); private set
    /** The wish that went with the scan on screen. */
    private var wished: String? = null
    /** The panel for saying or typing something. Null when it is closed. */
    var talk by mutableStateOf<Talk?>(null); private set
    val canHear get() = ears?.able == true
    /** A photo could not be saved. Stays until the user tries again or lets it go. */
    var trouble by mutableStateOf<Trouble?>(null); private set
    /** Good news, for a few seconds. */
    var said by mutableStateOf<String?>(null); private set
    /** Waiting for the user to agree that a scan sends a picture. */
    var asking by mutableStateOf(false); private set
    var autoZoom by mutableStateOf(memory.autoZoom); private set
    var autoShutter by mutableStateOf(memory.autoShutter); private set
    /** Scans left today, or null before the first scan of the day. */
    var scansLeft by mutableStateOf(memory.left.takeIf { memory.leftDay == today() }); private set

    var tray by mutableStateOf(false)
    var grid by mutableStateOf(false)
    var levelOn by mutableStateOf(false)
    var histogram by mutableStateOf(false)
    var sixty by mutableStateOf(false)
    var steady by mutableStateOf(false)
    /** The moving lens, for photos. */
    var steadyLens by mutableStateOf(true)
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
    /** The last answer and the view it was about. Only in memory, and never the picture's own colours or shapes in detail. */
    private class Scanned(val sight: SameView, val asked: CoachFrame, val answer: CoachResult, val at: Long)
    private var scanned: Scanned? = null
    /** What the scan said the picture shows and how it feels. */
    private var feel: Pair<String?, String?> = null to null
    private var seenZoom = 1f
    private var seen = Size(ViewShort, ViewLong)
    /** Where the coach left the ring. If it is somewhere else now, the user turned it, and their zoom wins. */
    private var leftAt by mutableFloatStateOf(1f)
    /** The zoom before the coach came, which it leaves behind when it goes. */
    private var baseZoom = 1f

    // People. Found on this phone, kept only while they are in view.
    /** The faces followed now, as shares of the view. Changes several times a second: read it while drawing. */
    var faces by mutableStateOf<List<Face>>(emptyList()); private set
    val anyone by derivedStateOf { faces.isNotEmpty() }
    private var facesPan = Offset.Zero
    private var facesZoom = 1f
    private val tracker = FaceTracker()
    private var light = PeopleLight(capabilities.manual.exposureStep)
    private var lift by mutableIntStateOf(0)
    private var subject: Int? = null
    /** What the user tapped that is not a face, in scene units. */
    private var spot by mutableStateOf<Offset?>(null)
    private var spotSince = 0L
    private var plan = PeoplePlan.None
    private var drifting by mutableStateOf<List<CoachTarget>>(emptyList())
    private var planAt = -10_000L
    private var wantSince = -1L
    private var worseSince = -1L
    private var goneSince = -1L
    private var otherSince = -1L
    private var lastSeen = -10_000L
    /** How things were when the user said no, or took the photo. The coach is quiet until that changes. */
    private var quiet: Framing? = null
    private class Framing(val pan: Offset, val people: List<Offset>, val width: Float)
    /** The one thing to do now, when no frame is shown. */
    var hint by mutableStateOf<String?>(null); private set
    private var framedWell by mutableStateOf(false)
    /** The people stand well as they are, and coming closer would be a second good photo. */
    var closer by mutableStateOf(false); private set
    /** For the debug display. */
    var lastFaces by mutableStateOf<FaceFrame?>(null); private set

    private val auto = AutoShutter()
    private var taking by mutableIntStateOf(0)
    /** A photo is being taken or put away. */
    val busy get() = taking > 0 || saving.isNotEmpty()
    /** The ring around the shutter, 0 to 1. Read while drawing. */
    var autoFill by mutableFloatStateOf(0f); private set
    val filling by derivedStateOf { autoFill > 0f }
    private var speed = 0f
    private val judge = ShotJudge()
    private var beside = 0f
    /** How good the photo would be now. */
    private var score: ShotScore? = null
    private var scoreAt = -10_000L
    private var lacks: Part? = null
    private var lacksSince = 0L
    /** The one thing a good shot still needs. Changes only when it lasts, so words do not flicker. */
    var missing by mutableStateOf<Part?>(null); private set
    /** The score is high. The only time the app says "good shot". */
    var goodShot by mutableStateOf(false); private set
    /** The view the last photo was taken of. Until it clearly changes, no other photo is taken by itself. */
    private var taken by mutableStateOf<Framing?>(null)
    private var changedSince = -1L
    private var lean: Float? = null
    private var rise: Float? = null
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
                // It needs a real camera.
                Mode.Auto -> live
                else -> true
            }
        }
    }

    val glow by derivedStateOf {
        when {
            recording || partyOn -> Glow.Ember
            coach.active && !coach.phase.message -> Glow.Orchid
            mode == Mode.Video || mode == Mode.Pro -> Glow.Indigo
            else -> Glow.Graphite
        }
    }

    /** What the camera should be set to now. */
    val manual: Manual get() = when (mode) {
        Mode.Pro -> pro.manual
        // The camera would make a black sky grey and burn the burst. One fixed light, and the focus far away.
        Mode.Auto -> if (partyOn && party == Party.Fireworks) sparkLight() else Manual(steadyPhoto = steadyLens.takeIf { capabilities.steadyPhoto })
        Mode.Video -> Manual(frameRate = if (sixty && 60 in capabilities.frameRates) 60 else 30, steady = steady && capabilities.steadyVideo)
        else -> Manual(steadyPhoto = steadyLens.takeIf { capabilities.steadyPhoto })
    }
    val exposureStep: Int get() = focus?.step ?: if (partyOn && party == Party.Fireworks) { if (sparkLight().exposure) 0 else -(2 / capabilities.manual.exposureStep.coerceAtLeast(.05f)).roundToInt().coerceAtMost(capabilities.manual.exposureSteps) } else if (mode == Mode.Pro) pro.exposureStep else lift

    /** Faces matter in these modes, while the camera is what the user looks at. */
    val seesPeople by derivedStateOf { live && camera?.status == CameraStatus.Running && (mode.coached || mode == Mode.Portrait || mode == Mode.Auto && party == Party.People) && !viewing && !settings && review == null && talk == null }
    /** The phone's movement counts: something in the scene is being followed. */
    val watching by derivedStateOf { coach.active && !coach.phase.message || live && (anyone || spot != null || autoShutter && taken != null) }
    /** The photo may be taken by itself as soon as the phone is held still. */
    val autoArmed by derivedStateOf {
        autoShutter && seesPeople && mode.coached && timer == 0 && !tray && !asking && taking == 0 && trouble == null && taken == null &&
            (coach.phase == CoachPhase.Ready || coach.phase == CoachPhase.Idle && framedWell)
    }

    /** Whether this phone's pictures come out in the right shape. */
    private val shapes = Shapes({ memory.shapes }, { memory.shapes = it }, { memory.ownShapes }) { memory.ownShapes = it }
    /** How long things take on this phone, for the phone report. */
    val times = Times()
    init {
        store?.times = times
        store?.open = { review ?: looking.takeIf { viewing } }
        store?.shooting = { shooting }
        store?.natural = { softly }
    }
    /** The photo on the gallery's page. It is finished before the others. */
    @Volatile var looking: String? = null
    /** Read from other threads. */
    @Volatile private var shooting = false
    private val liveShape = LiveShape()
    /** The live picture has not been checked against the phone's turning yet. */
    var checksShape by mutableStateOf(false); private set

    /** Looks at the live picture itself until its shape is known, once for each camera and its sizes. */
    fun watchShape() {
        val c = camera ?: return
        val s = c.source
        checksShape = live && s != null && capabilities.gyroscope && shapes.live(s.camera, s.setup) == null
        liveShape.reset()
        c.outlines = if (!checksShape) null else { g -> liveShape.frame(g) }
    }

    /** As [turned], but only for [watchShape]. */
    fun checkShape(yaw: Float, pitch: Float, at: Long) {
        if (!checksShape) return
        liveShape.turned(yaw, pitch, at)
        if (now() - shapeAsked < 500) return
        shapeAsked = now()
        val s = camera?.source ?: return
        val v = liveShape.wide() ?: return
        shapes.liveIs(s.camera, s.setup, Shapes.turned(v, viewSize.width <= viewSize.height))
        watchShape()
        scope.launch { settle() }
    }
    private var shapeAsked = 0L

    /**
     * Finds out whether photos come out in the right shape before the user needs one: a test photo beside the live picture, again and again
     * until it is sure, for each camera, setup and lens in use. No test photo is ever kept or shown, and the camera never starts again for it.
     */
    suspend fun prove() {
        val c = camera ?: return
        var tries = 0; var last: String? = null
        while (true) {
            val s = c.source
            // Photos that are as wide as the live picture wait for the turning of the phone. More of them would not help.
            val known = s == null || shapes.proven(s) != null || shapes.alike(shapes.name(s))
            val here = s?.let(shapes::name)
            if (here != last) { last = here; tries = 0 }
            if (frames.any { it.note.shape?.waits == true }) settle()
            if (known || !live || c.status != CameraStatus.Running || viewing || settings || taking > 0 || countdown > 0 || recording || coach.active && !coach.phase.tracking) { delay(if (known) 1_000 else 300); continue }
            // A plain wall proves nothing, so the pauses get longer. A new view helps more than another photo of the same.
            delay(minOf(250L + tries * 350L, 5_000L))
            if (taking > 0) continue
            val film = c.probe()
            tries++
            val from = film?.from ?: continue
            withContext(Dispatchers.Default) { shapes.judge(outline(film), film.seen, from) }
            settle()
        }
    }

    /** On a camera known to stretch its 4:3 photos, 9:16 and Full use the sensor's own 16:9 size. Asked when the user chooses a shape or the camera starts, never in between. */
    suspend fun chooseSize() {
        val c = camera ?: return
        val s = c.source ?: return
        c.tall((ratio == Ratio.Tall || ratio == Ratio.Full) && shapes.wantsTall(s.camera, s.lens))
    }

    /** Photos that were taken before their shape was known get it now. */
    private suspend fun settle() {
        for (id in frames.map { it.id }) {
            // As it is now: the user may have chosen or deleted while another one was at work.
            val f = current(id)?.takeIf { it.note.shape?.waits == true && it.id !in working && it.id !in saving } ?: continue
            val next = shaped(f)
            if (next != null) {
                if (next.raw) finish(f.id, shot?.takeIf { it.frame?.id == f.id })
                renew(f, next)
            }
            // The copy in the gallery had the wrong shape.
            current(f.id)?.let { c -> if (f.saved != null && next != null && next.note.shape?.stretch != f.note.shape?.stretch || saveAll && f.saved == null && settled(c)) save(c) }
        }
    }

    /** The photo with its true shape, or null if that is still not known. */
    private suspend fun shaped(f: Frame): Frame? {
        val was = f.note.shape?.takeIf { it.waits } ?: return null
        val name = was.from ?: return null
        val v = shapes.proven(name, f.note.upright) ?: return null
        return reshape(f, Shape(v, null, true, was.sizes, name, chosen = shapes.chosen(name) != null))
    }
    private suspend fun reshape(f: Frame, to: Shape): Frame? {
        val next = store?.reshape(f, to) ?: return null
        frames = frames.map { if (it.id == f.id) next else it }
        shot?.takeIf { it.frame?.id == f.id }?.frame = next
        return next
    }

    /** Good enough for the phone's gallery without a question. A shape that may still turn out wrong waits, unless this phone has no way to tell. */
    private fun settled(f: Frame) = f.note.shape.let { s -> s?.waits != true || !capabilities.gyroscope && s.from?.let(shapes::alike) == true }

    /** The picture on the screen follows a new shape. */
    private suspend fun renew(before: Frame, now: Frame) {
        if (before.note.shape?.stretch == now.note.shape?.stretch) return
        val s = shot?.takeIf { it.frame?.id == now.id } ?: return
        store?.show(current(now.id) ?: return, ThumbSide)?.let { s.picture = it.asImageBitmap() }
    }

    // ---- "Photo shape", if the measuring is ever wrong ----

    /** The camera and lens a photo came from. Photos from before build 10 did not write it down, but their zoom tells. */
    private fun cameraOf(f: Frame): String = f.note.shape?.from ?: run {
        val front = f.note.lens == "front camera"
        val mode = f.note.way.orEmpty().let { w -> if ("HDR" in w) " hdr" else if ("Night" in w) " night" else if ("Auto" in w) " auto" else "" }
        val lens = if (front) null else capabilities.lenses.sorted().lastOrNull { it <= f.note.zoom * 1.02f }
        "${if (front) "front" else "back"}$mode||${"%.1fx".format(java.util.Locale.ROOT, lens ?: 1f)}"
    }
    private fun sameCamera(a: String, b: String) = shapes.lensOf(a) == shapes.lensOf(b)

    /** Goes up with every choice, as what was chosen lies elsewhere. */
    private var choices by mutableStateOf(0)
    /** How much too wide the user says photos like [f] are, as [f] is held, or null if they said nothing. */
    fun chosenShape(f: Frame): Float? { choices; return shapes.chosen(cameraOf(f))?.let { Shapes.turned(it, f.note.upright) } }

    /**
     * The user says how much too wide [f] came out of the camera, or takes that back with null. It counts from now on for that camera and lens, for
     * all their photos that are not saved, and for [f] itself.
     */
    fun chooseShape(f: Frame, v: Float?) {
        val camera = cameraOf(f)
        shapes.choose(camera, v?.let { Shapes.turned(it, f.note.upright) })
        val turn = ++choices
        scope.launch {
            for (id in frames.filter { it.id == f.id || it.saved == null && sameCamera(cameraOf(it), camera) }.map { it.id }) {
                // One that is being finished or saved right now comes after that.
                working[id]?.join()
                while (id in saving) delay(50)
                if (turn != choices) return@launch
                val one = current(id) ?: continue
                val was = one.note.shape
                // Without a choice, what the photo said about itself counts first.
                val to = if (shapes.chosen(camera) != null) shapes.proven(camera, one.note.upright) else was?.measured ?: shapes.proven(was?.from ?: camera, one.note.upright)
                val next = reshape(one, Shape(to ?: 1f, was?.measured, to != null, was?.sizes, was?.from, to == null && was?.from != null, shapes.chosen(camera) != null)) ?: continue
                renew(one, next)
                if (next.raw) { val done = Job(); working[id] = done; try { finish(id, shot?.takeIf { it.frame?.id == id }) } finally { working -= id; done.complete() } }
                // Its copy in the phone's gallery follows, where the user wants all photos there.
                if (saveAll) current(id)?.takeIf(::settled)?.let(::save)
            }
        }
    }
    /** The photo exactly as wide as the camera sent it, to choose by. */
    suspend fun unshaped(f: Frame, side: Int): Bitmap? = store?.original(f, side)?.let { b ->
        val s = current(f.id)?.note?.shape?.stretch ?: 1f
        // By height, so that all three choices are equally high.
        if (s == 1f) b else Bitmap.createScaledBitmap(b, (b.width * s).roundToInt().coerceAtLeast(1), b.height, true)
    }
    /** The photo to choose by in the settings: the newest one that still has its original. */
    val sampleOfShape: Frame? get() = frames.firstOrNull { it.saved == null } ?: frames.firstOrNull()
    fun cameraName(f: Frame): String = cameraOf(f).let { n ->
        val c = n.substringBefore('|'); val lens = n.substringAfterLast('|').substringBefore('~')
        c.substringBefore(' ') + " camera" + (if (c.endsWith("hdr")) " with HDR" else if (c.endsWith("night")) " in Night" else if (c.endsWith("auto")) " with the phone's own processing" else "") + (if (c.startsWith("front")) "" else if (lens.startsWith("no.")) ", lens $lens" else ", ${lens.replace(".0x", "x")} lens") + if (Shapes.Tall in n) ", 16:9 photos" else ""
    }

    private fun zoomRing() = RingState(RingSpec.zoom(capabilities.zoomMarks, capabilities.maxZoom))

    /** Call when [capabilities] may have changed: rebuilds the rings and leaves a mode this phone does not have. */
    fun fit() {
        if (fitted == capabilities) return
        fitted = capabilities
        zoom = zoomRing()
        pro = ProDials(capabilities.manual)
        light = PeopleLight(capabilities.manual.exposureStep); lift = 0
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
    private fun wantedZoom(t: CoachTarget): Float = if (autoZoom) max(seenZoom, allowed(seenZoom * t.zoom)) else seenZoom

    /** A sample scene is a drawing: there is no photo to spoil. */
    private fun allowed(want: Float) = if (!live) min(want, capabilities.maxZoom) else allowedZoom(want, if (camera?.front == true) listOf(1f) else capabilities.lenses, camera?.dim == true, capabilities.maxZoom)

    /** The idea wants to be closer than a good photo allows, so the user has to walk. */
    val tooFar by derivedStateOf { coach.phase == CoachPhase.Ready && autoZoom && live && aimed?.let { it.tip == StepCloser || seenZoom * it.zoom > wantedZoom(it) * 1.25f } == true }

    /** The user turned the ring or pinched since the coach last touched it. */
    val ownZoom get() = abs(zoom.value / leftAt - 1) > .01f

    /** The idea on screen. For people it is measured again several times a second, which is read only while drawing. */
    private val aimed: CoachTarget? get() = coach.target?.let { t -> if (coach.local) drifting.firstOrNull { it.subject == t.subject } ?: t else t }

    /** The coach's crop in scene units. It has the shape of the finder. */
    fun crop(): Size = aimed?.let { seen * (seenZoom / wantedZoom(it)) } ?: seen

    /** The middle of the coach's crop, in the same units as [pan]. */
    private fun aim(t: CoachTarget) = seenAt + Offset((t.x - .5f) * seen.width, (t.y - .5f) * seen.height)

    /** From the fixed frame to the ghost, in pixels. */
    fun gap(size: Size = viewSize): Offset = aimed?.let { (aim(it) - pan) * scale(size) } ?: Offset.Zero

    /**
     * How far off the phone points, measured in the view the coach saw, so zooming does not change it. A close shot
     * counts more, because the same slip moves it further in the photo.
     */
    fun distanceDp(): Float {
        val t = aimed ?: return 0f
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
        val t = aimed ?: return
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

    /** Pixels of a photo that shows [shape] cut from a full one. */
    private fun cutTo(shape: Float, long: Float, short: Float) =
        if (shape < 1) min(short, long * shape) to min(long, short / shape) else min(long, short * shape) to min(short, long / shape)

    /** How much closer the people rules may go for [want]: never past what leaves a good photo, nor over a zoom the user chose. */
    private fun reach(want: Float): Float = if (!autoZoom || ownZoom) 1f else max(1f, allowed(zoom.value * want) / zoom.value)

    /** What the coach needs to know about the camera, for a picture of [shape] taken at the zoom that is set. */
    private fun frame(picture: Bitmap, faces: List<Face>, people: Boolean, tap: Offset?): CoachFrame {
        if (!live) return CoachFrame(picture, false, autoZoom = autoZoom, most = capabilities.maxZoom / zoom.value, people = people, wish = wish)
        val shape = picture.width.toFloat() / picture.height
        // Photos are 4:3 and lose what the finder does not show, then what the zoom cuts away.
        fun left(long: Float, short: Float) = cutTo(shape, long, short)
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
            (allowed(capabilities.maxZoom) / z).coerceAtLeast(1f), lens, faces, tap, people, wish,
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
        if (coach.active && coach.phase != CoachPhase.Ready && !coach.phase.message && !coach.local) return
        if (!memory.told && !scripting && !alone) { asking = true; return }
        better?.cancel()
        tray = false
        taken = null
        // What the user tapped stays the subject, wherever the phone points by then.
        val tapped = spot ?: faces.firstOrNull { it.id == subject }?.let { facesPan + inScene(it.x, it.y, shown()) }
        unfocus()
        hint = null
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
                if (live && autoZoom && before > zoom.spec.valueAt(zoom.spec.home.toFloat()) * 1.01f) delay(ZoomSettlesMs)
            }
            leftAt = zoom.value
            seenZoom = zoom.value
            baseZoom = seenZoom
            seen = shown()
            // Right after opening or turning the camera round there is no picture yet. It comes within a moment.
            var glimpse = visible(); var tries = 0
            while (glimpse == null && live && tries++ < 25) { delay(100); glimpse = visible() }
            val tap = tapped?.takeIf { live && glimpse != null }?.let { it - trail.place(glimpse!!.at, pan) }
                ?.let { Offset(it.x / seen.width + .5f, it.y / seen.height + .5f) }?.takeIf { it.x in 0f..1f && it.y in 0f..1f }
            // The answer will be about this moment. Movement counts from here, also what came while the picture was on its way.
            if (glimpse != null && live) pan -= trail.start(glimpse.at, pan)
            seenAt = if (live) Offset.Zero else pan
            val asked = glimpse?.let {
                // Anyone at all in it? If the phone cannot say, the answer is yes.
                val found = if (live) lookFor(it.picture) else null
                wished = wish
                frame(it.picture, found.orEmpty().filter { f -> f.score >= FaceEngine.Sure }, found == null || found.isNotEmpty() || now() - lastSeen < 2_000, tap)
            }
            val pointed = asked != null && (asked.tap != null || asked.wish != null)
            // What the phone makes of the picture itself, on a small copy.
            val (sight, map) = if (asked == null || !live) null to null else withContext(Dispatchers.Default) {
                val p = asked.picture; val k = 256f / max(p.width, p.height)
                BitmapPixels(Bitmap.createScaledBitmap(p, max(1, (p.width * k).roundToInt()), max(1, (p.height * k).roundToInt()), true)).let { SameView.of(it) to Interest.of(it) }
            }
            // The same view again would only cost a scan and bring the same answer.
            val before = scanned?.takeIf { s ->
                asked != null && sight != null && !scripting && now() - s.at < SameForMs && s.asked.tap == null && asked.tap == null && s.asked.wish == asked.wish &&
                    s.asked.front == asked.front && s.asked.autoZoom == asked.autoZoom && s.asked.faces.size == asked.faces.size && s.sight like sight
            }
            /** The phone tries framings of its own for what the scan found, and everything is checked against the view the user has already. */
            fun checked(raw: CoachResult): CoachResult = if (asked == null || !live) raw else {
                val shape = asked.picture.width.toFloat() / asked.picture.height
                (if (raw is CoachResult.Found) CoachResult.Found(Framings.best(raw.ideas, asked.faces, shape, if (asked.autoZoom) asked.most ?: 1f else 1f, map, pointed)) else raw).checked(asked.faces, shape, asked = pointed)
            }
            spot = null
            val told = memory.told && !alone
            if (scripting || asked == null) {
                val raw = ask(asked)
                scanned = null
                (raw as? CoachResult.Found)?.ideas?.firstOrNull().let { feel = it?.scene to it?.mood }
                send(CoachEvent.Answered(checked(raw)))
                if (coach.phase.message) {
                    launch { scan.animateTo(0f, tween(260)) }
                    delay(MessageMs)
                    if (coach.phase.message) send(CoachEvent.Cancel)
                    return@launch
                }
                present(520)
                return@launch
            }
            // The phone's own answer comes first and needs nobody. The AI is asked at the same time.
            feel = null to null
            if (before == null && told) improve(asked, sight, ::checked)
            val known = (before?.answer as? CoachResult.Found)?.let { f -> f.ideas.firstOrNull().let { feel = it?.scene to it?.mood }; checked(f) as? CoachResult.Found }?.ideas?.takeIf { it.isNotEmpty() }
            if (before != null) say("Same view, no scan used", 2_200)
            val shape = asked.picture.width.toFloat() / asked.picture.height
            val own = known ?: withContext(Dispatchers.Default) { Framings.alone(asked.faces, shape, if (asked.autoZoom) asked.most ?: 1f else 1f, map, asked.tap?.let { it.x to it.y }) }
            quiet = null
            send(CoachEvent.Answered(CoachResult.Found(own)))
            present(260)
        }
    }

    /** What was found, drawn: the dots gather on it, then the two frames appear. */
    private suspend fun present(gathering: Int) = coroutineScope {
        gather.animateTo(1f, tween(gathering, easing = FastOutSlowInEasing))
        send(CoachEvent.Gathered)
        launch { scan.animateTo(0f, tween(260)) }
        if (coach.phase == CoachPhase.Merged) { merge(); return@coroutineScope }
        launch { ghost.animateTo(1f, tween(260)) }
        framed.animateTo(1f, spring(1f, 380f))
    }

    /** The user said no to sending pictures. The phone answers alone until the app is opened anew. */
    private var alone = false
    private var better: Job? = null
    /** The phone has shown its own framing, and the AI may still know a better one. */
    var improving by mutableStateOf(false); private set

    /** Asks the AI behind the phone's own answer. If one comes in time it takes its place. If not, nothing is lost and nothing is said. */
    private fun improve(asked: CoachFrame, sight: SameView?, checked: (CoachResult) -> CoachResult) {
        better = scope.launch {
            improving = true
            try {
                val raw = ask(asked)
                scanned = if (sight != null && (raw is CoachResult.Found || raw is CoachResult.NothingFound)) Scanned(sight, asked, raw, now()) else null
                coachEngine?.last?.left?.let { memory.left = it; memory.leftDay = today(); scansLeft = it }
                // The phone's own answer is never far away.
                while (coach.phase == CoachPhase.Scanning) delay(50)
                if (raw is CoachResult.LimitReached) say("No AI scans left. Try again ${raw.again}", 5_000)
                val ideas = (checked(raw) as? CoachResult.Found)?.ideas.orEmpty()
                if (ideas.isEmpty()) return@launch
                (raw as CoachResult.Found).ideas.first().let { feel = it.scene to it.mood }
                val was = coach.phase
                send(CoachEvent.Better(ideas))
                if (coach.phase == CoachPhase.Gathering && was != CoachPhase.Gathering) {
                    job?.cancel()
                    job = scope.launch {
                        launch { ghost.animateTo(0f, tween(120)) }
                        launch { closed.animateTo(0f, tween(160)) }
                        if (!ownZoom) launch { glide(seenZoom, 200) }
                        gather.snapTo(0f)
                        launch { scan.animateTo(1f, tween(120)) }
                        present(260)
                    }
                }
            } finally { improving = false }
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
        if (yes) { memory.told = true; alone = false } else alone = true
        find()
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
        if (after.merged && live) judged(now())
        if (after == before) return
        if (after == CoachPhase.Merged) merge()
        else if (before.merged && !after.merged) part()
    }

    private fun merge() {
        haptics.play(Feel.Merged)
        job?.cancel()
        job = scope.launch {
            val t = aimed ?: return@launch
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

    fun cancelCoach() { better?.cancel(); send(CoachEvent.Cancel); relax() }

    /** The user does not want this frame. Quiet until the people or the view change. */
    fun hideFrame() { hush(); cancelCoach() }

    private fun relax() {
        job?.cancel()
        job = scope.launch {
            launch { scan.animateTo(0f, tween(160)) }
            launch { ghost.animateTo(0f, tween(160)) }
            launch { closed.animateTo(0f, tween(200)) }
            launch { framed.animateTo(0f, spring(1f, 380f)) }
            if (!ownZoom) glide(baseZoom, 300)
            if (!live) pan = clamp(pan)
        }
    }

    /** Tap to focus and set brightness there; hold to keep both. */
    fun focusAt(at: Offset, lock: Boolean) {
        if (!live || camera?.status != CameraStatus.Running) return
        // The sun handle keeps its place when only the lock changes.
        focus = FocusPoint(at, lock, focus?.takeIf { it.at == at }?.step ?: 0)
        auto.rest(now()); autoFill = 0f
        point(at)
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

    /** Tap on the small lock: hold what is set here, or let go. */
    fun toggleLock() { val f = focus ?: return; if (f.locked) unfocus() else focusAt(f.at, true) }

    /** "This is my subject": the face at [at], or whatever else is there. */
    private fun point(at: Offset) {
        if (!mode.coached || viewSize.minDimension <= 0f) return
        val x = at.x / viewSize.width; val y = at.y / viewSize.height
        val hit = faces.filter { x in it.left - it.width * .4f..it.right + it.width * .4f && y in it.top - it.height * .6f..it.bottom + it.height * 2f }.minByOrNull { abs(it.x - x) + abs(it.y - y) }
        subject = hit?.id
        quiet = null; taken = null
        spot = if (hit != null) null else pan + (at - Offset(viewSize.width / 2, viewSize.height / 2)) / scale()
        spotSince = now()
        framedWell = false
        if (coach.local) cancelCoach()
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
        if (mode == Mode.Auto) { if (partyOn) stopParty() else startParty(); return }
        if (mode == Mode.Video) { if (recording) stopRecording() else startRecording(); return }
        if (countdown > 0) { timerJob?.cancel(); countdown = 0; return }
        if (timer == 0) { take(); return }
        timerJob = scope.launch {
            for (n in timer downTo 1) { countdown = n; haptics.play(Feel.Detent); delay(1000) }
            countdown = 0
            take()
        }
    }

    fun take(byItself: Boolean = false) {
        val coached = coach.active
        // What the scan said helps to suggest Looks later. No Look is put on by it.
        val told = coached && !coach.local && !coach.phase.message
        val pressed = now()
        val people = if (byItself) PeopleFraming.main(faces, subject) else emptyList()
        val rated = score?.takeIf { live && now() - scoreAt < 1_000 }
        val note = noted(byItself, rated)
        hush()
        if (live) { taken = scene(); changedSince = -1 }
        missing = null; goodShot = false; lacks = null
        auto.rest(now()); autoFill = 0f
        taking++; shooting = true
        said = null
        asking = false
        review = null
        if (coached) { job?.cancel(); better?.cancel(); send(CoachEvent.Shot) }
        val shape = aspect
        val real = live
        // In little light the camera goes on for a while. Shown until it is done.
        val dark = real && manyInTheDark()
        if (dark || real && mode == Mode.Night) say(HoldStill, if (dark) Times.DimCaptureMs + 1_000 else 1_800)
        val edit = Edit(look = look, strength = if (look != null) .8f else LookBook.strength(faces.isNotEmpty()))
        val turn = ++number
        scope.launch { try {
            // First of all: this is the moment the user chose. The camera goes on at once with the others.
            val first = if (real) async(start = CoroutineStart.UNDISPATCHED) { camera?.shoot() } else null
            val rest = first?.let { async(start = CoroutineStart.UNDISPATCHED) { burst(it, turn, shape, pressed, dark) } }
            launch { blink.animateTo(1f, tween(55, easing = LinearEasing)); blink.animateTo(0f, tween(65, easing = LinearEasing)) }
            val seen = visible()
            val taken = seen?.let { Shot((shot?.number ?: 0) + 1, it.picture.asImageBitmap(), look.takeIf { !real }, if (real) Kept.Finishing else Kept.Sample) }
            if (taken != null) {
                shot = taken
                launch { flight.snapTo(0f); flight.animateTo(1f, tween(320, easing = FastOutSlowInEasing)) }
            }
            val got = first?.await()
            if (real) scope.launch { keep(got, rest!!, shape, taken, edit, note.copy(scene = feel.first.takeIf { told }, mood = feel.second.takeIf { told }), pressed, dark) }
            rest?.await()
            if (dark && taking == 1 && said == HoldStill) { noteJob?.cancel(); said = null }
            // Only now: letting go earlier would zoom out before the pictures are taken.
            if (coached && !coach.active) relax()
        } finally { taking--; shooting = taking > 0 } }
    }

    /** Each photo taken has a number, so that a new one ends the burst of the one before. */
    private var number = 0


    /** More of the same moment, laid over the first later on. That is what takes the grain out, by day too. A phone that does this itself needs only one. */
    private suspend fun burst(first: Deferred<Film?>, turn: Int, shape: Float, pressed: Long, dark: Boolean): List<More> {
        val one = first.await() ?: return emptyList()
        fun time() = now() - pressed
        var each = time()
        times.note(Times.First, each)
        val cam = camera
        if (cam == null || cam.enhanced != null) return emptyList()
        val narrow = minOf(shape, 1 / shape)
        val plan = Burst.plan(dark, false, maxOf(1f, .75f / narrow) * (zoom.value * coachZoom.value / (lensAt() ?: 1f)).coerceAtLeast(1f), cam.lit, cam.strong, store?.most(dark) ?: 6)
        val more = ArrayList<More>()
        /** Everything is taken within a second of the press, a little longer in the dark, or until the next press if that comes sooner. A slow phone takes fewer. */
        fun fits(costs: Long) = turn == number && time() + costs <= if (dark) Times.DimCaptureMs else Times.CaptureMs
        try {
            while (more.size + 1 < plan.photos && fits(each)) {
                val t = time()
                more += More((cam.shoot() ?: break).jpeg)
                each = time() - t
                // Two of the same light tell what is grain. The others may take in more light if the phone is still enough.
                if (dark && more.size == 1 && turn == number) cam.gather(true)
            }
        } finally { if (dark) cam.gather(false) }
        // Where something is white or black, once with less and once with more light, which the camera has to be set to first.
        if (cam.brackets && cam.strong && plan.photos < 6) for (stops in Burst.brackets(one.seen?.cells ?: ByteArray(0), cam.lit)) {
            if (more.size >= 5 || !fits(each * 2)) break
            cam.shoot(stops)?.let { more += More(it.jpeg, stops) }
        }
        times.note(Times.Last, time())
        return more
    }

    /** Little light, and no processing by the phone itself: many photos then make one. */
    private fun manyInTheDark() = camera?.let { it.enhanced == null && it.strong && (it.dim && !torch || mode == Mode.Night) && (it.lit ?: 0f) <= .2f } == true

    private fun lensAt() = if (camera?.front == true) null else capabilities.lenses.sorted().lastOrNull { it <= zoom.value * coachZoom.value * 1.02f }

    /** Photos being merged and cleaned, by their id. */
    private val working = HashMap<String, CompletableJob>()
    /** What is being done to each photo, so that deleting it ends that. */
    private val doing = HashMap<String, Job>()
    /** Deleted ones: photos by their id, saved copies by their place. Whatever still comes in about them is ignored. */
    private val gone = HashSet<Any>()

    /** The original first, so nothing is lost, and on screen at once. Then the others beside it, and the finished photo in its place. */
    private suspend fun keep(film: Film?, rest: Deferred<List<More>>, shape: Float, shot: Shot?, edit: Edit, note: Note, pressed: Long, dark: Boolean) {
        val from = store
        fun time() = now() - pressed
        // In the shape that is known already. Looking whether this photo says the same must not keep anyone waiting.
        val known = film?.from?.let { shapes.known(it, shape <= 1f) }
        if (known != null) film.stretch = known.stretch
        // The newest is on screen at once. Of photos in a row the earlier ones are not worth reading twice.
        fun newest() = this.shot === shot || shot == null
        val quick = if (film == null || !newest()) null else scope.async { from?.quick(film, shape, ThumbSide) }
        val written = now()
        val result = if (film == null) NoKeep(NotSaved.NoPicture) else from?.keep(film, shape, edit, note.copy(shape = known, upright = shape <= 1f, dark = dark)) ?: NoKeep(NotSaved.Other)
        times.note(Times.Written, now() - written)
        if (result is NoKeep) {
            shot?.kept = Kept.Failed
            trouble = Trouble(result.reason, film?.let { { shot?.kept = Kept.Finishing; scope.launch { keep(it, rest, shape, shot, edit, note, now(), dark) } } })
            return
        }
        val frame = (result as Keep).frame
        val done = Job(); working[frame.id] = done; doing[frame.id] = currentCoroutineContext().job
        try {
            frames = listOf(frame) + frames
            shot?.frame = frame
            val ready = quick?.await() ?: if (newest()) from!!.show(frame, ThumbSide) else null
            if (ready != null) { shot?.picture = ready.asImageBitmap(); times.note(Times.Seen, time()) }
            if (shot?.kept == Kept.Finishing && !saveAll) shot.kept = Kept.Waiting
            // The big picture would hide "Hold still", and the phone would be lowered.
            if (dark) rest.await()
            when {
                saveAll -> Unit
                // Photos that take themselves never interrupt.
                note.byItself -> say("Good shot. It waits in your photos", 2_600)
                // The next photo is already being taken.
                taking > 1 || shot == null || this.shot !== shot || viewing || settings || ready == null || frame.id in gone -> Unit
                else -> review = frame.id
            }
            // While the others are being taken there is time for a look at its shape.
            val measured = film!!.from?.let { s -> withContext(Dispatchers.Default) { shapes.judge(outline(film), film.seen, s) } }
            val more = rest.await()
            if (more.isNotEmpty()) from!!.add(frame, more)
            if (measured != null && measured != known) current(frame.id)?.let { f -> reshape(f, measured)?.let { if (it.note.shape?.stretch != known?.stretch && newest()) renew(f, it) } }
            // Finished in the size of the screen first, which is what everybody waits for.
            val shown = newest() && from!!.preview(current(frame.id) ?: return)
            if (shown && (newest() || review == frame.id)) { from!!.show(current(frame.id) ?: return, ThumbSide)?.let { p -> shot?.picture = p.asImageBitmap() }; times.note(Times.Ready, time()) }
            finish(frame.id, shot, shown)
            if (!shown) times.note(Times.Ready, time())
            if (autoLook && edit.look == null) from!!.gentle(current(frame.id) ?: return)?.let { name -> current(frame.id)?.takeIf { it.edit.look == null }?.let { change(it, it.edit.copy(look = name, strength = LookBook.AutoStrength)) } }
            times.note(Times.Full, time())
        } finally { working -= frame.id; doing -= frame.id; done.complete() }
        // One whose shape nobody knows stays in the app until it is known.
        if (saveAll) current(frame.id)?.takeIf(::settled)?.let(::save)
    }

    private fun note(id: String, change: (Note) -> Note) { frames = frames.map { if (it.id == id) it.copy(note = change(it.note)) else it } }

    /** Merges and cleans a photo while the first of it is already on screen. */
    private suspend fun finish(id: String, shot: Shot?, shown: Boolean = false) {
        val from = store ?: return
        val got = from.finish(current(id) ?: return)
        // Deleted in the meantime, or changed: then only what is new here counts.
        val now = current(id) ?: return
        val next = now.copy(note = now.note.copy(merged = got.frame.note.merged, left = got.frame.note.left, grain = got.frame.note.grain, work = got.frame.note.work), width = got.frame.width, height = got.frame.height, raw = false)
        frames = frames.map { if (it.id == id) next else it }
        if (shot?.frame?.id == id) { shot.frame = next; if (!shown && (this.shot === shot || review == id)) from.show(next, ThumbSide)?.let { shot.picture = it.asImageBitmap() } }
    }

    /** Goes on with what was left undone when the app was closed. */
    private fun goOn(all: List<Frame>) = if (partyOn) Unit else all.filter { (it.raw || it.interrupted) && it.id !in working && it.id !in saving }.reversed().forEach { f ->
        val done = Job(); working[f.id] = done
        doing[f.id] = scope.launch {
            try { shaped(f); if (f.raw) finish(f.id, shot?.takeIf { it.frame?.id == f.id }) } finally { working -= f.id; doing -= f.id; done.complete() }
            if (f.interrupted) current(f.id)?.let(::save)
        }
    }

    /** The photo stays in the row "Not saved yet". */
    fun leaveReview() { review = null }

    var autoLook by mutableStateOf(memory.autoLook); private set
    @Volatile private var softly = memory.natural
    var natural by mutableStateOf(memory.natural); private set
    fun chooseNatural(on: Boolean) { natural = on; softly = on; memory.natural = on }
    fun chooseAutoLook(on: Boolean) { autoLook = on; memory.autoLook = on }

    fun chooseSaveAll(on: Boolean) { saveAll = on; memory.saveAll = on }

    private fun current(id: String) = frames.firstOrNull { it.id == id }

    /** Puts the finished photo into the phone's gallery, or its new version over the old one. */
    fun save(frame: Frame) {
        if (frame.id in saving) return
        if (review == frame.id) review = null
        saving += frame.id
        val shown = shot?.takeIf { it.frame?.id == frame.id }
        shown?.kept = Kept.Saving
        scope.launch {
            // All photos of the moment have to be there first.
            working[frame.id]?.join()
            val wanted = current(frame.id) ?: frame
            val (done, result) = try { store?.save(wanted) ?: (wanted to NotSaved.Other) } finally { saving -= frame.id }
            // Deleted while it was being written: then the copy goes too.
            if (frame.id in gone) { if (result is Saved) store?.delete(result); return@launch }
            // What was changed while it was being written stays.
            val next = done.copy(edit = current(frame.id)?.edit ?: done.edit)
            frames = frames.map { if (it.id == next.id) next else it }
            if (shown?.frame != null) shown.frame = next
            when (result) {
                is Saved -> {
                    shown?.saved = result; shown?.kept = Kept.Saved
                    if (result !in photos) photos = listOf(result) + photos
                    if (memory.album) say("Saved", 1_600) else { memory.album = true; say("Saved in your gallery, in the AI Cam album", 6_000) }
                }
                is NotSaved -> { shown?.kept = Kept.Failed; trouble = Trouble(result) { save(next) } }
            }
        }
    }

    /** Photos being written right now. */
    var saving by mutableStateOf<Set<String>>(emptySet()); private set

    /** Another finish for a photo. The gallery's copy changes only when it is saved again. */
    fun change(frame: Frame, edit: Edit) {
        frames = frames.map { if (it.id == frame.id) it.copy(edit = edit) else it }
        val next = current(frame.id) ?: return
        tapped = System.nanoTime()
        shot?.takeIf { it.frame?.id == frame.id }?.frame = next
        editJob?.cancel()
        editJob = scope.launch { delay(400); store?.change(next) }
    }
    private var editJob: Job? = null

    suspend fun show(frame: Frame, side: Int = 1080): Bitmap? = store?.show(frame, side)
    suspend fun show(frame: Frame, side: Int, step: (Shown) -> Unit) { store?.show(frame, side, step) }
    // Looks: which of them the user likes, and those they brought along.
    var hearts by mutableStateOf(memory.hearts.lines().filter { it.isNotEmpty() }.toSet()); private set
    fun heart(look: String) { hearts = if (look in hearts) hearts - look else hearts + look; memory.hearts = hearts.joinToString("\n") }
    var ownLooks by mutableStateOf(emptyList<String>()); private set
    suspend fun tries(frame: Frame) = store?.tries(frame)
    suspend fun findLooks() { ownLooks = store?.ownLooks().orEmpty() }
    suspend fun bringLook(file: android.net.Uri): Pair<String?, String?> = (store?.bringLook(file) ?: (null to "This does not work here.")).also { findLooks() }
    suspend fun removeLook(name: String) { store?.removeLook(name); if (name in hearts) heart(name); findLooks() }

    /** Grades someone suggests for the photo [id], and who did. */
    class Graded(val id: String, val all: List<Suggestion>, val why: String)
    var graded by mutableStateOf<Graded?>(null); private set
    /** The photo that is being looked at for a grade. */
    var grading by mutableStateOf<String?>(null); private set
    /** The user has not been told yet that a picture goes to an AI service. */
    val asksFirst get() = !memory.told && coachEngine != null
    fun agreeCoach() { memory.told = true }
    /** One tap, one question. If the AI does not answer, or is not wanted, this phone suggests its own. */
    fun gradeIt(frame: Frame, ai: Boolean) {
        val from = store ?: return
        if (grading != null) return
        grading = frame.id; graded = null
        scope.launch {
            try {
                val engine = coachEngine?.takeIf { ai }
                val answer = if (engine == null) null else from.show(frame.copy(edit = frame.edit.copy(grade = null, areas = emptyList(), look = null)), 768)?.let { b ->
                    // Not knowing whether anyone is in it counts as someone.
                    val people = lookFor(b)?.isNotEmpty() ?: true
                    withTimeoutOrNull(CoachTimeoutMs + 2_000) { engine.grade(b, people, privateOnly = true) }
                }
                if (engine != null) engine.last?.left?.let { memory.left = it; memory.leftDay = today(); scansLeft = it }
                graded = if (answer != null) Graded(frame.id, answer, "Three ideas from AI. Tap one, then change what you like.")
                else from.suggest(frame).let { own -> Graded(frame.id, own, if (own.isEmpty()) "No idea for this photo. Try it by hand." else if (engine != null) "No answer from the AI. This phone suggests these." else "This phone suggests these.") }
            } finally { grading = null }
        }
    }
    suspend fun keepLook(edit: Edit): String? = store?.keepLook(edit)?.also { findLooks() }

    /** Nobody looks at photos any more. */
    fun rest() { store?.rest() }

    /** When a finish was last changed, or 0 once the first picture of it was seen. */
    private var tapped = 0L
    /** From the last change of a finish to its picture on the screen, in milliseconds, and what drew it. */
    var change by mutableStateOf<Pair<Int, String>?>(null); private set
    fun seen(by: String) { if (tapped != 0L) change = ((System.nanoTime() - tapped) / 1_000_000).toInt() to by; tapped = 0 }
    suspend fun original(frame: Frame, side: Int = 1080): Bitmap? = store?.original(frame, side)

    /** Saves the photo that failed, or takes a new one if the camera gave none. */
    fun tryAgain() {
        val t = trouble ?: return
        trouble = null
        t.again?.invoke() ?: take()
    }

    fun letGo() { trouble = null }

    // ---- Saying what you want ----

    /** The mic button. */
    fun openTalk() { tray = false; if (talk != null) closeTalk() else if (canHear) talkNow() else type() }

    fun talkNow() {
        val e = ears ?: return type()
        if (!e.private && !memory.voiceTold) { talk = Talk.Telling; return }
        e.allow { yes -> if (yes) listen(e) else talk = Talk.Editing(wish.orEmpty(), "The microphone is not allowed. Type it instead") }
    }

    fun agreeVoice() { memory.voiceTold = true; talkNow() }

    private fun listen(e: Ears) {
        talk = Talk.Listening("")
        e.listen({ if (talk is Talk.Listening) talk = Talk.Listening(it) }) { heard ->
            if (talk !is Talk.Listening) return@listen
            when (heard) {
                is Heard.Said -> if (!obey(heard.words)) talk = Talk.Editing(wishOf(heard.words))
                is Heard.Nothing -> talk = Talk.Editing("", heard.why)
                Heard.NotHere -> talkNow()
            }
        }
    }

    fun stopTalk() { ears?.stop() }
    fun closeTalk() { ears?.drop(); talk = null }
    fun type() { ears?.drop(); talk = Talk.Editing(wish.orEmpty()) }
    fun edit(text: String) { (talk as? Talk.Editing)?.let { t -> if (text.codePointCount(0, text.length) <= LongestWish) talk = t.copy(text = text) } }

    fun useWish() {
        val text = (talk as? Talk.Editing)?.text?.let(::wishOf) ?: return
        if (obey(text)) return
        talk = null
        wish = text.ifEmpty { null }
        if (wish != null) say("Now tap Find the shot", 3_500)
    }

    fun clearWish() { wish = null }

    /** What was done to a photo, for the phone report. Nothing about what it shows. */
    private fun told(f: Frame): String {
        fun n(v: Float?) = if (v == null) "not measured" else "%.3f".format(java.util.Locale.ROOT, v)
        val s = f.note.shape
        val by = if (s == null) "nobody looked" else if (s.chosen) "chosen by the user" else if (s.waits) "not known yet" else if (s.remembered) "remembered" else if (s.measured != null) "measured on it" else "left as it came"
        return "Photo, ${if (f.raw) "quick version" else if (f.note.grain == null) "not finished" else "finished"}, ${f.note.merged} merged, ${f.note.left} left out, ${f.note.work ?: "no steps"}. Shape: corrected by ${n(s?.stretch)}, $by, measured ${n(s?.measured)}, ${s?.from ?: "no camera"}, ${s?.sizes ?: "no sizes"}, ${f.width} x ${f.height}"
    }

    /** Text about the phone, for whoever looks into a problem. */
    fun report(context: android.content.Context): String {
        val c = context.resources.configuration
        val app = context.packageManager.getPackageInfo(context.packageName, 0)
        return phoneReport(
            "${app.versionName} (${androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(app)})", "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}", "Android ${android.os.Build.VERSION.RELEASE} (${android.os.Build.VERSION.SDK_INT})",
            camera?.capabilities, camera?.facts().orEmpty(), camera?.photo?.let { "${it.width} x ${it.height}" }, camera?.way, camera?.stats, lastFaces,
            "${c.screenWidthDp} x ${c.screenHeightDp} dp, text ${(c.fontScale * 100).roundToInt()}%", ears.let { if (it?.able != true) "none" else if (it.private) "on the phone" else "the phone's service" },
            coachEngine?.last, camera?.lastError, camera?.source?.sizes, shapes.lines() + frames.take(3).map(::told), change, times.lines(),
        )
    }

    /** Does what the words ask for if the phone can do it by itself. */
    private fun obey(words: String): Boolean {
        val c = understand(words) ?: return false
        talk = null
        say(
            when (c) {
                is Command.Timer -> { timer = c.seconds; if (c.seconds == 0) "Timer off" else "Timer, ${c.seconds} seconds" }
                is Command.Light -> if (!live || !capabilities.hasFlash) "This phone has no light here" else { torch = c.on; if (c.on) "Light on" else "Light off" }
                is Command.ZoomTo -> { val z = c.times.coerceIn(zoom.spec.valueAt(zoom.spec.detents.first.toFloat()), capabilities.maxZoom); zoomTo(z); "Zoom %.1fx".format(java.util.Locale.ROOT, z) }
                is Command.ZoomBy -> { zoomTo(zoom.value * coachZoom.value * c.factor); if (c.factor > 1) "Closer" else "Wider" }
                is Command.Flip -> when {
                    live && !(capabilities.hasFront && capabilities.hasBack) -> "This phone has one camera"
                    c.front != null && c.front == camera?.front -> if (c.front) "Already the front camera" else "Already the back camera"
                    else -> { flip(); "Switched camera" }
                }
                is Command.BlackWhite -> { look = if (c.on) Mono else null; if (c.on) "Next photos in black and white" else "Next photos in colour" }
                is Command.Auto -> { chooseAutoShutter(c.on); if (c.on) "Auto is on" else "Auto is off" }
                Command.Take -> { press(); null }
            } ?: return true, 2_600,
        )
        return true
    }

    private fun zoomTo(z: Float) = pinch(z / (zoom.value * coachZoom.value))

    private fun say(text: String, ms: Long) {
        noteJob?.cancel()
        noteJob = scope.launch { said = text; delay(ms); said = null }
    }

    private fun today() = Math.floorDiv(System.currentTimeMillis(), 86_400_000L).toInt()

    fun chooseAutoShutter(on: Boolean) {
        autoShutter = on; memory.autoShutter = on
        taken = null
        auto.rest(now(), 1_000); autoFill = 0f
        say(if (on) "Takes the photo when it looks good" else "Auto is off. You press the shutter", 3_500)
    }

    // ---- People ----

    private fun inScene(x: Float, y: Float, size: Size) = Offset((x - .5f) * size.width, (y - .5f) * size.height)

    /** The finder shows the middle of the camera's picture. [back] turns a share of the finder into one of the picture. */
    private fun visibleShare(shape: Float): Size = aspect.let { a -> Size(min(1f, a / shape), min(1f, shape / a)) }

    /** Everything the phone does about people starts here, several times a second. */
    fun sees(frame: FaceFrame) {
        if (!seesPeople || viewSize.minDimension <= 0f) return
        lastFaces = frame
        // While the zoom moves, the picture and its measures do not belong together.
        if (coachZoom.value != 1f || coachZoom.isRunning) return
        val t = now()
        val size = shown()
        val at = trail.place(frame.at, pan)
        val part = visibleShare(frame.shape)
        val found = frame.faces.map {
            fun x(v: Float) = (v - .5f) / part.width + .5f
            fun y(v: Float) = (v - .5f) / part.height + .5f
            it.copy(left = x(it.left), right = x(it.right), top = y(it.top), bottom = y(it.bottom), eyes = y(it.eyes))
        }
        if (abs(zoom.value / facesZoom - 1) > .02f) tracker.clear()
        val moved = facesPan - at
        // Someone outside the finder counts only while part of the face is still in it.
        val all = tracker.update(found, t, moved.x / size.width, moved.y / size.height).filter { it.right > 0 && it.left < 1 && it.bottom > 0 && it.top < 1 }
        facesPan = at; facesZoom = zoom.value
        faces = all
        if (all.isNotEmpty()) lastSeen = t
        if (subject != null && all.none { it.id == subject }) subject = null
        if (spot != null && t - spotSince > SpotMs) spot = null

        val main = PeopleFraming.main(all, subject)
        fun back(f: Face) = Rect((f.left - .5f) * part.width + .5f, (f.top - .5f) * part.height + .5f, (f.right - .5f) * part.width + .5f, (f.bottom - .5f) * part.height + .5f)
        val (around, burnt) = frame.grid.around(main.map(::back))
        beside = around
        lift = light.update(main, around, burnt, t).coerceIn(-capabilities.manual.exposureSteps, capabilities.manual.exposureSteps)
        if (focus == null) camera?.follow(main.sortedByDescending { it.height }.map(::back))

        val settled = framedWell || coach.local && coach.phase.merged
        plan = if (spot != null || !mode.coached) PeoplePlan.None else PeopleFraming.plan(all, aspect, ::reach, subject, frame.grid.busier(), settled)
        planAt = t
        guide(main, frame, at, size, t)
        sceneSeen(main, at, size, t)
        judged(t)
    }

    private fun guide(main: List<Face>, frame: FaceFrame, at: Offset, size: Size, t: Long) {
        fun since(was: Long) = if (was < 0) t else was
        if (main.isEmpty()) {
            hint = null; framedWell = false; closer = false; wantSince = -1; worseSince = -1
            goneSince = since(goneSince)
            if (t - goneSince > GoneMs && coach.local && coach.phase != CoachPhase.Merged) cancelCoach()
            if (t - goneSince > 2_000) quiet = null
            return
        }
        goneSince = -1
        val still = quiet?.let { same(it, main, at, size) } == true
        // Someone may be missed for a moment. Only a lasting change counts.
        if (still || quiet == null) otherSince = -1 else { otherSince = since(otherSince); if (t - otherSince > 800) quiet = null }
        val tip = peopleTip(main, lean.takeIf { mode.coached }, rise.takeIf { camera?.front != true }, horizon(frame, size), light.steps > 0 && light.steps * capabilities.manual.exposureStep >= 1f)
        val idle = coach.phase == CoachPhase.Idle
        hint = if (idle) (plan.hint ?: tip).takeIf { quiet == null } else if (coach.phase == CoachPhase.Ready) tip else null
        framedWell = idle && plan.good && quiet == null
        closer = idle && plan.good && plan.ideas.size > 1
        when {
            idle -> {
                if (plan.ideas.isEmpty() || plan.good || quiet != null) { wantSince = -1; return }
                wantSince = since(wantSince)
                if (t - wantSince < AppearMs) return
                baseZoom = zoom.value
                show(plan.ideas, 0, at, size)
            }
            !coach.local || coach.phase == CoachPhase.Merged -> Unit
            coach.phase == CoachPhase.Ready -> {
                if (plan.good || job?.isActive == true) { worseSince = -1; return }
                worseSince = since(worseSince)
                if (t - worseSince < WorseMs) return
                worseSince = -1
                if (plan.ideas.isEmpty()) cancelCoach() else show(plan.ideas, 0, at, size)
            }
            plan.ideas.isEmpty() -> cancelCoach()
            else -> renew(at, size, t)
        }
    }

    /** The same people in the same view as when the coach fell silent. */
    private fun same(f: Framing, main: List<Face>, at: Offset, size: Size): Boolean {
        val now = main.map { at + inScene(it.x, it.y, size) }
        return now.size == f.people.size && (at - f.pan).getDistance() < f.width * .3f &&
            now.all { p -> f.people.any { (it - p).getDistance() < f.width * .25f } }
    }

    private fun scene(): Framing { val size = shown(); return Framing(if (faces.isEmpty()) pan else facesPan, PeopleFraming.main(faces, subject).map { facesPan + inScene(it.x, it.y, size) }, size.width) }

    /** Lets the auto shutter work again once other people are there, they stand elsewhere, or the phone looks elsewhere. */
    private fun sceneSeen(main: List<Face>, at: Offset, size: Size, t: Long) {
        val was = taken ?: return
        val same = if (main.isEmpty()) (at - was.pan).getDistance() < was.width * .5f else same(was, main, at, size) && size.width / was.width in .75f..1.33f
        if (same) { changedSince = -1; return }
        if (changedSince < 0) changedSince = t
        // Someone may be missed for a moment, or walk through. Only a lasting change counts.
        if (t - changedSince > 1_200) { taken = null; changedSince = -1 }
    }

    /** Rates what the finder shows. Called several times a second. */
    private fun judged(t: Long) {
        val main = PeopleFraming.main(faces, subject)
        val framing = when {
            coach.phase.merged && !coach.local -> (100 - distanceDp() * 1.2f).roundToInt().coerceIn(0, 100)
            main.isNotEmpty() -> framingOf(plan)
            else -> { score = null; missing = null; goodShot = false; lacks = null; return }
        }
        val s = judge.score(main, framing, beside, lean, speed)
        score = s; scoreAt = t
        if (s.missing != lacks) { lacks = s.missing; lacksSince = t }
        if (t - lacksSince >= 350) { missing = lacks; goodShot = lacks == null }
    }

    /** What is true about the photo at the moment it is taken. */
    private fun noted(byItself: Boolean, rated: ShotScore?): Note {
        // An idea counts only if the photo really followed it.
        val idea = coach.target.takeIf { coach.phase == CoachPhase.Ready && !(coach.local.not() && scripting) }
        val z = zoom.value * coachZoom.value
        val lenses = if (camera?.front == true) emptyList() else capabilities.lenses.sorted()
        val lens = if (camera?.front == true) "front camera" else lenses.lastOrNull { it <= z * 1.02f }?.let { if (it < .95f) "wide lens" else if (it > 1.05f) "long lens" else "main lens" }
        return Note(
            byItself, coachEngine?.last?.provider.takeIf { idea != null && !coach.local }, idea != null && (coach.local || idea.own), idea?.subject, idea?.let { it.reason },
            rated?.total, rated?.parts?.map { (p, v) -> p.title to v }.orEmpty(), wished.takeIf { idea != null && !coach.local }, z, lens, camera?.way,
        )
    }

    private fun hush() {
        quiet = if (faces.isEmpty()) null else scene()
        framedWell = false; hint = null; wantSince = -1
    }

    /** Puts the phone's own idea on screen. */
    private fun show(ideas: List<CoachTarget>, index: Int, at: Offset, size: Size) {
        seenAt = at; seen = size; seenZoom = zoom.value
        hint = null; framedWell = false; closer = false; wantSince = -1; worseSince = -1
        drifting = ideas
        send(CoachEvent.People(ideas, index))
        job?.cancel()
        job = scope.launch {
            launch { scan.animateTo(0f, tween(260)) }
            launch { closed.animateTo(0f, tween(160)) }
            launch { ghost.animateTo(1f, tween(260)) }
            framed.animateTo(1f, spring(1f, 380f))
        }
    }

    fun goCloser() {
        if (!closer || plan.ideas.size < 2 || now() - planAt > 1_000) return
        quiet = null; taken = null
        baseZoom = zoom.value
        auto.rest(now()); autoFill = 0f
        show(plan.ideas, 1, facesPan, shown())
    }

    /** People move, so the ghost follows them, softly. */
    private fun renew(at: Offset, size: Size, t: Long) {
        val old = aimed ?: return
        var index = plan.ideas.indexOfFirst { it.subject == old.subject }
        if (index < 0) {
            // Rules change their mind near a border. Wait a moment before following.
            worseSince = if (worseSince < 0) t else worseSince
            if (t - worseSince < 600) return
            index = 0
        }
        worseSince = -1
        val was = aim(old)
        val wasZoom = seenZoom * old.zoom
        val kept = old.subject == plan.ideas[index].subject
        seenAt = at; seen = size; seenZoom = zoom.value
        val ideas = plan.ideas.toMutableList()
        if (kept) {
            val new = ideas[index]
            val to = was + (aim(new) - was) * .35f
            val z = (wasZoom + (seenZoom * new.zoom - wasZoom) * .35f) / seenZoom
            ideas[index] = new.copy(x = .5f + (to.x - at.x) / size.width, y = .5f + (to.y - at.y) / size.height, zoom = max(1f, z))
        }
        drifting = ideas
        if (!kept) send(CoachEvent.People(ideas, index))
    }

    private suspend fun lookFor(picture: Bitmap): List<Face>? = try { faceEngine?.find(picture, FaceEngine.Perhaps) } catch (e: Exception) { currentCoroutineContext().ensureActive(); null }

    /** The row where the horizon runs through the view, if the phone looks that way and a long level edge is really there. */
    private fun horizon(frame: FaceFrame, size: Size): Float? {
        val up = rise ?: return null
        if (camera?.front == true || abs(up) > .5f || abs(lean ?: 90f) > 4f) return null
        val row = .5f + tan(up) * (camera?.focal ?: 1f) * ViewLong / size.height
        val part = visibleShare(frame.shape).height
        return if (row !in .05f.. .95f) null else frame.grid.edgeNear((row - .5f) * part + .5f)?.let { (it - .5f) / part + .5f }
    }

    /** How the phone is held: [lean] to one side in degrees, [rise] upwards in radians. Null when it lies flat. */
    fun leaned(lean: Float?, rise: Float?) { this.lean = lean; this.rise = rise }

    /** How fast the phone turns, in radians a second. Falls slowly, so one still moment between two shakes does not count. */
    fun shaken(by: Float) { speed = max(by, speed * .85f) }

    /** Called steadily while [autoArmed]. */
    fun tickAuto() {
        if (autoArmed) judged(now())
        val go = auto.update(autoArmed && hint == null, score?.total ?: 0, now())
        autoFill = auto.progress
        if (go) { haptics.play(Feel.Shutter); take(byItself = true) }
    }

    /** Nobody is looked for any more. */
    fun blind() {
        tracker.clear(); light.reset()
        faces = emptyList(); lift = 0; subject = null; spot = null; quiet = null; hint = null; framedWell = false; closer = false; lastFaces = null
        plan = PeoplePlan.None; wantSince = -1; worseSince = -1; goneSince = -1
        judge.clear(); score = null; missing = null; goodShot = false; lacks = null
        camera?.follow(emptyList())
        if (coach.local) cancelCoach()
    }

    /** Shows the newest photo on the small button, also one from before the app was opened. */
    suspend fun recall() {
        val from = store ?: return
        val now = shot
        val album = from.all()?.filter { it.uri !in gone }
        var mine = from.frames().filter { it.id !in gone }
        if (album != null) {
            photos = album
            // Deleted in another app: then its original and its notes go too.
            val gone = mine.filter { f -> f.saved != null && album.none { it.uri == f.saved } && from.open(Saved(f.saved), 16) == null }
            gone.forEach { from.forget(it) }
            mine = mine - gone.toSet()
        }
        // A photo taken in the meantime is newer.
        if (shot !== now) return
        frames = mine.filter { it.id !in gone }; photos = photos.filter { it.uri !in gone }
        goOn(mine)
        if (now != null && now.kept in listOf(Kept.Finishing, Kept.Saving, Kept.Sample, Kept.Failed)) return
        val newest = mine.firstOrNull()?.takeIf { it.saved == null }?.let { Item(it, null) } ?: photos.firstOrNull()?.let { p -> Item(mine.firstOrNull { it.saved == p.uri }, p) } ?: items.firstOrNull()
        if (newest != null && (now?.frame?.id == newest.frame?.id && newest.frame != null || newest.saved != null && now?.saved == newest.saved)) return
        val picture = newest?.let { i -> i.saved?.let { from.open(it, ThumbSide) } ?: i.frame?.let { from.show(it, ThumbSide) } }
        if (shot !== now) return
        shot = if (newest == null || picture == null) null else Shot((now?.number ?: 0) + 1, picture.asImageBitmap(), null, if (newest.saved != null) Kept.Saved else Kept.Waiting).apply { saved = newest.saved; frame = newest.frame }
        if (shot == null) viewing = false
    }

    /** Large enough to fill the screen. */
    suspend fun open(photo: Saved, side: Int = 1080): Bitmap? = store?.open(photo, side)

    /**
     * The photo, its original and its notes. It is off the screen at once, and nothing goes on being done to it. The files go behind
     * that. If the phone will not let go of the copy in its gallery, the photo comes back, and we say so.
     */
    fun delete(item: Item) {
        val from = store ?: return
        val start = now()
        val f = item.frame; val s = item.saved
        val was = photos.indexOf(s) to frames.indexOfFirst { it.id == f?.id }
        f?.let { gone += it.id; doing.remove(it.id)?.cancel(); working.remove(it.id)?.complete(); if (review == it.id) review = null }
        s?.let { gone += it.uri }
        if (s != null) photos = photos - s
        if (f != null) frames = frames.filter { it.id != f.id }
        val shown = shot?.let { it.saved != null && it.saved == s || it.frame != null && it.frame?.id == f?.id } == true
        if (shown) shot = null
        if (items.isEmpty() && shot == null) viewing = false
        times.note(Times.Delete, now() - start)
        scope.launch {
            if (s != null && !from.delete(s)) {
                gone -= s.uri; f?.let { gone -= it.id }
                if (s !in photos) photos = photos.toMutableList().apply { add(was.first.coerceIn(0, size), s) }
                if (f != null && frames.none { it.id == f.id }) frames = frames.toMutableList().apply { add(was.second.coerceIn(0, size), f) }
                say("The phone would not delete it", 4_000)
            } else if (f != null) from.forget(f)
            if (shown) recall()
        }
    }

    /** What "Auto photos" waits for, and whether the phone stands by itself. */
    var party by mutableStateOf(Party.Fireworks); private set
    var stand by mutableStateOf(false)
    var partyOn by mutableStateOf(false); private set
    /** How many good ones it holds now. */
    var picked by mutableIntStateOf(0); private set
    /** The phone is warm, so fewer are taken. */
    var warm by mutableStateOf(false); private set
    private var partyJob: Job? = null
    fun choose(next: Party) { if (partyOn || next == party) return; blind(); party = next }

    /** ISO low and the same shutter all the time. Null values leave it to the camera, on phones that allow nothing else. */
    private fun sparkLight(): Manual {
        val can = capabilities.manual; val iso = can.iso; val shutter = can.shutterNs
        val far = 0f.takeIf { can.nearestFocus != null }
        val lens = if (stand) false.takeIf { capabilities.steadyPhoto } else steadyLens.takeIf { capabilities.steadyPhoto }
        return if (iso == null || shutter == null) Manual(focus = far, steadyPhoto = lens)
        else Manual((if (stand) 100 else 200).coerceIn(iso), (1_000_000_000L / if (stand) 8 else 30).coerceIn(shutter), far, steadyPhoto = lens)
    }

    private fun startParty() {
        val cam = camera ?: return; val from = store ?: return
        if (partyOn || !live || cam.status != CameraStatus.Running) return
        hush(); tray = false; review = null; torch = false; unfocus()
        seconds = 0; picked = 0; warm = false; partyOn = true
        val kind = party; val shape = aspect; val begin = now()
        val watch = BurstWatch(); val flash = Channel<Unit>(Channel.CONFLATED)
        val before = cam.watcher
        val ear = { g: LumaGrid -> before?.invoke(g); if (watch.see(g, now())) flash.trySend(Unit); Unit }
        if (kind == Party.Fireworks) cam.watcher = ear
        partyJob = scope.launch {
            val best = Best(if (kind == Party.Fireworks) 15 else 20); val people = PeoplePick(); var group = 0
            try {
                // The new light first, or it would be taken for a burst.
                delay(700)
                if (kind == Party.Fireworks) { watch.rest(now(), 0); flash.tryReceive() }
                while (partyOn && now() - begin < PartyMs) {
                    warm = !cam.strong
                    if (kind == Party.Fireworks) { if (withTimeoutOrNull(1_000) { flash.receive() } == null) continue }
                    else {
                        delay(if (warm) 2_500 else 900)
                        // Somebody is there, and the phone is held fairly still.
                        if (faces.isEmpty() || speed > .5f) continue
                    }
                    if (!partyOn) break
                    group++
                    val rated = score?.takeIf { now() - scoreAt < 1_000 }?.total
                    shooting = true
                    // A burst opens within a second or so: several in a row, and the best stays.
                    val films = ArrayList<Film>()
                    try { for (i in 0 until if (kind == Party.People || warm) 1 else 3) { films += cam.shoot() ?: break; if (!partyOn) break } } finally { shooting = taking > 0 }
                    watch.rest(now(), if (warm) 4_000 else 300)
                    flash.tryReceive()
                    val dark = cam.dim
                    val picks = withContext(Dispatchers.Default) { films.map { f -> pick(f, kind, people, rated, group) } }
                    val at = picks.indices.maxByOrNull { picks[it].score } ?: continue
                    val p = picks[at]
                    if (p.score <= 0 || !best.wants(p)) continue
                    val film = films[at]
                    val known = film.from?.let { shapes.known(it, shape <= 1f) }
                    if (known != null) film.stretch = known.stretch
                    val note = noted(true, null).copy(shape = known, upright = shape <= 1f, dark = kind == Party.People && dark, party = kind.title)
                    val got = from.keep(film, shape, Edit(), note)
                    if (got !is Keep) { trouble = Trouble((got as NoKeep).reason, null); break }
                    frames = listOf(got.frame) + frames
                    best.put(Pick(got.frame.id, p.score, p.view, p.group)).forEach { id -> frames.firstOrNull { it.id == id && it.saved == null }?.let(::drop) }
                    picked = best.size
                }
            } finally {
                if (cam.watcher === ear) cam.watcher = before
                partyOn = false
            }
            // Nothing heavy ran until now, which kept the phone cool.
            val top = best.top?.let { t -> frames.firstOrNull { it.id == t.id } }
            if (top != null) from.show(top, ThumbSide)?.let { b -> shot = Shot((shot?.number ?: 0) + 1, b.asImageBitmap(), null, Kept.Waiting).also { it.frame = top } }
            say(when (best.size) { 0 -> "No good moment this time"; 1 -> "1 photo waits in your photos"; else -> "${best.size} photos wait in your photos" }, 5_000)
            goOn(frames)
        }
    }
    /** Ends after the photo that is being taken. */
    fun stopParty() { partyOn = false }

    /** Looks at one photo, in a small copy and only in memory. */
    private suspend fun pick(f: Film, kind: Party, people: PeoplePick, rated: Int?, group: Int): Pick {
        val b = glance(f.jpeg) ?: return Pick("", 0f, null, group)
        val up = if (f.turn == 0) b else Bitmap.createBitmap(b, 0, 0, b.width, b.height, android.graphics.Matrix().apply { postRotate(f.turn.toFloat()) }, false)
        val p = BitmapPixels(up)
        return if (kind == Party.Fireworks) Pick("", fireworks(p), null, group)
        else Pick("", people.score(lookFor(up).orEmpty(), Merge.sharpness(p), rated), SameView.of(p), group)
    }

    /** A photo of its own that something better took the place of. The user never saw it. */
    private fun drop(f: Frame) { gone += f.id; frames = frames.filter { it.id != f.id }; scope.launch { store?.forget(f) } }

    private fun startRecording() { seconds = 0; paused = false; tray = false; recording = true }
    private fun stopRecording() { recording = false; paused = false }
    fun tick() { seconds++ }

    fun choose(next: Mode) {
        if (next == mode) return
        auto.rest(now()); autoFill = 0f; blind()
        timerJob?.cancel(); countdown = 0
        if (coach.active) cancelCoach()
        stopRecording()
        unfocus(); stopParty()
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
        stopRecording(); stopParty()
        torch = false
        unfocus()
        closeTalk()
        blind()
        if (coach.active) cancelCoach()
    }

    fun flip() {
        stopParty()
        blind()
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
        recording = false; paused = false; countdown = 0; coach = CoachState(); mode = Mode.Photo; pan = Offset.Zero; said = null; trouble = null; asking = false; settings = false
        blind()
        zoom.jumpTo(zoom.spec.home)
        listOf(framed, ghost, closed, scan, gather, blink).forEach { it.snapTo(0f) }
        coachZoom.snapTo(1f); flight.snapTo(1f)
        seenAt = Offset.Zero; seenZoom = zoom.value; baseZoom = zoom.value; leftAt = zoom.value; seen = shown()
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
            Preset.Party -> { mode = Mode.Auto; partyOn = true; seconds = 754; picked = 7 }
            Preset.Pro -> mode = Mode.Pro
        }
    }
}
