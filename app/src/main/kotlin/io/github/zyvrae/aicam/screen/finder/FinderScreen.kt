package io.github.zyvrae.aicam.screen.finder

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.Image
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.zIndex
import io.github.zyvrae.aicam.engine.Frame
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.min
import io.github.zyvrae.aicam.coach.CoachPhase
import io.github.zyvrae.aicam.coach.Party
import io.github.zyvrae.aicam.coach.StepCloser
import io.github.zyvrae.aicam.control.Chip
import io.github.zyvrae.aicam.control.Closeness
import io.github.zyvrae.aicam.control.PeekStrip
import io.github.zyvrae.aicam.control.Pill
import io.github.zyvrae.aicam.control.Press
import io.github.zyvrae.aicam.control.Ring
import io.github.zyvrae.aicam.control.RoundButton
import io.github.zyvrae.aicam.control.Shutter
import io.github.zyvrae.aicam.control.ShutterLook
import io.github.zyvrae.aicam.design.DotBatch
import io.github.zyvrae.aicam.design.DotNumber
import io.github.zyvrae.aicam.design.GlowCard
import io.github.zyvrae.aicam.design.Glyph
import io.github.zyvrae.aicam.design.Icon
import io.github.zyvrae.aicam.design.Ink
import io.github.zyvrae.aicam.design.Squircle
import io.github.zyvrae.aicam.design.Type
import io.github.zyvrae.aicam.design.Words
import io.github.zyvrae.aicam.design.dotGrid
import io.github.zyvrae.aicam.engine.CameraStatus
import io.github.zyvrae.aicam.engine.Enhance
import io.github.zyvrae.aicam.engine.fake.SampleLooks
import io.github.zyvrae.aicam.screen.gallery.GalleryScreen
import io.github.zyvrae.aicam.screen.settings.SettingsScreen
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

private val Gap = 8.dp
private val Strip = 48.dp

/**
 * Three arrangements of the same parts:
 * tall phones (options above), short phones (options in a column beside the view), and landscape (card on the thumb side).
 * [onTurnOn] asks for the camera, and is null when that is not needed. [onDebug] opens the debug tools, and is null in release builds.
 */
