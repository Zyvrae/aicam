package io.github.zyvrae.aicam.control

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.zyvrae.aicam.design.DotBatch
import io.github.zyvrae.aicam.design.Feel
import io.github.zyvrae.aicam.design.Glyph
import io.github.zyvrae.aicam.design.Icon
import io.github.zyvrae.aicam.design.Ink
import io.github.zyvrae.aicam.design.LocalHaptics
import io.github.zyvrae.aicam.design.Type
import io.github.zyvrae.aicam.design.Words
import io.github.zyvrae.aicam.design.addSquircle
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** A press that gives way slightly under the thumb. At least 48 dp in both directions. */
@Composable
fun Press(
    label: String, onClick: () -> Unit, modifier: Modifier = Modifier, give: Float = .94f,
    /** Acts when the finger comes down, not when it leaves. Only for the shutter, where the moment counts. */
    atOnce: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    val touch = remember { MutableInteractionSource() }
    val pressed by touch.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) give else 1f, spring(.75f, 900f), label = "press")
    val act by rememberUpdatedState(onClick)
    Box(
        modifier.defaultMinSize(48.dp, 48.dp)
            .clickable(touch, indication = null, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }
            // Being further inside, this takes the touch before the click does. Screen readers and keys still click.
            .then(if (atOnce) Modifier.pointerInput(touch) {
                awaitEachGesture {
                    val down = awaitFirstDown(); down.consume()
                    val press = PressInteraction.Press(down.position); touch.tryEmit(press)
                    act()
                    do { val e = awaitPointerEvent(); e.changes.forEach { it.consume() } } while (e.changes.any { it.pressed })
                    touch.tryEmit(PressInteraction.Release(press))
                }
            } else Modifier)
            .graphicsLayer { scaleX = scale; scaleY = scale },
        Alignment.Center, content = content,
    )
}

@Composable
fun RoundButton(icon: Icon, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, fill: Color = Ink.Surface) =
    Press(label, onClick, modifier) {
        Box(Modifier.size(48.dp).background(fill, CircleShape), Alignment.Center) { Glyph(icon) }
    }

/** A dark pill with a light round button inside it. Without room for both, pass no [icon]: the words matter more. */
@Composable
fun Pill(text: String, icon: Icon?, onClick: () -> Unit, modifier: Modifier = Modifier, wide: Boolean = false) =
    Press(text, onClick, modifier, give = .97f) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).background(Ink.Surface, CircleShape).padding(start = if (wide) 42.dp else 10.dp, end = if (icon == null) 10.dp else if (wide) 6.dp else 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Words(text, Type.Button, Modifier.weight(1f).padding(vertical = 6.dp))
            if (icon != null) Box(Modifier.padding(start = 8.dp).size(if (wide) 36.dp else 26.dp).background(Color(0xFFF1F1F3), CircleShape), Alignment.Center) {
                Glyph(icon, color = Ink.Black, size = if (wide) 20.dp else 16.dp)
            }
        }
    }

enum class ShutterLook { Photo, CoachReady, Video, Recording, Start, Stop }

/** A white disc in a ring of dots. The dots fill with orchid when the coach says the shot is ready. */
@Composable
fun Shutter(
    look: ShutterLook, onClick: () -> Unit, modifier: Modifier = Modifier, size: Dp = 84.dp,
    /** While the photo is about to be taken by itself: how much of the ring is full. Null if that is off. */
    byItself: (() -> Float)? = null,
) {
    val haptics = LocalHaptics.current
    val fill = remember { Animatable(if (look == ShutterLook.CoachReady) 1f else 0f) }
    LaunchedEffect(look) { fill.animateTo(if (look == ShutterLook.CoachReady) 1f else 0f, tween(if (look == ShutterLook.CoachReady) 420 else 120)) }
    val dots = remember { DotBatch(ShutterDots) }
    val stop = remember { Path() }
    val label = when (look) {
        ShutterLook.Recording -> "Stop recording"
        ShutterLook.Video -> "Start recording"
        ShutterLook.CoachReady -> "Take photo, the shot is ready"
        ShutterLook.Photo -> "Take photo"
        ShutterLook.Start -> "Start Auto photos"
        ShutterLook.Stop -> "Stop Auto photos"
    }
    Press(label, { haptics.play(Feel.Shutter); onClick() }, modifier.size(size), give = .93f, atOnce = true) {
        Canvas(Modifier.fillMaxSize()) {
            val r = this.size.minDimension / 2
            val ring = r - 4.dp.toPx()
            if (look == ShutterLook.Recording || look == ShutterLook.Stop) {
                drawCircle(Ink.White, ring - 1.dp.toPx(), style = Stroke(3.dp.toPx()))
                stop.rewind()
                (if (look == ShutterLook.Stop) 22.dp else 13.dp).toPx().let { stop.addSquircle(Rect(center, it), it * .6f) }
                drawPath(stop, Ink.Ember)
                return@Canvas
            }
            // With the auto shutter the ring says how long is left. Without it, that the shot is ready.
            val lit = ((byItself?.invoke() ?: fill.value) * ShutterDots).toInt()
            drawIntoCanvas { canvas ->
                for (on in 0..1) {
                    for (i in 0 until ShutterDots) if ((i < lit) == (on == 1)) {
                        val a = i * 2 * PI.toFloat() / ShutterDots - PI.toFloat() / 2
                        dots.add(center.x + cos(a) * ring, center.y + sin(a) * ring)
                    }
                    if (on == 1) dots.draw(canvas.nativeCanvas, (if (byItself != null) 3.2f else 2.5f).dp.toPx(), Ink.Orchid)
                    else dots.draw(canvas.nativeCanvas, 1.3.dp.toPx(), Ink.White, .8f)
                }
            }
            drawCircle(Ink.White, ring - 8.dp.toPx())
            if (look == ShutterLook.Video) drawCircle(Ink.Ember, 9.dp.toPx())
        }
    }
}

