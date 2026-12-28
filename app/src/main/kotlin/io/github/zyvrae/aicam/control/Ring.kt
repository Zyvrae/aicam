package io.github.zyvrae.aicam.control

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.calculateTargetValue
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import io.github.zyvrae.aicam.design.Glyph
import io.github.zyvrae.aicam.design.Icon
import io.github.zyvrae.aicam.design.DotBatch
import io.github.zyvrae.aicam.design.Feel
import io.github.zyvrae.aicam.design.Ink
import io.github.zyvrae.aicam.design.LocalHaptics
import io.github.zyvrae.aicam.design.Type
import io.github.zyvrae.aicam.design.Words
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt

/** One thing the ring can turn. Positions count detents, and [home] is where double tap returns to. */
class RingSpec(
    val name: String, val unit: String, val detents: IntRange, val home: Int,
    /** Printed under the scale and tappable. The ring leans towards these when it settles. */
    val stops: Map<Int, String>,
    val format: (Float) -> String, val valueAt: (Float) -> Float,
    /** One small picture per detent, for things that are not numbers. */
    val icons: List<Icon>? = null,
) {
    /** The fewest detents between two printed stops. */
    internal val spacing = stops.keys.sorted().zipWithNext { a, b -> b - a }.minOrNull() ?: 5

    companion object {
        /** Ten detents per doubling, passing exactly through every real lens. */
        fun zoom(lenses: List<Float>, max: Float): RingSpec {
            fun at(z: Float) = (10 * log2(z)).roundToInt()
            val marks = (lenses + 1f + max).distinct().sorted()
            fun value(p: Float): Float {
                val hi = marks.indexOfFirst { at(it) >= p }.let { if (it < 0) marks.lastIndex else it }.coerceAtLeast(1)
                val a = marks[hi - 1]; val b = marks[hi]
                return a * (b / a).pow(((p - at(a)) / (at(b) - at(a))).coerceIn(0f, 1f))
            }
            return RingSpec(
                "Zoom", "x", at(marks.first())..at(max), 0,
                lenses.associate { at(it) to if (it < 1) "%.1f".format(Locale.ROOT, it) else "${it.roundToInt()}" },
                { p -> value(p).let { if (it >= 9.95f) "10" else "%.1f".format(Locale.ROOT, it) } }, ::value,
            )
        }

        /** [steps] either side of zero, each [step] stops. */
        fun exposure(steps: Int = 20, step: Float = .1f): RingSpec {
            val whole = (1 / step).roundToInt().coerceAtLeast(1)
            return RingSpec(
                "Exposure", "EV", -steps..steps, 0,
                (-steps..steps).filter { it % whole == 0 }.associateWith { (it / whole).let { ev -> if (ev > 0) "+$ev" else "$ev" } },
                { p -> (p * step).let { if (abs(it) < .05f) "0.0" else "%+.1f".format(Locale.ROOT, it) } }, { it * step },
            )
        }

        /** 0 to 100 percent, in steps of 5. */
        fun percent(name: String, home: Int) = RingSpec(name, "%", 0..20, home / 5, mapOf(0 to "0", 10 to "50", 20 to "100"), { "${(it * 5).roundToInt()}" }, { it / 20 })

        /** -100 to 100, in steps of 5. */
        fun signed(name: String, home: Int) = RingSpec(name, "", -20..20, home.coerceIn(-20, 20), mapOf(-20 to "-100", -10 to "-50", 0 to "0", 10 to "50", 20 to "100"), { "${(it * 5).roundToInt()}" }, { it / 20 })

        /** Auto first, then one detent per entry of [labels]. Every [printed]th one is written under the scale. */
        fun choices(name: String, unit: String, labels: List<String>, printed: Int, icons: List<Icon>? = null): RingSpec {
            val all = listOf(Auto) + labels
            return RingSpec(
                name, unit, 0..labels.size, 0, all.indices.filter { it == 0 || (it - 1) % printed == 0 && it > 2 || printed == 1 }.associateWith { all[it] },
                { p -> all[p.roundToInt().coerceIn(all.indices)] }, { it }, icons,
            )
        }

        const val Auto = "Auto"
    }
}

@Stable
class RingState(val spec: RingSpec) {
    internal val position = Animatable(spec.home.toFloat()).apply {
        updateBounds(spec.detents.first.toFloat(), spec.detents.last.toFloat())
    }
    var moving by mutableStateOf(false)
        internal set
    /** Read while drawing: changes on every frame of a turn. */
    val value get() = spec.valueAt(position.value)
    val text by derivedStateOf { spec.format(position.value) }

    suspend fun turnTo(detent: Int) { position.animateTo(detent.toFloat(), spring(1f, 500f)) }
    suspend fun reset() = turnTo(spec.home)
    suspend fun jumpTo(detent: Int) = position.snapTo(detent.toFloat())

    val detent get() = position.value.roundToInt()

    /** Puts the ring where its value is [wanted], for pinching. Values grow with the ring, so halving finds it. */
    suspend fun follow(wanted: Float) {
        var low = spec.detents.first.toFloat()
        var high = spec.detents.last.toFloat()
        repeat(18) { val mid = (low + high) / 2; if (spec.valueAt(mid) < wanted) low = mid else high = mid }
        position.snapTo(low)
    }

    /** Nearest detent, or a printed stop if one is close. */
    internal fun rest(at: Float): Int = spec.stops.keys.minByOrNull { abs(it - at) }?.takeIf { abs(it - at) < 1.6f }
        ?: at.roundToInt().coerceIn(spec.detents)
}