@Composable
fun FinderScreen(state: FinderState, onTurnOn: (() -> Unit)? = null, onDebug: (() -> Unit)? = null, modifier: Modifier = Modifier) {
    val image = ImageBitmap.imageResource(state.scene.image)
    SideEffect { state.picture = image.asAndroidBitmap() }
    var viewAt by remember { mutableStateOf(Rect.Zero) }
    /** The part of the picture that no control covers. The same as [viewAt] unless the controls lie on the picture. */
    var freeAt by remember { mutableStateOf(Rect.Zero) }
    var thumbAt by remember { mutableStateOf(Rect.Zero) }
    var rootAt by remember { mutableStateOf(Offset.Zero) }
    var rootSize by remember { mutableStateOf(IntSize.Zero) }
    val live = remember(state) { movableContentOf<ImageBitmap, (() -> Unit)?, Cover, Modifier> { img, on, c, m -> LiveView(state, img, on, m, c) } }

    val over = state.ratio == Ratio.Full || state.ratio == Ratio.Tall
    val panels = { (if (over) freeAt else viewAt).translate(-rootAt.x, -rootAt.y) }
    Clocks(state)
    CameraSettings(state)
    BackHandler(state.coach.active) { if (state.coach.local) state.hideFrame() else state.cancelCoach() }
    BackHandler(state.review != null) { state.leaveReview() }
    BackHandler(state.talk != null) { state.closeTalk() }
    BackHandler(state.tray) { state.tray = false }
    BackHandler(state.asking) { state.agree(false) }
    Box(modifier.fillMaxSize().background(Ink.Black).onGloballyPositioned { rootAt = it.boundsInRoot().topLeft; rootSize = it.size }) {
        // As large as the screen allows, under the controls and the phone's own bars.
        if (over) BoxWithConstraints(Modifier.fillMaxSize()) {
            val lying = maxWidth > maxHeight
            val shape = if (state.ratio == Ratio.Full) maxWidth / maxHeight else if (lying) 16f / 9 else 9f / 16
            val vw = min(maxWidth, maxHeight * shape); val vh = min(maxHeight, maxWidth / shape)
            val head = with(LocalDensity.current) { WindowInsets.safeDrawing.getTop(this).toDp() }
            val cover = with(LocalDensity.current) {
                if (freeAt.isEmpty || viewAt.isEmpty) Cover.None
                else Cover((freeAt.left - viewAt.left).coerceAtLeast(0f).toDp(), (freeAt.top - viewAt.top).coerceAtLeast(0f).toDp(), (viewAt.right - freeAt.right).coerceAtLeast(0f).toDp(), (viewAt.bottom - freeAt.bottom).coerceAtLeast(0f).toDp(), edge = state.ratio == Ratio.Full)
            }
            live(image, onTurnOn, cover, Modifier.align(Alignment.TopCenter).offset(y = min(head, maxHeight - vh)).size(vw, vh).onGloballyPositioned { viewAt = it.boundsInRoot() })
        }
        BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            val w = maxWidth
            val h = maxHeight
            val font = LocalDensity.current.fontScale
            val big = font > 1.3f
            val finder = Modifier.onGloballyPositioned { viewAt = it.boundsInRoot() }
            val card: @Composable (Dp, Dp) -> Unit = { cw, ch ->
                ControlCard(state, cw < 330.dp || big, cw < 380.dp, Modifier.size(cw, ch), over) { thumbAt = it }
            }
            val rest = Modifier.onGloballyPositioned { freeAt = it.boundsInRoot() }
            if (over && w > h) {
                val cw = min(w * .42f, 300.dp)
                Row(Modifier.fillMaxSize().padding(Gap), Arrangement.spacedBy(Gap), Alignment.CenterVertically) {
                    OptionsLine(state, vertical = true, Modifier.width(48.dp).fillMaxHeight().glass())
                    Box(rest.weight(1f).fillMaxHeight())
                    Column(Modifier.width(cw).fillMaxHeight(), Arrangement.Center) {
                        card(cw, min(h - Gap * 3 - Strip, if (big) 330.dp else 264.dp))
                        Spacer(Modifier.height(Gap))
                        Box(Modifier.glass()) { ModeStrip(state) }
                    }
                }
            } else if (over) {
                // As low as the parts allow, so that much of the picture is free.
                val ch = 184.dp + if (big) 72.dp else if (w - Gap * 2 < 330.dp || state.mode == Mode.Pro) 48.dp else 0.dp
                Column(Modifier.fillMaxSize().padding(horizontal = Gap), horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(4.dp))
                    OptionsLine(state, vertical = false, Modifier.fillMaxWidth().glass().height(48.dp))
                    Box(rest.weight(1f).fillMaxWidth())
                    card(w - Gap * 2, ch)
                    Spacer(Modifier.height(Gap))
                    Box(Modifier.glass()) { ModeStrip(state) }
                    Spacer(Modifier.height(4.dp))
                }
            } else if (w > h) {
                val aspect = 1 / state.ratio.portrait
                val vw = min(w - 48.dp - 244.dp - Gap * 4, (h - Gap * 2) * aspect)
                val cw = min(w - 48.dp - vw - Gap * 4, 340.dp)
                Row(Modifier.fillMaxSize().padding(Gap), Arrangement.spacedBy(Gap, Alignment.CenterHorizontally), Alignment.CenterVertically) {
                    OptionsLine(state, vertical = true, Modifier.width(48.dp).fillMaxHeight())
                    live(image, onTurnOn, Cover.None, finder.size(vw, vw / aspect))
                    Column(Modifier.width(cw).fillMaxHeight(), Arrangement.Center) {
                        card(cw, min(h - Gap * 2 - Strip, if (big) 330.dp else 288.dp))
                        ModeStrip(state)
                    }
                }
            } else {
                val low = h < 760.dp
                val ch = (if (low) 184.dp else 212.dp) + if (big) 72.dp else if (w - Gap * 2 < 330.dp || state.mode == Mode.Pro) 48.dp else 0.dp
                val room = h - ch - Strip - Gap * 2
                // Beside the view only where all six options fit under each other.
                val aside = (room - 48.dp) * .75f < w * .86f && room >= 48.dp * 6
                val ratio = state.ratio.portrait
                val vw = if (aside) min(w - 48.dp - Gap * 3, room * ratio) else min(w - Gap * 2, (room - 48.dp) * ratio)
                Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (aside) {
                        Row(Modifier.weight(1f).fillMaxWidth().padding(horizontal = Gap), Arrangement.spacedBy(Gap), Alignment.CenterVertically) {
                            live(image, onTurnOn, Cover.None, finder.size(vw, vw / ratio))
                            OptionsLine(state, vertical = true, Modifier.weight(1f).height((vw / ratio).coerceIn(48.dp * 6, room)))
                        }
                    } else {
                        OptionsLine(state, vertical = false, Modifier.fillMaxWidth().height(48.dp).padding(horizontal = Gap))
                        Box(Modifier.weight(1f), Alignment.Center) { live(image, onTurnOn, Cover.None, finder.size(vw, vw / ratio)) }
                    }
                    Spacer(Modifier.height(Gap))
                    card(w - Gap * 2, ch)
                    ModeStrip(state)
                }
            }
        }
        state.frames.firstOrNull { it.id == state.review }?.let { frame -> Review(state, frame, panels) }
        if (state.talk != null) {
            // Above the keyboard, and never over the shutter.
            val keys = WindowInsets.ime.getBottom(LocalDensity.current)
            val broad = LocalDensity.current.fontScale > 1.3f
            OverFoot({ panels().let { r ->
                val foot = kotlin.math.min(r.bottom, (rootSize.height - keys).toFloat())
                if (broad && rootSize.height > rootSize.width) Rect(0f, r.top, rootSize.width.toFloat(), foot) else Rect(r.left, r.top, r.right, foot)
            } }) { WishPanel(state) }
        }
        if (state.tray) OverFoot(panels) { Tray(state, onDebug) }
        if (state.asking) {
            // Large text needs the full width of a phone held upright.
            val broad = LocalDensity.current.fontScale > 1.3f
            OverFoot({ panels().let { if (broad && rootSize.height > rootSize.width) Rect(0f, it.top, rootSize.width.toFloat(), it.bottom) else it } }) { FirstUse(state::agree, Modifier.fillMaxWidth()) }
        }
        Flight(state, { viewAt.translate(-rootAt.x, -rootAt.y) }, { thumbAt.translate(-rootAt.x, -rootAt.y) })
        if (state.viewing) GalleryScreen(state)
        if (state.settings) SettingsScreen(state)
    }
}

