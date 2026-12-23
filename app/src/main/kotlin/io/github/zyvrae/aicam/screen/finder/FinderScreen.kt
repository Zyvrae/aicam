package io.github.zyvrae.aicam.screen.finder

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import io.github.zyvrae.aicam.coach.CoachPhase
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
import io.github.zyvrae.aicam.design.Glow
import io.github.zyvrae.aicam.design.GlowCard
import io.github.zyvrae.aicam.design.Glyph
import io.github.zyvrae.aicam.design.Icon
import io.github.zyvrae.aicam.design.Ink
import io.github.zyvrae.aicam.design.Squircle
import io.github.zyvrae.aicam.design.Type
import io.github.zyvrae.aicam.design.Words
import io.github.zyvrae.aicam.design.dotGrid
import io.github.zyvrae.aicam.engine.fake.SampleLooks
import kotlinx.coroutines.delay
import kotlin.math.sin

private val Gap = 8.dp
private val Strip = 48.dp

/**
 * Three arrangements of the same parts:
 * tall phones (options above), short phones (options in a column beside the view), and landscape (card on the thumb side).
 * [onOptions] is null when there is nothing behind the options button yet, and the button is then left out.
 */
@Composable
fun FinderScreen(state: FinderState, onOptions: (() -> Unit)?, modifier: Modifier = Modifier) {
    val image = ImageBitmap.imageResource(state.scene.image)
    var viewAt by remember { mutableStateOf(Rect.Zero) }
    var thumbAt by remember { mutableStateOf(Rect.Zero) }
    var rootAt by remember { mutableStateOf(Offset.Zero) }
    val live = remember(state) { movableContentOf<ImageBitmap, Modifier> { img, m -> LiveView(state, img, m) } }

    Clocks(state)
    Box(modifier.fillMaxSize().background(Ink.Black).onGloballyPositioned { rootAt = it.boundsInRoot().topLeft }) {
        BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            val w = maxWidth
            val h = maxHeight
            val font = LocalDensity.current.fontScale
            val big = font > 1.3f
            val finder = Modifier.onGloballyPositioned { viewAt = it.boundsInRoot() }
            val card: @Composable (Dp, Dp) -> Unit = { cw, ch ->
                ControlCard(state, image, cw < 330.dp || big, cw < 380.dp, Modifier.size(cw, ch)) { thumbAt = it }
            }
            if (w > h) {
                val aspect = 1 / state.ratio.portrait
                val vw = min(w - 48.dp - 244.dp - Gap * 4, (h - Gap * 2) * aspect)
                val cw = min(w - 48.dp - vw - Gap * 4, 340.dp)
                Row(Modifier.fillMaxSize().padding(Gap), Arrangement.spacedBy(Gap, Alignment.CenterHorizontally), Alignment.CenterVertically) {
                    OptionsLine(state, onOptions, vertical = true, Modifier.width(48.dp).fillMaxHeight())
                    live(image, finder.size(vw, vw / aspect))
                    Column(Modifier.width(cw).fillMaxHeight(), Arrangement.Center) {
                        card(cw, min(h - Gap * 2 - Strip, if (big) 320.dp else 288.dp))
                        ModeStrip(state)
                    }
                }
            } else {
                val low = h < 760.dp
                val ch = (if (low) 184.dp else 212.dp) + if (big) 72.dp else 0.dp
                val room = h - ch - Strip - Gap * 2
                val aside = (room - 48.dp) * .75f < w * .86f
                val ratio = state.ratio.portrait
                val vw = if (aside) min(w - 48.dp - Gap * 3, room * ratio) else min(w - Gap * 2, (room - 48.dp) * ratio)
                Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (aside) {
                        Row(Modifier.weight(1f).fillMaxWidth().padding(horizontal = Gap), Arrangement.spacedBy(Gap), Alignment.CenterVertically) {
                            live(image, finder.size(vw, vw / ratio))
                            OptionsLine(state, onOptions, vertical = true, Modifier.weight(1f).height(min(vw / ratio, room)))
                        }
                    } else {
                        OptionsLine(state, onOptions, vertical = false, Modifier.fillMaxWidth().height(48.dp).padding(horizontal = Gap))
                        Box(Modifier.weight(1f), Alignment.Center) { live(image, finder.size(vw, vw / ratio)) }
                    }
                    Spacer(Modifier.height(Gap))
                    card(w - Gap * 2, ch)
                    ModeStrip(state)
                }
            }
        }
        Flight(state, image, { viewAt.translate(-rootAt.x, -rootAt.y) }, { thumbAt.translate(-rootAt.x, -rootAt.y) })
    }
}

