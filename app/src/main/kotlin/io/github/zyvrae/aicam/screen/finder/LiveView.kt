package io.github.zyvrae.aicam.screen.finder

import io.github.zyvrae.aicam.coach.Party
import androidx.compose.foundation.Canvas
import io.github.zyvrae.aicam.design.Icon
import io.github.zyvrae.aicam.control.RoundButton
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import io.github.zyvrae.aicam.coach.CoachPhase
import io.github.zyvrae.aicam.control.FramePainter
import io.github.zyvrae.aicam.design.DotBatch
import io.github.zyvrae.aicam.design.DotNumber
import io.github.zyvrae.aicam.design.Ink
import io.github.zyvrae.aicam.design.Squircle
import io.github.zyvrae.aicam.design.addSquircle
import io.github.zyvrae.aicam.engine.CameraStatus
import io.github.zyvrae.aicam.engine.fake.SampleLooks
import io.github.zyvrae.aicam.engine.fake.SceneHeight
import io.github.zyvrae.aicam.engine.fake.SceneWidth
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.delay

/** How much of the picture lies under controls, on each side. [edge]: the picture ends where the screen does, so it needs no round corners. */
data class Cover(val left: Dp, val top: Dp, val right: Dp, val bottom: Dp, val edge: Boolean = false) { companion object { val None = Cover(0.dp, 0.dp, 0.dp, 0.dp) } }

/**
 * The picture and everything drawn on it. Composition is idle while things move.
 * [onTurnOn] is given when the camera may not be used yet; the sample scene then offers to turn it on.
 */