/** Dark glass behind controls that lie on the picture. Dark enough to read on a white wall. Touches stop here. */
@Composable
private fun Modifier.glass() = clip(remember { Squircle(24.dp) }).background(Color(0xCC000000)).pointerInput(Unit) { detectTapGestures { } }

/** The recording clock and the scripted level. Both stop with the recording. */
@Composable
private fun Clocks(state: FinderState) {
    if (state.partyOn) {
        LaunchedEffect(state) { while (true) { delay(1000); state.tick() } }
        // The screen going dark would end it.
        val view = androidx.compose.ui.platform.LocalView.current
        androidx.compose.runtime.DisposableEffect(view) { view.keepScreenOn = true; onDispose { view.keepScreenOn = false } }
    }
    if (!state.recording || state.paused) return
    LaunchedEffect(state) { while (true) { delay(1000); state.tick() } }
    LaunchedEffect(state) {
        var t = 0f
        while (true) { delay(120); t += .12f; state.level = .5f + .2f * sin(t * 3.1f) + .14f * sin(t * 7.7f) }
    }
}

/** Hands every setting to the camera when it changes, and again when the camera starts or is swapped. */
@Composable
private fun CameraSettings(state: FinderState) {
    LaunchedEffect(state, state.capabilities) { state.fit() }
    val camera = state.camera ?: return
    LaunchedEffect(camera) { state.prove() }
    LaunchedEffect(camera.status) {
        // Losing the picture mid-way leaves the coach nothing to follow.
        if (state.live && camera.status != CameraStatus.Running) { if (state.coach.active) state.cancelCoach(); state.unfocus() }
    }
    LaunchedEffect(camera) { snapshotFlow { when (state.mode) { Mode.Photo -> Enhance.Photo; Mode.Night -> Enhance.Night; else -> Enhance.None } }.collect(camera::enhance) }
    if (camera.status != CameraStatus.Running) return
    val turnedTo = androidx.compose.ui.platform.LocalConfiguration.current.orientation
    LaunchedEffect(camera, camera.front, camera.session, turnedTo) { state.watchShape() }
    LaunchedEffect(camera, camera.front, camera.session, state.ratio) { state.chooseSize() }
    LaunchedEffect(camera, camera.front, camera.session) {
        launch { snapshotFlow { state.zoom.value * state.coachZoom.value }.collect(camera::zoom) }
        launch { snapshotFlow { state.manual }.collect(camera::manual) }
        launch { snapshotFlow { state.exposureStep }.collect(camera::exposure) }
        launch {
            // Faces are looked for only while someone needs them.
            snapshotFlow { state.seesPeople }.distinctUntilChanged().collect { on ->
                if (on) camera.faceWatcher = { frame -> launch { state.sees(frame) } } else { camera.faceWatcher = null; state.blind() }
            }
        }
        launch { snapshotFlow { state.torch }.collect(camera::torch) }
        launch { snapshotFlow { state.mode == Mode.Night }.collect(camera::nightBoost) }
    }
}