/** The recording clock and the scripted level. Both stop with the recording. */
@Composable
private fun Clocks(state: FinderState) {
    if (!state.recording || state.paused) return
    LaunchedEffect(state) { while (true) { delay(1000); state.tick() } }
    LaunchedEffect(state) {
        var t = 0f
        while (true) { delay(120); t += .12f; state.level = .5f + .2f * sin(t * 3.1f) + .14f * sin(t * 7.7f) }
    }
}

@Composable
private fun OptionsLine(state: FinderState, onOptions: (() -> Unit)?, vertical: Boolean, modifier: Modifier) {
    val parts = buildList<@Composable () -> Unit> {
        add { Press(state.flash.spoken, { state.flash = Flash.entries[(state.flash.ordinal + 1) % 3] }) { Glyph(state.flash.icon) } }
        if (state.recording) {
            if (!vertical) add {
                Row(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, verticalAlignment = Alignment.CenterVertically) {
                    Canvas(Modifier.size(8.dp)) { drawCircle(Ink.Ember) }
                    Words(if (state.paused) "Paused" else "Recording", Type.Label, Modifier.padding(start = 8.dp))
                }
            }
        } else {
            if (state.mode == Mode.Photo) add {
                val times = listOf(0, 3, 5, 10)
                Press(if (state.timer == 0) "Timer off" else "Timer, ${state.timer} seconds", { state.timer = times[(times.indexOf(state.timer) + 1) % 4] }) {
                    if (state.timer == 0) Glyph(Icon.Timer) else Words("${state.timer} s", Type.Label, maxLines = 1)
                }
            }
            add { Press("Picture shape ${state.ratio.title}", { state.ratio = Ratio.entries[(state.ratio.ordinal + 1) % 4] }) { Words(state.ratio.title, Type.Label, maxLines = 1) } }
            add {
                val names = listOf(null) + SampleLooks.names
                Press("Look, ${state.look ?: "none"}", { state.look = names[(names.indexOf(state.look) + 1) % names.size] }) { Words(state.look ?: "Look", Type.Label) }
            }
        }
        if (onOptions != null) add { Press("Options", onOptions) { Glyph(Icon.Options) } }
    }
    if (vertical) Column(modifier, Arrangement.SpaceBetween, Alignment.CenterHorizontally) { parts.forEach { it() } }
    else Row(modifier, Arrangement.SpaceBetween, Alignment.CenterVertically) { parts.forEach { it() } }
}

@Composable
private fun ModeStrip(state: FinderState) {
    // The strip keeps its place while recording, so nothing jumps.
    if (state.recording) Box(Modifier.fillMaxWidth().height(Strip).dotGrid())
    else PeekStrip(Mode.entries, state.mode, Mode::title, state::choose, Modifier.dotGrid())
}