private const val ShutterDots = 40

/** Words that switch on and off. On is white, so it does not rely on colour. */
@Composable
fun Chip(text: String, on: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) =
    Press(text, onClick, modifier.semantics { selected = on }) {
        Words(
            text, Type.Button, Modifier.background(if (on) Ink.White else Ink.Surface, CircleShape).padding(horizontal = 16.dp, vertical = 15.dp),
            if (on) Ink.Black else Ink.White, maxLines = 1,
        )
    }

/** One choice in the middle, its neighbours peeking in at the sides. */
@Composable
fun <T> PeekStrip(items: List<T>, chosen: T, name: (T) -> String, onChoose: (T) -> Unit, modifier: Modifier = Modifier) {
    val state = key(items) { rememberPagerState(items.indexOf(chosen).coerceAtLeast(0)) { items.size } }
    val scope = rememberCoroutineScope()
    val haptics = LocalHaptics.current
    LaunchedEffect(state, chosen) { items.indexOf(chosen).let { if (it >= 0 && it != state.settledPage) state.animateScrollToPage(it) } }
    val current by rememberUpdatedState(chosen)
    val choose by rememberUpdatedState(onChoose)
    LaunchedEffect(state) {
        snapshotFlow { state.settledPage }.drop(1).collect {
            if (it in items.indices && items[it] != current) { haptics.play(Feel.Detent); choose(items[it]) }
        }
    }
    BoxWithConstraints(modifier.fillMaxWidth().height(48.dp)) {
        // Room for the longest name at large text sizes.
        val page = 84.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.4f)
        HorizontalPager(
            state, Modifier.fillMaxSize(), pageSize = PageSize.Fixed(page),
            contentPadding = PaddingValues(horizontal = (maxWidth - page) / 2),
        ) { i ->
            val on = items[i] == chosen
            Press(name(items[i]), { scope.launch { state.animateScrollToPage(i) } }, Modifier.fillMaxSize().semantics { selected = on }) {
                Words(name(items[i]), if (on) Type.Selected else Type.Label, Modifier.padding(bottom = 12.dp), color = if (on) Ink.White else Ink.Muted, maxLines = 1)
            }
        }
        // Right under the word, well clear of the phone's own gesture bar.
        Canvas(Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp).size(5.dp)) { drawCircle(Ink.Lime, 2.dp.toPx()) }
    }
}

/** How far the two frames are apart, on the ring's own scale: the lime dot meets the white line when they merge. */
@Composable
fun Closeness(offset: () -> Float, modifier: Modifier = Modifier) {
    val dots = remember { DotBatch(48) }
    Canvas(modifier.fillMaxWidth().height(20.dp)) {
        val pitch = 9.dp.toPx()
        val n = (size.width / 2 / pitch).toInt()
        for (i in -n..n) if (i != 0) dots.add(center.x + i * pitch, center.y)
        drawIntoCanvas { dots.draw(it.nativeCanvas, 1.3.dp.toPx(), Ink.White, .5f) }
        drawLine(Ink.White, Offset(center.x, center.y - 9.dp.toPx()), Offset(center.x, center.y + 9.dp.toPx()), 2.2.dp.toPx())
        val x = offset().coerceIn(-1f, 1f) * (size.width / 2 - 8.dp.toPx())
        if (abs(x) > 1f) drawCircle(Ink.Lime, 4.5.dp.toPx(), Offset(center.x + x, center.y))
    }
}