@Composable
private fun OptionsLine(state: FinderState, vertical: Boolean, modifier: Modifier) {
    val parts = buildList<@Composable () -> Unit> {
        if (state.live && state.capabilities.hasFlash && state.mode != Mode.Auto) add {
            Press(if (state.torch) "Turn the light off" else "Turn the light on", { state.torch = !state.torch }) { Glyph(if (state.torch) Icon.Flash else Icon.FlashOff) }
        }
        if (state.partyOn) {
            // Nothing to change now. The sign is on the picture.
        } else if (state.recording) {
            if (!vertical) add {
                Row(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, verticalAlignment = Alignment.CenterVertically) {
                    Canvas(Modifier.size(8.dp)) { drawCircle(Ink.Ember) }
                    Words(if (state.paused) "Paused" else "Recording", Type.Label, Modifier.padding(start = 8.dp))
                }
            }
            // Balances the light button, so the words sit in the middle.
            if (!vertical) add { Spacer(Modifier.size(48.dp)) }
        } else {
            if (state.mode != Mode.Video && state.mode != Mode.Auto) add {
                val times = listOf(0, 3, 5, 10)
                Press(if (state.timer == 0) "Timer off" else "Timer, ${state.timer} seconds", { state.timer = times[(times.indexOf(state.timer) + 1) % 4] }) {
                    if (state.timer == 0) Glyph(Icon.Timer) else Words("${state.timer} s", Type.Label, maxLines = 1)
                }
            }
            add { Press("Picture shape ${state.ratio.title}", { state.ratio = Ratio.entries[(state.ratio.ordinal + 1) % 4] }) { Words(state.ratio.title, Type.Label, maxLines = 1) } }
            if (!state.live || state.capabilities.hasFront && state.capabilities.hasBack) add {
                Press(if (state.live) "Switch camera" else "Next sample scene", state::flip) { Glyph(Icon.Flip) }
            }
            if (state.mode == Mode.Photo && (!state.live || state.camera?.status == CameraStatus.Running)) add { Press("Say what you want", state::openTalk) { Glyph(Icon.Mic) } }
            // Looks cannot be drawn over the live camera yet, so they are offered on the sample scenes only.
            if (!state.live) add {
                val names = listOf(null) + SampleLooks.names
                Press("Look, ${state.look ?: "none"}", { state.look = names[(names.indexOf(state.look) + 1) % names.size] }) { Words(state.look ?: "Look", Type.Label) }
            }
            add { Press(if (state.tray) "Close options" else "Options", { state.tray = !state.tray }) { Glyph(if (state.tray) Icon.Close else Icon.Options) } }
        }
    }
    if (vertical) Column(modifier, Arrangement.SpaceBetween, Alignment.CenterHorizontally) { parts.forEach { it() } }
    else Row(modifier, Arrangement.SpaceBetween, Alignment.CenterVertically) { parts.forEach { it() } }
}

/** Lies over the foot of the picture, so the shutter stays free. */
@Composable
private fun OverFoot(view: () -> Rect, content: @Composable () -> Unit) {
    val at = view()
    if (at.isEmpty) return
    val density = LocalDensity.current
    Box(
        Modifier.offset { IntOffset(at.left.roundToInt(), at.top.roundToInt()) }.size(with(density) { at.width.toDp() }, with(density) { at.height.toDp() }).padding(10.dp),
        Alignment.BottomCenter,
    ) { content() }
}