@Composable
fun LiveView(state: FinderState, image: ImageBitmap, onTurnOn: (() -> Unit)?, modifier: Modifier = Modifier, cover: Cover = Cover.None) {
    val density = LocalDensity.current.density
    val frames = remember(density) { FramePainter(density) }
    val field = remember { ScanField() }
    val mark = remember { Path() }
    val marks = remember { DotBatch(64) }
    val corners = remember { Path().apply { fillType = PathFillType.EvenOdd } }
    val filter = remember(state.look) { SampleLooks.preview(state.look)?.let(ColorFilter::colorMatrix) }
    var clock by remember { mutableFloatStateOf(0f) }
    val phase = state.coach.phase
    val live = state.live
    val status = state.camera?.status
    val shown = !live || status == CameraStatus.Running

    if (phase == CoachPhase.Scanning) LaunchedEffect(Unit) {
        val start = withFrameNanos { it }
        while (true) withFrameNanos { clock = (it - start) / 1e9f }
    }
    if (state.watching || state.checksShape) PhoneMotion(state)
    if (live && (state.anyone || state.coach.phase == CoachPhase.Ready)) PhoneLean(state)
    if (state.autoArmed) LaunchedEffect(state) { try { while (true) { state.tickAuto(); delay(33) } } finally { state.tickAuto() } }
    if (phase.tracking) LaunchedEffect(state) { while (true) { state.follow(); delay(33) } }

    Box(
        modifier.then(if (live || cover.edge) Modifier else Modifier.clip(Squircle(Corner)))
            .onSizeChanged { state.density = density; state.resized(it.toSize()) }
            .pointerInput(state) {
                detectTransformGestures { _, pan, zoom, _ -> if (zoom != 1f) state.pinch(zoom) else state.drag(pan) }
            }
            .pointerInput(state) { detectTapGestures(onLongPress = { state.focusAt(it, true) }) { if (state.focus?.locked == true) state.unfocus() else state.focusAt(it, false) } }
            .semantics { contentDescription = if (live) "Camera view" else "Sample scene, ${state.scene.title}" },
    ) {
        if (live) state.camera?.Viewfinder(Modifier.fillMaxSize())
        if (state.levelOn && shown && !state.coach.active) Level()
        Canvas(Modifier.fillMaxSize()) {
            if (!live) scene(image, state, filter)
            if (shown) {
                if (state.grid) thirds()
                if (state.scan.value > 0f) field.draw(this, state, clock)
                // Beside the picture lie the options. Nothing of the scene belongs there.
                clipRect { if (cover.bottom == 0.dp && cover.right == 0.dp || state.coach.active) drawFrames(state, frames, clock); if (state.anyone && !state.coach.active) faceMarks(state, marks) }
                if (state.coach.phase == CoachPhase.Lost) edgeArrow(state.gap(size), mark)
                state.focus?.let { focusPoint(it, mark, state.capabilities.manual.exposureSteps) }
            }
            val shut = state.blink.value * size.height / 2
            if (shut > 0f) {
                drawRect(Color.Black, size = Size(size.width, shut))
                drawRect(Color.Black, Offset(0f, size.height - shut), Size(size.width, shut))
            }
            if (live && !cover.edge) {
                // The camera draws in its own layer, which a clip may not reach. Cover its corners instead.
                corners.rewind()
                corners.fillType = PathFillType.EvenOdd
                corners.addRect(Rect(Offset.Zero, size).inflate(1f))
                corners.addSquircle(Rect(Offset.Zero, size), Corner.toPx())
                drawPath(corners, Ink.Black)
            }
        }
        // Words and buttons keep clear of the controls.
        Box(Modifier.fillMaxSize().padding(cover.left, cover.top, cover.right, cover.bottom)) {
            val small = state.viewSize.minDimension / density / LocalDensity.current.fontScale < 270
            if (!shown && status != null) {
                Box(Modifier.fillMaxSize().background(Ink.Black))
                CameraMessage(status, small, { state.camera.retry() }, Modifier.align(Alignment.Center))
            }
            if (live && shown && state.histogram) Histogram(state, Modifier.align(Alignment.TopStart).padding(16.dp))
            // Only what the camera confirmed.
            val held = state.camera?.held
            if (state.focus?.locked == true && held != null && (held.focus || held.brightness)) Note(
                if (held.focus && held.brightness) "Focus and brightness locked" else if (held.focus) "Focus locked" else "Brightness locked",
                Modifier.align(Alignment.TopCenter).padding(top = 18.dp),
            )
            else if (shown && state.talk == null && !state.recording && state.mode != Mode.Video) Column(Modifier.align(Alignment.TopCenter).padding(10.dp), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
                if (state.mode.coached) state.wish?.let { WishChip(it, "Clear the wish", state::type, state::clearWish) }
                if (live && state.look == Mono) WishChip("Next photos in black and white", "Back to colour", { }, { state.look = null })
            }
            val note = when {
                !live -> if (small) "Sample" else "Sample, not saved"
                !shown -> null
                state.said != null -> state.said
                state.recording -> if (small) "Not saved" else "Video is not saved yet"
                state.mode == Mode.Auto -> if (state.partyOn) "Auto photos is on" else if (state.party == Party.Fireworks) "Point at the sky, then start" else "Point at the people, then start"
                state.mode == Mode.Portrait -> "Blur comes later"
                state.mode == Mode.Night -> if (state.camera?.enhanced != null) "Your phone's night mode is on" else "Merges several photos. Hold still"
                else -> null
                // One hint at a time. With a frame on screen the words are in the card below.
            } ?: if (live && shown && !state.coach.active) state.hint ?: if (!state.autoArmed) null else if (state.filling && state.goodShot) "Good shot, hold still" else state.missing?.fix else null
            Column(Modifier.align(Alignment.BottomCenter).padding(bottom = 22.dp, start = 12.dp, end = 12.dp), Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) {
                val links = LocalUriHandler.current
                state.qr?.let { QrChip(it, { links.openUri(it) }, { state.qr = null }) }
                if (!live && onTurnOn != null && !state.coach.active && !state.recording) LightPill("Turn on the camera", onTurnOn)
                val trouble = state.trouble
                if (trouble != null) TroubleNote(trouble, small, state::tryAgain, state::letGo) else if (note != null) Note(note)
                if (live && shown && trouble == null && state.closer) LightPill("Closer", state::goCloser)
                if (state.coach.phase.tracking && (state.coach.ideas.size > 1 || state.coach.local)) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (state.coach.ideas.size > 1) IdeaPill(state, Modifier.weight(1f, fill = false))
                    // Nobody asked for this frame, so it can be sent away.
                    if (state.coach.local) RoundButton(Icon.Close, "Hide the frame", state::hideFrame, fill = Color(0xCC000000))
                }
            }
        }
        if (shown) state.focus?.let { LockButton(it, state) }
        if (state.countdown > 0) DotNumber(
            state.countdown.toString(), "${state.countdown} seconds", Modifier.align(Alignment.Center), pitch = 22.dp, edge = true,
        )
    }
}

private val Corner = 34.dp

/** Four small dots around each face the phone follows, so it is clear that it saw them. */
private fun DrawScope.faceMarks(state: FinderState, dots: DotBatch) {
    val main = io.github.zyvrae.aicam.coach.PeopleFraming.main(state.faces)
    for (f in main.take(12)) for (sx in -1..1 step 2) for (sy in -1..1 step 2)
        dots.add((f.x + sx * f.width * .62f) * size.width, (f.y + sy * f.height * .62f) * size.height)
    drawIntoCanvas {
        dots.draw(it.nativeCanvas, 3.2f * density, Color.Black, .45f, clear = false)
        dots.draw(it.nativeCanvas, 2f * density, Ink.White, .85f)
    }
}