@Composable
private fun ControlCard(
    state: FinderState, image: ImageBitmap, stacked: Boolean, narrow: Boolean, modifier: Modifier, onThumb: (Rect) -> Unit,
) {
    GlowCard(state.glow, modifier) {
        Column(Modifier.fillMaxSize().padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
                when {
                    state.recording -> RecordingInfo(state)
                    state.coach.active -> CoachInfo(state)
                    else -> ZoomInfo(state)
                }
            }
            val coachButton: @Composable (Modifier) -> Unit = { m ->
                if (state.mode == Mode.Photo) {
                    if (state.coach.active) Pill("Cancel", Icon.Close, state::cancelCoach, m, stacked)
                    else Pill("Find the shot", Icon.Frames, state::find, m, stacked)
                }
            }
            if (stacked && !state.recording) { coachButton(Modifier.fillMaxWidth()); Spacer(Modifier.height(4.dp)) }
            Box(Modifier.fillMaxWidth()) {
                val shutter = if (narrow) 76.dp else 84.dp
                val look = when {
                    state.recording -> ShutterLook.Recording
                    state.mode == Mode.Video -> ShutterLook.Video
                    state.coach.phase == CoachPhase.Ready -> ShutterLook.CoachReady
                    else -> ShutterLook.Photo
                }
                if (state.recording) {
                    Row(Modifier.align(Alignment.Center), Arrangement.spacedBy(shutter + if (stacked) 28.dp else 56.dp)) {
                        val fill = Color(0xFF2A1916)
                        RoundButton(if (state.paused) Icon.Resume else Icon.Pause, if (state.paused) "Resume" else "Pause", { state.paused = !state.paused }, fill = fill)
                        RoundButton(Icon.Photo, "Take a photo while recording", state::take, fill = fill)
                    }
                } else Row(Modifier.align(Alignment.CenterStart), Arrangement.spacedBy(if (narrow) 4.dp else 14.dp)) {
                    Thumbnail(state, image, onThumb)
                    if (!stacked) RoundButton(Icon.Flip, "Next sample scene", state::nextScene)
                }
                if (stacked && !state.recording) RoundButton(Icon.Flip, "Next sample scene", state::nextScene, Modifier.align(Alignment.CenterEnd))
                Shutter(look, state::press, Modifier.align(Alignment.Center), shutter)
                if (!stacked && !state.recording) coachButton(Modifier.align(Alignment.CenterEnd).width(if (narrow) 114.dp else 140.dp))
            }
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
        CoachPhase.Ready -> target?.tip ?: "Ready"
        else -> "Looking at the scene"
    }
    val big = LocalDensity.current.fontScale > 1.3f
    // At large text sizes the headline is already large; the scale gives way to the words.
    Words(line, if (big) Type.Selected else Type.Headline, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    if (phase == CoachPhase.Guiding || phase == CoachPhase.Almost) Words(target?.subject ?: "Demo coach", Type.Body, Modifier.padding(top = 2.dp), Color(0xFFE3D6DE))
    if (state.coach.aligning && !big) Closeness(state::closeness, Modifier.padding(top = 6.dp))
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
private fun Thumbnail(state: FinderState, image: ImageBitmap, onPlaced: (Rect) -> Unit) {
    val shot = state.shot
    val shape = remember { Squircle(14.dp) }
    val filter = remember(state.look) { SampleLooks.preview(state.look)?.let(ColorFilter::colorMatrix) }
    Canvas(
        Modifier.size(48.dp).clip(shape).background(Ink.Surface).onGloballyPositioned { onPlaced(it.boundsInRoot()) }
            .semantics { contentDescription = if (shot == null) "No photo yet" else "Last photo, not saved" },
    ) {
        if (shot != null && shot.scene == state.scene && state.flight.value >= 1f) drawShot(image, shot, Rect(Offset.Zero, size), filter)
    }
}

/** The photo shrinking into the thumbnail. */
@Composable
private fun Flight(state: FinderState, image: ImageBitmap, from: () -> Rect, to: () -> Rect) {
    val filter = remember(state.look) { SampleLooks.preview(state.look)?.let(ColorFilter::colorMatrix) }
    Canvas(Modifier.fillMaxSize()) {
        val t = state.flight.value
        val shot = state.shot
        if (t > 0f && t < 1f && shot != null && shot.scene == state.scene) drawShot(image, shot, flightRect(from(), to(), t), filter)
    }
}