/** Switches for things used now and then. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Tray(state: FinderState, onDebug: (() -> Unit)?) = FlowRow(
    Modifier.fillMaxWidth().background(Color(0xF0000000), Squircle(28.dp)).verticalScroll(rememberScrollState()).padding(14.dp),
    Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Arrangement.spacedBy(8.dp),
) {
    if (state.mode.coached) Chip("Auto zoom", state.autoZoom, { state.chooseAutoZoom(!state.autoZoom) })
    Chip("Grid", state.grid, { state.grid = !state.grid })
    Chip("Level", state.levelOn, { state.levelOn = !state.levelOn })
    if (state.live) Chip("Histogram", state.histogram, { state.histogram = !state.histogram })
    if (state.live && state.mode == Mode.Video) {
        if (60 in state.capabilities.frameRates) Chip("60 frames a second", state.sixty, { state.sixty = !state.sixty })
        if (state.capabilities.steadyVideo) Chip("Steady", state.steady, { state.steady = !state.steady })
    }
    if (state.live && state.mode != Mode.Video && state.mode != Mode.Pro && state.capabilities.steadyPhoto) Chip("Steady", state.steadyLens, { state.steadyLens = !state.steadyLens })
    Chip("Settings", false, { state.tray = false; state.settings = true })
    if (onDebug != null) Chip("Preview build", false, { state.tray = false; onDebug() })
}

@Composable
private fun ModeStrip(state: FinderState) {
    // The strip keeps its place while recording, so nothing jumps.
    if (state.recording || state.partyOn) Box(Modifier.fillMaxWidth().height(Strip).dotGrid())
    else PeekStrip(state.modes, state.mode, Mode::title, state::choose, Modifier.dotGrid())
}

@Composable
private fun ControlCard(
    state: FinderState, stacked: Boolean, narrow: Boolean, modifier: Modifier, over: Boolean, onThumb: (Rect) -> Unit,
) {
    GlowCard(state.glow, if (over) modifier.pointerInput(Unit) { detectTapGestures { } } else modifier, clear = if (over) .8f else 1f) {
        Column(Modifier.fillMaxSize().padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
                when {
                    state.recording -> RecordingInfo(state)
                    state.mode == Mode.Auto -> PartyInfo(state)
                    state.coach.active -> CoachInfo(state)
                    state.mode == Mode.Pro -> ProInfo(state)
                    else -> ZoomInfo(state)
                }
            }
            val coachButton: @Composable (Modifier) -> Unit = { m ->
                // On narrow cards two words need the whole pill.
                val icon = { i: Icon -> i.takeIf { !narrow || stacked } }
                val phase = state.coach.phase
                if (state.mode.coached && (!state.live || state.camera?.status == CameraStatus.Running)) when {
                    phase == CoachPhase.LimitReached || phase == CoachPhase.SwitchedOff -> Pill("Close", icon(Icon.Close), state::cancelCoach, m, stacked)
                    (phase == CoachPhase.Ready || phase.message) && !state.coach.local -> Pill("Scan again", icon(Icon.Frames), state::find, m, stacked)
                    phase != CoachPhase.Idle && !state.coach.local -> Pill("Cancel", icon(Icon.Close), state::cancelCoach, m, stacked)
                    else -> Pill("Find the shot", icon(Icon.Frames), state::find, m, stacked)
                }
            }
            if (stacked && !state.recording && state.mode.coached) { coachButton(Modifier.fillMaxWidth()); Spacer(Modifier.height(4.dp)) }
            Box(Modifier.fillMaxWidth()) {
                val shutter = if (state.partyOn) 92.dp else if (narrow) 76.dp else 84.dp
                val look = when {
                    state.recording -> ShutterLook.Recording
                    state.mode == Mode.Auto -> if (state.partyOn) ShutterLook.Stop else ShutterLook.Start
                    state.mode == Mode.Video -> ShutterLook.Video
                    state.coach.phase == CoachPhase.Ready -> ShutterLook.CoachReady
                    else -> ShutterLook.Photo
                }
                if (state.recording) {
                    Row(Modifier.align(Alignment.Center), Arrangement.spacedBy(shutter + if (stacked) 28.dp else 56.dp)) {
                        val fill = Color(0xFF2A1916)
                        RoundButton(if (state.paused) Icon.Resume else Icon.Pause, if (state.paused) "Resume" else "Pause", { state.paused = !state.paused }, fill = fill)
                        RoundButton(Icon.Photo, "Take a photo while recording", { state.take() }, fill = fill)
                    }
                } else Row(Modifier.align(Alignment.CenterStart), Arrangement.spacedBy(if (narrow) 4.dp else 10.dp)) {
                    Thumbnail(state, onThumb)
                    if (!stacked) AutoButton(state)
                }
                if (stacked && !state.recording) AutoButton(state, Modifier.align(Alignment.CenterEnd))
                Shutter(look, state::press, Modifier.align(Alignment.Center), shutter, if (state.autoArmed) ({ state.autoFill }) else null)
                if (!stacked && !state.recording) coachButton(Modifier.align(Alignment.CenterEnd).width(if (narrow) 114.dp else 140.dp))
            }
        }
    }
}

/** The photo takes itself, or it does not. Says which in words, as colour alone is easy to misread. */
@Composable
private fun AutoButton(state: FinderState, modifier: Modifier = Modifier) {
    if (!state.live || !state.mode.coached) return
    val on = state.autoShutter
    Press(if (on) "Auto shutter, on" else "Auto shutter, off", { state.chooseAutoShutter(!on) }, modifier) {
        Column(
            Modifier.defaultMinSize(48.dp, 48.dp).background(if (on) Ink.White else Ink.Surface, remember { Squircle(16.dp) }).padding(horizontal = 9.dp),
            Arrangement.Center, Alignment.CenterHorizontally,
        ) {
            val ink = if (on) Ink.Black else Ink.White
            Words("Auto", Type.Button, color = ink, maxLines = 1)
            Words(if (on) "on" else "off", Type.Button, color = ink.copy(alpha = .75f), maxLines = 1)
        }
    }
}