private fun DrawScope.scene(image: ImageBitmap, state: FinderState, filter: ColorFilter?) {
    val s = state.scale(size)
    val left = center.x - (SceneWidth / 2 + state.pan.x) * s
    val top = center.y - (SceneHeight / 2 + state.pan.y) * s
    drawImage(
        image, dstOffset = IntOffset(left.roundToInt(), top.roundToInt()),
        dstSize = IntSize((SceneWidth * s).roundToInt(), (SceneHeight * s).roundToInt()), colorFilter = filter,
    )
}

private fun DrawScope.drawFrames(state: FinderState, painter: FramePainter, clock: Float) = with(painter) {
    // Frames promise a coach. Modes without one stay clear.
    if (state.recording || !state.mode.coached) return@with
    val s = state.scale(size)
    // At most the whole view, drawn a little inside its edge.
    val most = Size(size.width - 16.dp.toPx(), size.height - 16.dp.toPx())
    val crop = if (state.coach.phase == CoachPhase.Ready) most else state.crop().let { Size((it.width * s).coerceAtMost(most.width), (it.height * s).coerceAtMost(most.height)) }
    val framed = state.framed.value
    val rest = Size(size.width - 72.dp.toPx(), size.height - (if (size.height > size.width) 104 else 72).dp.toPx())
    val fixed = Size(rest.width + (crop.width - rest.width) * framed, rest.height + (crop.height - rest.height) * framed)
    val breath = if (state.coach.phase == CoachPhase.Scanning) .72f + .28f * sin(clock * 2 * PI.toFloat()) else 1f
    val alpha = when { (!state.coach.active || state.coach.phase.message) && framed < .01f -> .75f; else -> breath }
    fixed(center, fixed, alpha, state.closed.value, faint = !state.coach.phase.tracking)

    if (state.ghost.value > 0f) {
        val gap = state.gap(size)
        val away = state.distanceDp()
        val tuning = state.tuning
        // The ghost leans in as it gets close; at the merge distance the pull is strongest.
        val near = ((tuning.almostAt - away) / (tuning.almostAt - tuning.mergeAt)).coerceIn(0f, 1f)
        ghost(center + gap * (1 - .35f * near), crop, state.ghost.value, near)
    }
}

/** Dots that drift evenly while the coach thinks, then gather on the subject once it knows where that is. */
private class ScanField {
    private val sizes = List(4) { DotBatch(900) }

    fun draw(scope: DrawScope, state: FinderState, clock: Float) = with(scope) {
        val dp = density
        val step = 15 * dp
        val subject = center + state.gap(size)
        val g = state.gather.value
        val nx = (size.width / 2 / step).toInt() + 1
        val ny = (size.height / 2 / step).toInt() + 1
        for (a in -nx..nx) for (b in -ny..ny) {
            var x = center.x + a * step + sin(clock * 1.3f + b * .45f) * 3 * dp
            var y = center.y + b * step + sin(clock * 1.1f + a * .5f) * 3 * dp
            val dx = x - subject.x
            val dy = y - subject.y
            val d = hypot(dx, dy * .75f) / dp
            val pull = 1 - .42f * g * exp(-(d / 120) * (d / 120))
            x = subject.x + dx * pull
            y = subject.y + dy * pull
            val focus = exp(-(d / 105) * (d / 105))
            val weight = .34f * (1 - g) + g * focus
            if (weight > .05f) sizes[(weight * 3.99f).toInt().coerceIn(0, 3)].add(x, y)
        }
        drawIntoCanvas {
            sizes.forEachIndexed { i, batch ->
                val alpha = state.scan.value * (.34f + i * .22f)
                batch.draw(it.nativeCanvas, (1.7f + i * .42f) * dp, Color.Black, alpha * .5f, clear = false)
                batch.draw(it.nativeCanvas, (1f + i * .38f) * dp, Ink.White, alpha)
            }
        }
    }
}

/** Draws a photo into [into], cut from its middle to fit. */
fun DrawScope.drawShot(shot: Shot, into: Rect, filter: ColorFilter?) {
    val p = shot.picture
    val fit = minOf(p.width / into.width, p.height / into.height)
    val w = (into.width * fit).roundToInt().coerceIn(1, p.width)
    val h = (into.height * fit).roundToInt().coerceIn(1, p.height)
    drawImage(
        p, IntOffset((p.width - w) / 2, (p.height - h) / 2), IntSize(w, h),
        IntOffset(into.left.roundToInt(), into.top.roundToInt()), IntSize(into.width.roundToInt(), into.height.roundToInt()), colorFilter = filter,
    )
}
