package io.github.zyvrae.aicam.screen.finder

import androidx.compose.foundation.Canvas
import kotlin.math.roundToInt
import androidx.compose.ui.unit.IntOffset
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.zyvrae.aicam.control.Press
import io.github.zyvrae.aicam.control.RoundButton
import io.github.zyvrae.aicam.design.DotBatch
import io.github.zyvrae.aicam.design.Feel
import io.github.zyvrae.aicam.design.Glyph
import io.github.zyvrae.aicam.design.Icon
import io.github.zyvrae.aicam.design.Ink
import io.github.zyvrae.aicam.design.LocalHaptics
import io.github.zyvrae.aicam.design.Type
import io.github.zyvrae.aicam.design.Words
import io.github.zyvrae.aicam.engine.CameraStatus
import kotlinx.coroutines.launch
import kotlin.math.abs

/** Thirds, thin enough to look past, with a dark edge for bright scenes. */
internal fun DrawScope.thirds() {
    for (i in 1..2) for (pass in 0..1) {
        val color = if (pass == 0) Color.Black else Ink.White
        val alpha = if (pass == 0) .3f else .5f
        val width = (if (pass == 0) 2.4f else 1f) * density
        drawLine(color, Offset(size.width * i / 3, 0f), Offset(size.width * i / 3, size.height), width, alpha = alpha)
        drawLine(color, Offset(0f, size.height * i / 3), Offset(size.width, size.height * i / 3), width, alpha = alpha)
    }
}

/** A dotted horizon that becomes one line when the phone is straight. Sideways phones are measured from sideways. */
@Composable
internal fun Level(modifier: Modifier = Modifier) {
    var tilt by remember { mutableStateOf<Float?>(null) }
    val haptics = LocalHaptics.current
    val dots = remember { DotBatch(32) }
    PhoneTilt { t ->
        val was = tilt
        tilt = t
        if (was != null && t != null && abs(t) < Straight && abs(was) >= Straight) haptics.play(Feel.Level)
    }
    Canvas(modifier.fillMaxSize()) {
        val t = tilt ?: return@Canvas
        val reach = size.minDimension * .3f
        val straight = abs(t) < Straight
        // Two short marks that stay put, to compare the horizon with.
        for (side in -1..1 step 2) {
            val a = center + Offset(side * (reach + 6 * density), 0f)
            val b = center + Offset(side * (reach + 20 * density), 0f)
            drawLine(Color.Black, a, b, 4.4f * density, StrokeCap.Round, alpha = .6f)
            drawLine(Ink.White, a, b, 2f * density, StrokeCap.Round)
        }
        rotate(if (straight) 0f else t.coerceIn(-45f, 45f)) {
            if (straight) {
                drawLine(Color.Black, center - Offset(reach, 0f), center + Offset(reach, 0f), 4.4f * density, StrokeCap.Round, alpha = .6f)
                drawLine(Ink.White, center - Offset(reach, 0f), center + Offset(reach, 0f), 2f * density, StrokeCap.Round)
            } else drawIntoCanvas {
                for (pass in 0..1) {
                    for (i in -12..12) dots.add(center.x + i * reach / 12, center.y)
                    dots.draw(it.nativeCanvas, (if (pass == 0) 2.6f else 1.4f) * density, if (pass == 0) Color.Black else Ink.White, if (pass == 0) .6f else 1f)
                }
            }
        }
    }
}

private const val Straight = 1f

/** Columns of dots, dark to bright. Measured on the live picture about ten times a second. */
@Composable
internal fun Histogram(state: FinderState, modifier: Modifier = Modifier) {
    var bars by remember { mutableStateOf(FloatArray(Bins)) }
    val scope = rememberCoroutineScope()
    val dots = remember { DotBatch(Bins * Tall) }
    // The coach needs the same frames on phones without a gyroscope, so this one steps aside while it works.
    val free = !state.watching || state.capabilities.gyroscope
    if (free) DisposableEffect(state) {
        var skip = 0
        val watcher = { g: io.github.zyvrae.aicam.engine.LumaGrid ->
            if (skip++ % 3 == 0) { val next = g.histogram(Bins); scope.launch { bars = next } }
            Unit
        }
        val camera = state.camera
        camera?.watcher = watcher
        onDispose { if (camera?.watcher === watcher) camera.watcher = null }
    }
    Canvas(
        modifier.background(Color(0xA6000000), io.github.zyvrae.aicam.design.Squircle(12.dp)).padding(8.dp)
            .size(4.dp * Bins, 4.dp * Tall).semantics { contentDescription = "Brightness chart" },
    ) {
        val step = size.width / Bins
        for (x in 0 until Bins) for (y in 0 until (bars[x] * Tall + .5f).toInt()) dots.add((x + .5f) * step, size.height - (y + .5f) * step)
        drawIntoCanvas { dots.draw(it.nativeCanvas, 1.4f * density, Ink.White, .9f) }
    }
}