/** One ring, and a word for each thing it can turn. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProInfo(state: FinderState) = Column(horizontalAlignment = Alignment.CenterHorizontally) {
    val pro = state.pro
    val offered = pro.offered
    val dial = state.dial.takeIf { it in offered } ?: offered.first()
    val ring = pro.rings.getValue(dial)
    val text = ring.text
    Box(Modifier.heightIn(min = 28.dp), Alignment.Center) {
        // Dots are for numbers. Auto and the names of lights are words.
        if (text.any { it.isLetter() }) Words(text, Type.Headline)
        else Row(verticalAlignment = Alignment.Bottom) {
            Spacer(Modifier.width(20.dp))
            DotNumber(text, "$text ${ring.spec.unit}", instant = { ring.moving })
            // "EV" already stands below as the name of the ring.
            Words(ring.spec.unit.takeIf { it != dial.title }.orEmpty(), Type.Label, Modifier.width(20.dp), Ink.Muted, maxLines = 1)
        }
    }
    key(dial) { Ring(ring, Modifier.padding(top = 4.dp)) }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val each = max(48.dp, maxWidth / offered.size)
        // In two lines all names fit side by side. Large text has no height for that, and scrolls.
        val fold = LocalDensity.current.fontScale <= 1.3f
        val names: @Composable () -> Unit = {
            offered.forEach { d ->
                Press(d.title, { state.dial = d }, Modifier.widthIn(min = each).semantics { selected = d == dial }) {
                    Words(if (fold) d.title.replace(' ', '\n') else d.title, if (d == dial) Type.Selected else Type.Label, Modifier.padding(horizontal = 5.dp), color = if (d == dial) Ink.White else Color(0xFFB9B9C6), maxLines = if (fold) 2 else 1)
                }
            }
        }
        // The landscape card is narrow but tall: two rows beat a name scrolled out of sight.
        if (state.viewSize.width > state.viewSize.height) FlowRow(horizontalArrangement = Arrangement.Center) { names() }
        else {
            val scroll = rememberScrollState()
            // The one in use is never cut off at the edge.
            LaunchedEffect(dial, scroll.maxValue) { scroll.animateScrollTo(scroll.maxValue * offered.indexOf(dial) / (offered.size - 1).coerceAtLeast(1)) }
            Row(Modifier.horizontalScroll(scroll)) { names() }
        }
    }
}

@Composable
private fun ZoomInfo(state: FinderState) = Column(horizontalAlignment = Alignment.CenterHorizontally) {
    val ring = state.zoom
    Row(verticalAlignment = Alignment.Bottom) {
        Spacer(Modifier.width(16.dp))
        DotNumber(ring.text, "${ring.text} times zoom", instant = { ring.moving })
        Words(ring.spec.unit, Type.Label, Modifier.width(16.dp), Ink.Muted)
    }
    Spacer(Modifier.height(6.dp))
    Ring(ring)
}

@Composable
private fun CoachInfo(state: FinderState) = Column(horizontalAlignment = Alignment.CenterHorizontally) {
    val phase = state.coach.phase
    val target = state.coach.target
    val line = when (phase) {
        CoachPhase.Guiding -> state.direction
        CoachPhase.Almost -> "Almost there"
        CoachPhase.Merged -> "That's it"
        CoachPhase.Ready -> when {
            state.tooFar -> StepCloser
            !state.live -> if (target?.good == true) "Already a good shot" else target?.tip ?: "Take the photo"
            // Only the score may say so.
            state.goodShot -> "Good shot"
            // Nothing to move. What could still be done comes below, from the scan.
            target?.good == true && state.missing == null -> "Your view is the best one"
            else -> target?.tip.takeIf { target?.good != true } ?: state.missing?.fix ?: "Take the photo"
        }
        CoachPhase.Lost -> state.direction
        CoachPhase.NothingFound -> "No clear shot here"
        CoachPhase.Offline -> "No connection"
        CoachPhase.LimitReached -> "No scans left today"
        CoachPhase.Failed -> "No picture to look at"
        CoachPhase.TimedOut -> "That took too long"
        CoachPhase.SlowDown -> "Too many scans"
        CoachPhase.SwitchedOff -> "Scanning is switched off"
        else -> "Looking at the scene"
    }
    val big = LocalDensity.current.fontScale > 1.3f
    // At large text sizes the headline is already large; the scale gives way to the words.
    Words(line, if (big) Type.Selected else Type.Headline, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    // The debug tools can switch the AI for made-up answers. Then every state over a real picture says so.
    val madeUp = if (state.live && state.scripting) "Made-up answer" else null
    val under = when (phase) {
        CoachPhase.Guiding, CoachPhase.Almost -> target?.subject ?: madeUp
        CoachPhase.Lost -> "The shot is out of view"
        CoachPhase.NothingFound -> state.coach.note ?: "Step closer or turn a little"
        CoachPhase.Offline -> "You can still take photos"
        CoachPhase.LimitReached -> "Works again ${state.coach.note}"
        CoachPhase.Failed, CoachPhase.SwitchedOff -> "You can still take photos"
        CoachPhase.TimedOut -> "Try again, or just take the photo"
        CoachPhase.SlowDown -> "Try again in a minute"
        CoachPhase.Ready -> if (target?.good == true) target.tip ?: madeUp else madeUp
        else -> madeUp
    }
    if (under == null && state.improving && phase.tracking && !big) Words("The AI is looking too", Type.Body, Modifier.padding(top = 2.dp), Ink.Muted)
    if (under != null) Words(under, Type.Body, Modifier.padding(top = 2.dp), Color(0xFFE3D6DE))
    if (phase.aligning && !big) Closeness(state::closeness, Modifier.padding(top = 6.dp))
    // The coach has done its part. From here the zoom is the user's again.
    if (phase == CoachPhase.Ready && !big && under == null) Ring(state.zoom, Modifier.padding(top = 6.dp))
}

/** Before: what to wait for. While it is on: for how long, and how many good ones there are. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PartyInfo(state: FinderState) = Column(horizontalAlignment = Alignment.CenterHorizontally) {
    if (state.partyOn) {
        val m = state.seconds / 60; val s = state.seconds % 60
        DotNumber("%02d:%02d".format(m, s), "On for $m minutes $s seconds", pitch = 5.dp)
        Words(if (state.picked == 0) "Waiting for a good moment" else if (state.picked == 1) "1 good photo so far" else "${state.picked} good photos so far", Type.Selected, Modifier.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite })
        if (state.warm) Words("Phone is warm, taking fewer", Type.Body, Modifier.padding(top = 2.dp), Ink.Muted)
    } else Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) {
        Party.entries.forEach { p -> Chip(p.title, state.party == p, { state.choose(p) }) }
        if (state.party == Party.Fireworks) Chip("On a stand", state.stand, { state.stand = !state.stand })
    }
}

@Composable
private fun RecordingInfo(state: FinderState) = Column(horizontalAlignment = Alignment.CenterHorizontally) {
    val m = state.seconds / 60
    val s = state.seconds % 60
    DotNumber("%02d:%02d".format(m, s), "$m minutes $s seconds", pitch = 6.dp)
    Row(Modifier.padding(top = 12.dp).semantics(mergeDescendants = true) { contentDescription = "Sound level, sample" }, verticalAlignment = Alignment.CenterVertically) {
        Glyph(Icon.Mic, size = 20.dp)
        Spacer(Modifier.width(10.dp))
        val dots = remember { DotBatch(LevelDots) }
        Canvas(Modifier.size(9.dp * LevelDots, 12.dp)) {
            val lit = (state.level * LevelDots).toInt().coerceIn(1, LevelDots - 1)
            fun at(i: Int) = (i + .5f) * 9.dp.toPx()
            drawIntoCanvas {
                for (i in 0 until lit) dots.add(at(i), center.y)
                dots.draw(it.nativeCanvas, 2.dp.toPx(), Ink.White)
                for (i in lit + 1 until LevelDots) dots.add(at(i), center.y)
                dots.draw(it.nativeCanvas, 1.3.dp.toPx(), Ink.White, .4f)
            }
            drawCircle(Ink.Lime, 2.4.dp.toPx(), Offset(at(lit), center.y))
        }
    }
}

private const val LevelDots = 18

@Composable
private fun rememberLook(name: String?) = remember(name) { SampleLooks.preview(name)?.let(ColorFilter::colorMatrix) }

/** Opens the last photo. Until there is one it is only a dark square, not a button. */
@Composable
private fun Thumbnail(state: FinderState, onPlaced: (Rect) -> Unit) {
    val shot = state.shot
    val shape = remember { Squircle(14.dp) }
    val filter = rememberLook(shot?.look)
    val place = Modifier.onGloballyPositioned { onPlaced(it.boundsInRoot()) }
    if (shot == null) Box(place.size(48.dp).background(Ink.Surface, shape).semantics { contentDescription = "No photo yet" })
    else Press("Open the last photo", { state.start = null; state.viewing = true }, place.semantics { if (state.waiting.isNotEmpty()) stateDescription = "${state.waiting.size} not saved yet" }) {
        val count = state.waiting.size
        if (count > 0) Words("$count", Type.Button, Modifier.align(Alignment.TopEnd).offset(5.dp, (-5).dp).zIndex(1f).defaultMinSize(20.dp, 20.dp).background(Ink.White, CircleShape).padding(horizontal = 6.dp, vertical = 1.dp), Ink.Black, maxLines = 1)
        Canvas(Modifier.size(48.dp).clip(shape).background(Ink.Surface)) {
            if (state.flight.value >= 1f) drawShot(shot, Rect(Offset.Zero, size), filter)
        }
    }
}

