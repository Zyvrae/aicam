package io.github.zyvrae.aicam.screen.finder

import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import io.github.zyvrae.aicam.engine.PictureMotion
import kotlinx.coroutines.launch

/** Sensor axes are fixed to the phone. Turns the first two so they match the screen the user is looking at. */
private fun View.upright(v: FloatArray): Pair<Float, Float> = when (display?.rotation) {
    Surface.ROTATION_90 -> -v[1] to v[0]
    Surface.ROTATION_180 -> -v[0] to -v[1]
    Surface.ROTATION_270 -> v[1] to -v[0]
    else -> v[0] to v[1]
}

@Composable
private fun Listen(type: Int, rate: Int, onEvent: (View, SensorEvent) -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current
    val react by rememberUpdatedState(onEvent)
    DisposableEffect(type) {
        val sensors = context.getSystemService(SensorManager::class.java)
        val sensor = sensors?.getDefaultSensor(type)
        val listener = object : SensorEventListener {
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
            override fun onSensorChanged(e: SensorEvent) = react(view, e)
        }
        if (sensor != null) sensors.registerListener(listener, sensor, rate)
        onDispose { sensors?.unregisterListener(listener) }
    }
}

/**
 * Holds the ghost in place while the phone turns. Used only while the coach is busy.
 * With a gyroscope it follows the turning itself; without one it follows the picture, which is rougher.
 */
@Composable
internal fun PhoneMotion(state: FinderState) {
    if (state.capabilities.gyroscope) {
        val last = androidx.compose.runtime.remember(state) { longArrayOf(0) }
        Listen(Sensor.TYPE_GYROSCOPE, SensorManager.SENSOR_DELAY_GAME) { view, e ->
            val dt = if (last[0] == 0L) 0f else ((e.timestamp - last[0]) / 1e9f).coerceIn(0f, .05f)
            last[0] = e.timestamp
            val (pitch, yaw) = view.upright(e.values)
            state.checkShape(yaw * dt, pitch * dt, e.timestamp)
            if (state.watching) {
                state.shaken(kotlin.math.sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2]))
                state.turned(yaw * dt, pitch * dt, e.timestamp)
            }
        }
    } else if (state.live) {
        val scope = rememberCoroutineScope()
        DisposableEffect(state) {
            val motion = PictureMotion()
            val watcher = { g: io.github.zyvrae.aicam.engine.LumaGrid ->
                val (x, y) = motion.follow(g)
                val at = g.at
                // About how far the phone turned since the frame before, some 30 a second.
                val by = kotlin.math.hypot(x, y) * 30
                scope.launch { state.shaken(by) }
                if (x != 0f || y != 0f) scope.launch { state.drifted(x, y, at) }
                Unit
            }
            val camera = state.camera
            camera?.watcher = watcher
            onDispose { if (camera?.watcher === watcher) camera.watcher = null }
        }
    }
}

/** How the phone is held, while there are people in view. Only for hints: nothing is drawn from it. */
@Composable
internal fun PhoneLean(state: FinderState) {
    Listen(Sensor.TYPE_GRAVITY, SensorManager.SENSOR_DELAY_UI) { view, e ->
        val (x, y) = view.upright(e.values)
        if (x * x + y * y < 9f) state.leaned(null, null)
        else state.leaned(Math.toDegrees(kotlin.math.atan2(x, y).toDouble()).toFloat(), -kotlin.math.atan2(e.values[2], kotlin.math.hypot(x, y)))
    }
    DisposableEffect(state) { onDispose { state.leaned(null, null) } }
}

/** Reports how far the phone leans, in degrees, or null when it lies flat and there is no horizon to speak of. */
@Composable
internal fun PhoneTilt(onTilt: (Float?) -> Unit) = Listen(Sensor.TYPE_GRAVITY, SensorManager.SENSOR_DELAY_UI) { view, e ->
    val (x, y) = view.upright(e.values)
    onTilt(if (x * x + y * y < 9f) null else Math.toDegrees(kotlin.math.atan2(x, y).toDouble()).toFloat())
}
