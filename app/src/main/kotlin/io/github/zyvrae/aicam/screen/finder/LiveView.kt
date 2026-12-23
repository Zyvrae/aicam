package io.github.zyvrae.aicam.screen.finder

import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import io.github.zyvrae.aicam.coach.AlmostAt
import io.github.zyvrae.aicam.coach.CoachPhase
import io.github.zyvrae.aicam.control.FramePainter
import io.github.zyvrae.aicam.design.DotBatch
import io.github.zyvrae.aicam.design.DotNumber
import io.github.zyvrae.aicam.design.Ink
import io.github.zyvrae.aicam.design.Squircle
import io.github.zyvrae.aicam.design.Type
import io.github.zyvrae.aicam.design.Words
import io.github.zyvrae.aicam.engine.fake.SampleLooks
import io.github.zyvrae.aicam.engine.fake.SceneHeight
import io.github.zyvrae.aicam.engine.fake.SceneWidth
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/** The picture and the coach's marks on it, all in one canvas. Composition is idle while things move. */
@Composable
fun LiveView(state: FinderState, image: ImageBitmap, modifier: Modifier = Modifier) {
    val density = LocalDensity.current.density
    val frames = remember(density) { FramePainter(density) }
    val field = remember { ScanField() }
    val filter = remember(state.look) { SampleLooks.preview(state.look)?.let(ColorFilter::colorMatrix) }
    var clock by remember { mutableFloatStateOf(0f) }
    val scanning = state.coach.phase == CoachPhase.Scanning

    if (scanning) LaunchedEffect(Unit) {
        val start = withFrameNanos { it }
        while (true) withFrameNanos { clock = (it - start) / 1e9f }
    }
    if (state.coach.aligning) {
        PhoneMotion(state)
        LaunchedEffect(state) { snapshotFlow { state.pan to state.viewSize }.collect { state.moved() } }
    }

    Box(
        modifier.clip(Squircle(34.dp))
            .onSizeChanged { state.density = density; state.viewSize = it.toSize() }
            .pointerInput(state) { detectDragGestures { change, by -> change.consume(); state.lookThrough(by.x, by.y) } }
            .semantics { contentDescription = "Sample scene, ${state.scene.title}" },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            scene(image, state, filter)
            if (state.scan.value > 0f) field.draw(this, state, clock)
            drawFrames(state, frames, clock)
            val shut = state.blink.value * size.height / 2
            if (shut > 0f) {
                drawRect(Color.Black, size = Size(size.width, shut))
                drawRect(Color.Black, Offset(0f, size.height - shut), Size(size.width, shut))
            }
        }
        Words(
            // Small views and large text keep only the word that matters; the last-photo button also says "not saved".
            if (state.viewSize.minDimension / density / LocalDensity.current.fontScale < 270) "Sample" else "Sample, not saved", Type.Button,
            Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp)
                .background(Color(0xA6000000), CircleShape).padding(horizontal = 12.dp, vertical = 5.dp),
            maxLines = 1,
        )
        if (state.countdown > 0) DotNumber(
            state.countdown.toString(), "${state.countdown} seconds", Modifier.align(Alignment.Center), pitch = 22.dp, edge = true,
        )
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
    if (state.recording) return@with
    val s = state.scale(size)
    val crop = state.crop(size)
    val framed = state.framed.value
    val rest = Size(size.width - 72.dp.toPx(), size.height - (if (size.height > size.width) 104 else 72).dp.toPx())
    val fixed = Size(rest.width + (crop.width * s - rest.width) * framed, rest.height + (crop.height * s - rest.height) * framed)
    val breath = if (state.coach.phase == CoachPhase.Scanning) .72f + .28f * sin(clock * 2 * PI.toFloat()) else 1f
    val alpha = when { !state.coach.active && framed < .01f -> .6f; else -> breath }
    fixed(center, fixed, alpha, state.closed.value, faint = !state.coach.active)

    if (state.ghost.value > 0f) {
        val gap = state.gap(size)
        val away = gap.getDistance() / density
        // From 48 dp the ghost leans in; at 16 dp the pull is strongest.
        val near = ((AlmostAt - away) / (AlmostAt - 16f)).coerceIn(0f, 1f)
        ghost(center + gap * (1 - .35f * near), Size(crop.width * s, crop.height * s), state.ghost.value, near)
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

/**
 * Turning the phone moves the sample scene the way a real view would move, so lining up the frames is physical.
 * Runs only while there is something to line up. Dragging the picture does the same.
 */
@Composable
private fun PhoneMotion(state: FinderState) {
    val context = LocalContext.current
    val view = LocalView.current
    DisposableEffect(state) {
        val sensors = context.getSystemService(SensorManager::class.java)
        val gyro = sensors?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
        val listener = object : SensorEventListener {
            private var last = 0L
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
            override fun onSensorChanged(e: SensorEvent) {
                val dt = if (last == 0L) 0f else ((e.timestamp - last) / 1e9f).coerceAtMost(.05f)
                last = e.timestamp
                val (pitch, yaw) = when (view.display?.rotation) {
                    Surface.ROTATION_90 -> -e.values[1] to e.values[0]
                    Surface.ROTATION_180 -> -e.values[0] to -e.values[1]
                    Surface.ROTATION_270 -> e.values[1] to -e.values[0]
                    else -> e.values[0] to e.values[1]
                }
                val focal = state.viewSize.maxDimension * 1.05f
                state.lookThrough(yaw * dt * focal, pitch * dt * focal)
            }
        }
        if (gyro != null) sensors.registerListener(listener, gyro, SensorManager.SENSOR_DELAY_GAME)
        onDispose { sensors?.unregisterListener(listener) }
    }
}

/** Draws what a shot framed into [into]. */
fun DrawScope.drawShot(image: ImageBitmap, shot: Shot, into: Rect, filter: ColorFilter?) {
    val k = image.width / SceneWidth
    // Centre-crop the shot to the shape it is drawn in.
    val fit = minOf(shot.size.width / into.width, shot.size.height / into.height)
    val w = into.width * fit
    val h = into.height * fit
    drawImage(
        image, IntOffset(((shot.centre.x - w / 2) * k).roundToInt().coerceAtLeast(0), ((shot.centre.y - h / 2) * k).roundToInt().coerceAtLeast(0)),
        IntSize((w * k).roundToInt(), (h * k).roundToInt()),
        IntOffset(into.left.roundToInt(), into.top.roundToInt()), IntSize(into.width.roundToInt(), into.height.roundToInt()), colorFilter = filter,
    )
}

fun flightRect(from: Rect, to: Rect, t: Float) = lerp(from, to, t)