/** The finished photo over the live view, right after it was taken. The shutter stays free, and leaving loses nothing. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Review(state: FinderState, frame: Frame, view: () -> Rect) {
    val at = view()
    if (at.isEmpty) return
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    var sure by remember(frame.id) { mutableStateOf(false) }
    val picture = state.shot?.takeIf { it.frame?.id == frame.id }?.picture ?: return
    // The quick photo goes over softly into the finished one.
    val last = remember(frame.id) { arrayOf(picture, null) }
    if (last[0] !== picture) { last[1] = last[0]; last[0] = picture }
    val fade = remember(picture) { Animatable(if (last[1] != null) 1f else 0f) }
    LaunchedEffect(fade) { fade.animateTo(0f, tween(350)) }
    Box(
        Modifier.offset { IntOffset(at.left.roundToInt(), at.top.roundToInt()) }.size(with(density) { at.width.toDp() }, with(density) { at.height.toDp() })
            .background(Ink.Black).semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Column(Modifier.fillMaxSize().padding(8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
            Press("Your photo. Open it to change it", { state.start = frame.id; state.leaveReview(); state.viewing = true }, Modifier.weight(1f).fillMaxWidth(), give = .98f) {
                Image(picture, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                last[1]?.let { o -> Image(o, null, Modifier.fillMaxSize().graphicsLayer { alpha = fade.value }, contentScale = ContentScale.Fit) }
            }
            if (sure) Words("Delete it for good?", Type.Label)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (sure) { Chip("Keep", false, { sure = false }); Chip("Delete", true, { state.delete(Item(frame, null)) }) }
                else { Chip("Save", true, { state.save(frame) }); Chip("Delete", false, { sure = true }); Chip("Later", false, state::leaveReview) }
            }
        }
    }
}

/** The photo shrinking into the thumbnail. */
@Composable
private fun Flight(state: FinderState, from: () -> Rect, to: () -> Rect) {
    val filter = rememberLook(state.shot?.look)
    Canvas(Modifier.fillMaxSize()) {
        val t = state.flight.value
        val shot = state.shot
        if (t > 0f && t < 1f && shot != null) drawShot(shot, lerp(from(), to(), t), filter)
    }
}
