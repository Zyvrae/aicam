package io.github.zyvrae.aicam.engine

import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset

enum class CameraStatus {
    /** Not asked for yet, refused, or not there: the finder shows the sample scene. */
    Off,
    Starting, Running,
    /** Another app holds it. It comes back by itself when that app lets go. */
    InUse,
    /** Switched off for the whole phone, by a privacy switch or a work policy. */
    Blocked,
    Failed,
}

enum class WhiteBalance(val title: String) { Auto("Auto"), Lamp("Lamp"), Tube("Tube"), Daylight("Daylight"), Cloudy("Cloudy"), Shade("Shade") }

/** What the user has taken over from the camera. Null leaves it on automatic. */
data class Manual(
    val iso: Int? = null, val shutterNs: Long? = null, val focus: Float? = null, val whiteBalance: WhiteBalance = WhiteBalance.Auto,
    val frameRate: Int = 30, val steady: Boolean = false,
) {
    val exposure get() = iso != null || shutterNs != null
}

/** For the debug overlay. */
data class CameraStats(val fps: Float = 0f, val frames: Int = 0, val dropped: Int = 0, val size: String = "")

/** The camera. This phase has a real preview; a "photo" is only a copy of a preview frame, kept in memory. */
interface CameraEngine {
    val status: CameraStatus
    val capabilities: DeviceCapabilities?
    val front: Boolean
    val stats: CameraStats
    /** Focal length as a share of the picture's long side. Turns an angle into a distance on screen. */
    val focal: Float

    /** Draws the live picture. */
    @Composable fun Viewfinder(modifier: Modifier)

    fun flip()
    fun retry()
    fun zoom(ratio: Float)
    /** [at] is in pixels of the viewfinder. A [lock] holds focus and brightness until [release]. */
    fun focus(at: Offset, lock: Boolean)
    fun release()
    fun exposure(step: Int)
    fun torch(on: Boolean)
    fun nightBoost(on: Boolean)
    fun manual(values: Manual)
    /** The next preview frame, upright and unmirrored, or null if none came. */
    suspend fun grab(): Bitmap?
    /** Called off the main thread with the brightness of each frame, while set. The grid is reused: read it at once. */
    var watcher: ((LumaGrid) -> Unit)?
}