private const val Bins = 24
private const val Tall = 9

/** Four corners where the user tapped, and the sun handle beside it. */
internal fun DrawScope.focusPoint(f: FocusPoint, path: Path, most: Int) {
    val r = 32 * density
    val arm = 12 * density
    path.rewind()
    for (sx in -1..1 step 2) for (sy in -1..1 step 2) {
        val c = f.at + Offset(sx * r, sy * r)
        path.moveTo(c.x, c.y - sy * arm); path.lineTo(c.x, c.y); path.lineTo(c.x - sx * arm, c.y)
    }
    drawPath(path, Color.Black, .6f, Stroke(4.4f * density, cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawPath(path, Ink.White, style = Stroke(2f * density, cap = StrokeCap.Round, join = StrokeJoin.Round))
    if (most == 0) return
    // On the side with more room.
    val x = f.at.x + (if (f.at.x > size.width * .75f) -1 else 1) * (r + 22 * density)
    val travel = 44 * density
    val y = f.at.y - travel * f.step / most
    for (pass in 0..1) {
        val color = if (pass == 0) Color.Black else Ink.White
        val alpha = if (pass == 0) .6f else 1f
        val fat = if (pass == 0) 2.4f * density else 0f
        val gap = 13 * density
        if (y - gap > f.at.y - travel) drawLine(color, Offset(x, f.at.y - travel), Offset(x, y - gap), 1.4f * density + fat, StrokeCap.Round, alpha = alpha)
        if (y + gap < f.at.y + travel) drawLine(color, Offset(x, y + gap), Offset(x, f.at.y + travel), 1.4f * density + fat, StrokeCap.Round, alpha = alpha)
        drawCircle(color, 4 * density + fat / 2, Offset(x, y), alpha)
        for (i in 0 until 8) {
                val a = i * Math.PI / 4
                val d = Offset(kotlin.math.cos(a).toFloat(), kotlin.math.sin(a).toFloat())
                drawLine(color, Offset(x, y) + d * (6.6f * density), Offset(x, y) + d * (9 * density), 1.6f * density + fat, StrokeCap.Round, alpha = alpha)
        }
    }
}

/** Points from the edge of the view to a subject that is outside it. */
internal fun DrawScope.edgeArrow(gap: Offset, path: Path) {
    val far = gap.getDistance()
    if (far < 1f) return
    val d = gap / far
    val room = Size(size.width / 2 - 26 * density, size.height / 2 - 26 * density)
    val k = minOf(room.width / abs(d.x).coerceAtLeast(.001f), room.height / abs(d.y).coerceAtLeast(.001f))
    val tip = center + d * k
    val side = Offset(-d.y, d.x) * (9 * density)
    val back = tip - d * (16 * density)
    path.rewind()
    path.moveTo((back + side).x, (back + side).y); path.lineTo(tip.x, tip.y); path.lineTo((back - side).x, (back - side).y)
    fun line(w: Float) = Stroke(w * density, cap = StrokeCap.Round, join = StrokeJoin.Round)
    drawPath(path, Color(0xFF16030F), .82f, line(9f))
    drawPath(path, Ink.Orchid, style = line(5.4f))
    drawPath(path, Color(0xFFFFE3F1), style = line(1.2f))
}

/** Small dark label on the picture. */
@Composable
internal fun Note(text: String, modifier: Modifier = Modifier) = Words(
    text, Type.Button,
    modifier.semantics { liveRegion = LiveRegionMode.Polite }.background(Color(0xA6000000), CircleShape).padding(horizontal = 12.dp, vertical = 5.dp),
)

/** The small lock beside the focus corners. Holding a finger does the same, but nobody finds that. */
@Composable
internal fun LockButton(f: FocusPoint, state: FinderState) {
    val view = state.viewSize
    Press(
        if (f.locked) "Let go of focus and brightness" else "Hold focus and brightness", state::toggleLock,
        Modifier.offset {
            val half = 24.dp.toPx()
            // Under the corners, or above them near the foot of the view.
            val below = f.at.y + 32.dp.toPx() + 8.dp.toPx() + half
            val y = if (below + half < view.height) below else f.at.y - 32.dp.toPx() - 8.dp.toPx() - half
            IntOffset((f.at.x.coerceIn(half, maxOf(half, view.width - half)) - half).roundToInt(), (y.coerceIn(half, maxOf(half, view.height - half)) - half).roundToInt())
        },
    ) {
        androidx.compose.foundation.layout.Box(Modifier.size(40.dp).background(if (f.locked) Ink.White else Color(0xCC000000), CircleShape), Alignment.Center) {
            Glyph(if (f.locked) Icon.Lock else Icon.Unlock, color = if (f.locked) Ink.Black else Ink.White, size = 22.dp)
        }
    }
}

/** A photo that is not saved: why, and one way out. It stays until answered. */
@Composable
internal fun TroubleNote(t: Trouble, small: Boolean, onAgain: () -> Unit, onClose: () -> Unit) = Column(
    Modifier.background(Color(0xF0000000), io.github.zyvrae.aicam.design.Squircle(24.dp)).padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 10.dp),
    Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally,
) {
    val help = if (t.reason == io.github.zyvrae.aicam.engine.NotSaved.NoRoom) ". Make some room first" else ""
    Words(if (small) "Not saved. ${t.reason.why}" else "Photo not saved. ${t.reason.why}$help", Type.Button, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        LightPill("Try again", onAgain, Modifier.weight(1f, fill = false))
        RoundButton(Icon.Close, "Close", onClose)
    }
}

/** Why there is no live picture, in plain words, with the one thing that may help. */
@Composable
internal fun CameraMessage(status: CameraStatus, brief: Boolean, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    val (title, help) = when (status) {
        CameraStatus.InUse -> "Another app has the camera" to "Close it, or wait. The picture comes back by itself."
        CameraStatus.Blocked -> "The camera is switched off" to "Look for the camera switch in your phone's quick settings."
        CameraStatus.Failed -> "The camera stopped" to "Trying again usually helps. If not, restart the phone."
        else -> return
    }
    Column(modifier.verticalScroll(rememberScrollState()).padding(20.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
        Words(title, Type.Headline, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        // Large text in a small view: the button must not end up below the fold.
        if (!brief) Words(help, Type.Body, Modifier.widthIn(max = 280.dp), Ink.Muted)
        LightPill("Try again", onRetry, Modifier.padding(top = 8.dp))
    }
}

/** On to the next photo from the same scan. */
@Composable
internal fun IdeaPill(state: FinderState, modifier: Modifier = Modifier) {
    val place = "${state.coach.index + 1} of ${state.coach.ideas.size}"
    Press("Another idea, showing $place", state::another, modifier) {
        Row(Modifier.background(Color(0xCC000000), CircleShape).padding(horizontal = 18.dp, vertical = 14.dp), Arrangement.spacedBy(10.dp)) {
            Words("Another idea", Type.Button, maxLines = 1)
            if (LocalDensity.current.fontScale <= 1.3f) Words(place, Type.Button, color = Color(0xFFB9B9C6), maxLines = 1)
        }
    }
}

/** Said before the first scan, once, over the foot of the picture. */
@Composable
internal fun FirstUse(onAnswer: (Boolean) -> Unit, modifier: Modifier = Modifier) = Column(
    modifier.background(Color(0xF0000000), io.github.zyvrae.aicam.design.Squircle(28.dp)).padding(16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally,
) {
    // Only the text scrolls. Both answers are always in sight.
    Words(
        "A small copy of this view is sent to an AI to find the shot. AI Cam does not store it.", Type.Body,
        Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).semantics { liveRegion = LiveRegionMode.Polite },
    )
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Press("Not now", { onAnswer(false) }) { Words("Not now", Type.Button, Modifier.background(Ink.Surface, CircleShape).padding(horizontal = 16.dp, vertical = 15.dp)) }
        LightPill("Continue", { onAnswer(true) })
    }
}

/** The one light button on a dark screen. */
@Composable
internal fun LightPill(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) = Press(text, onClick, modifier) {
    Words(text, Type.Button, Modifier.background(Ink.White, CircleShape).padding(horizontal = 20.dp, vertical = 15.dp), Ink.Black)
}

/** The text of a QR code. Tap opens it, the cross puts it away. */
@Composable
internal fun QrChip(text: String, onOpen: () -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier) =
    Row(modifier.background(Ink.Surface, CircleShape), verticalAlignment = Alignment.CenterVertically) {
        Press("Open $text", onOpen, Modifier.weight(1f, fill = false)) {
            Row(Modifier.padding(start = 14.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Glyph(Icon.Link, size = 20.dp)
                Words(text.removePrefix("https://"), Type.Button, Modifier.widthIn(max = 200.dp), maxLines = 1)
            }
        }
        RoundButton(Icon.Close, "Dismiss the link", onClose, fill = Color.Transparent)
    }