private val Pitch = 9.dp
val RingHeight = 48.dp

/** The dotted lens ring: inertia, detents, a lime line at the current value. */
@Composable
fun Ring(state: RingState, modifier: Modifier = Modifier) {
    val spec = state.spec
    val scope = rememberCoroutineScope()
    val haptics = LocalHaptics.current
    val fontScale = LocalDensity.current.fontScale
    val density = LocalDensity.current
    val measure = rememberTextMeasurer()
    // Every printed stop needs room for its word and for a thumb, also in large text.
    val pitch = remember(spec, density) {
        val word = spec.stops.values.maxOfOrNull { measure.measure(it, Type.Button, maxLines = 1).size.width } ?: 0
        with(density) { max(Pitch.toPx(), max(word + 10.dp.toPx(), 48.dp.toPx()) / spec.spacing) }
    }
    val extra = if (spec.icons != null) 14.dp else 0.dp
    val decay = remember { exponentialDecay<Float>(frictionMultiplier = 1.6f) }
    val small = remember { DotBatch(64) }
    val large = remember { DotBatch(24) }

    LaunchedEffect(state) {
        var last = state.position.value.roundToInt()
        snapshotFlow { state.position.value.roundToInt() }.collect {
            if (it != last) haptics.play(if (it in spec.stops) Feel.Stop else Feel.Detent)
            last = it
        }
    }
    Box(
        modifier.fillMaxWidth().height(RingHeight + extra + (18 * (fontScale - 1).coerceAtLeast(0f)).dp)
            .semantics {
                contentDescription = spec.name
                stateDescription = "${state.text} ${spec.unit}"
                progressBarRangeInfo = ProgressBarRangeInfo(
                    state.position.value, spec.detents.first.toFloat()..spec.detents.last.toFloat(), spec.detents.count() - 2,
                )
                setProgress { scope.launch { state.turnTo(it.roundToInt()) }; true }
                customActions = listOf(CustomAccessibilityAction("Reset") { scope.launch { state.reset() }; true })
            }
            .pointerInput(state) { detectTapGestures(onDoubleTap = { scope.launch { state.reset() } }) }
            .draggable(
                rememberDraggableState { dx -> scope.launch { state.position.snapTo(state.position.value - dx / pitch) } },
                Orientation.Horizontal,
                onDragStarted = { state.moving = true },
                onDragStopped = { velocity ->
                    val coast = decay.calculateTargetValue(0f, -velocity) / pitch
                    val rest = state.rest(state.position.value + coast)
                    try {
                        state.position.animateTo(rest.toFloat(), spring(1f, 220f), initialVelocity = -velocity / pitch)
                    } finally { state.moving = false }
                },
            ),
        contentAlignment = Alignment.TopCenter,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val at = state.position.value
            val centre = size.width / 2
            val y = (if (spec.icons != null) 5 else 12).dp.toPx()
            // Far apart, some more dots between two choices keep it a ring.
            val between = (pitch / Pitch.toPx()).toInt().let { if (it < 3) 1 else it }
            val reach = centre / pitch
            // Dots fade towards both ends in four steps, one draw call per step and size.
            drawIntoCanvas { canvas ->
                for (band in 0..3) {
                    for (i in ceil(at - reach).toInt()..floor(at + reach).toInt()) {
                        if (i !in spec.detents) continue
                        val far = abs(i - at) / reach
                        if ((far * 4).toInt().coerceAtMost(3) != band) continue
                        (if (i % 5 == 0 || between > 1) large else small).add(centre + (i - at) * pitch, y)
                        if (between > 1 && i < spec.detents.last) for (k in 1 until between) small.add(centre + (i + k.toFloat() / between - at) * pitch, y)
                    }
                    val alpha = 1f - band * .24f
                    small.draw(canvas.nativeCanvas, 1.3.dp.toPx(), Ink.White, alpha * .8f)
                    large.draw(canvas.nativeCanvas, 2.1.dp.toPx(), Ink.White, alpha)
                }
            }
            drawLine(Ink.Lime, Offset(centre, y - (if (spec.icons != null) 4 else 9).dp.toPx()), Offset(centre, y + (if (spec.icons != null) 4 else 9).dp.toPx()), 2.6.dp.toPx(), StrokeCap.Round)
        }
        spec.stops.forEach { (detent, label) ->
            val chosen by remember(state) { derivedStateOf { abs(state.position.value - detent) < .5f } }
            Box(
                Modifier.fillMaxHeight().width(with(density) { (pitch * spec.spacing).toDp() }.coerceIn(48.dp, 96.dp))
                    .graphicsLayer {
                        val x = (detent - state.position.value) * pitch
                        translationX = x
                        alpha = (1.6f - abs(x) / max(120.dp.toPx(), pitch * 1.5f)).coerceIn(0f, 1f)
                    }
                    .clickable(null, null) { scope.launch { state.turnTo(detent) } }
                    .semantics { contentDescription = "${spec.name} $label"; role = Role.Button; selected = chosen },
                contentAlignment = Alignment.BottomCenter,
            ) {
                spec.icons?.getOrNull(detent)?.let { Glyph(it, Modifier.align(Alignment.TopCenter).padding(top = 15.dp), if (chosen) Ink.White else Ink.Muted, 22.dp) }
                Words(label, Type.Button, Modifier.wrapContentWidth(unbounded = true), color = if (chosen) Ink.White else Ink.Muted, maxLines = 1)
            }
        }
    }
}
