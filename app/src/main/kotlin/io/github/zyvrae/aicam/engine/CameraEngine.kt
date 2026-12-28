package io.github.zyvrae.aicam.engine

import android.graphics.Bitmap
import android.util.Size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect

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
    /** The moving lens for photos. Null where the phone has none. */
    val steadyPhoto: Boolean? = null,
) {
    val exposure get() = iso != null || shutterNs != null
}

/** For the debug overlay. */
data class CameraStats(val fps: Float = 0f, val frames: Int = 0, val dropped: Int = 0, val size: String = "")

/** A preview frame, upright and unmirrored. [at] is when it was taken, on the clock of `SystemClock.elapsedRealtimeNanos`. */
class Glimpse(val picture: Bitmap, val at: Long)

/** A full photo as it came from the camera. It stands upright after turning it clockwise by [turn] degrees; [mirror] is for selfies. */
class Film(
    val jpeg: ByteArray, val turn: Int, val mirror: Boolean,
    /** The live frame of that moment, upright and unmirrored, to compare shapes with. */
    val seen: LumaGrid? = null,
    val from: Source? = null,
) {
    /** How much too wide the camera made the photo, held upright. It is corrected by this. */
    @Volatile var stretch = 1f
}

/** What a lock really holds on this phone. */
data class Held(val focus: Boolean = false, val brightness: Boolean = false)

/** The phone's own processing, by what it is for. */
enum class Enhance { None, Photo, Night }

interface CameraEngine {
    val status: CameraStatus
    val capabilities: DeviceCapabilities?
    val front: Boolean
    val stats: CameraStats
    /** Focal length as a share of the picture's long side. Turns an angle into a distance on screen. */
    val focal: Float

    /** So little light that enlarging the picture would mostly enlarge its grain. */
    val dim: Boolean
    /** How photos are taken now, in words. Null if nothing is known. */
    val way: String? get() = null
    /** The phone's own processing that is on now, in words, or null. One photo then holds what a burst would. */
    val enhanced: String? get() = null
    /** Goes up each time the camera starts again. Everything set before has to be set once more. */
    val session: Int get() = 0
    /** Which of the phone's own processing to use, if it has any that leaves the rest working. */
    fun enhance(kind: Enhance) = Unit
    /** The camera, sizes and lens in use now. */
    val source: Source? get() = null
    /**
     * Takes photos in the sensor's own 16:9 size, if it has one, instead of 4:3. A camera that squeezes a 16:9 cut into 4:3 files has nothing
     * to squeeze there. Only for a shape the user just chose: the live view may blink. False if it stays as it was.
     */
    suspend fun tall(on: Boolean): Boolean = false
    /** A test photo to compare with the live picture, never kept or shown. Null if the camera is busy: a real photo never waits for one to start. */
    suspend fun probe(): Film? = null
    /** Called off the main thread with a small upright copy of the live picture about ten times a second, while set. Not reused soon. */
    var outlines: ((LumaGrid) -> Unit)?
        get() = null
        set(_) {}
    /** What the phone says about each of its cameras, one line each. For the phone report. */
    fun facts(): List<String> = emptyList()
    /** The last thing that went wrong, as a short code. */
    val lastError: String? get() = null

    /** Draws the live picture. */
    @Composable fun Viewfinder(modifier: Modifier)

    fun flip()
    fun retry()
    fun zoom(ratio: Float)
    /** Size of a full photo, long side first. Null until known. */
    val photo: Size?
    /** What is locked right now. */
    val held: Held
    /** [at] is in pixels of the viewfinder. A [lock] keeps what it can until [release]; [held] says what that is. */
    fun focus(at: Offset, lock: Boolean)
    fun release()
    fun exposure(step: Int)
    fun torch(on: Boolean)
    fun nightBoost(on: Boolean)
    fun manual(values: Manual)
    /** The next preview frame, or null if none came. */
    suspend fun grab(): Glimpse?
    /** Takes a full photo now, at the zoom that is set. Null if the camera could not. */
    suspend fun shoot(): Film?
    /** It can take a photo with less or more light than it would choose itself. */
    val brackets: Boolean get() = false
    /** The same with [stops] more light, or less if below zero. Null if the camera could not. */
    suspend fun shoot(stops: Float): Film? = null
    /** In little light: the next photos get a longer shutter and a lower ISO, as far as the phone is held still enough right now. */
    suspend fun gather(on: Boolean) {}
    /** How long a photo is lit now, in seconds, or null if the phone does not say. */
    val lit: Float? get() = null
    /** How much the phone can take now: false on a small or hot one. */
    val strong: Boolean get() = true
    /** Keeps the focus on these places, as shares of the whole upright picture. Empty leaves it to the camera. A tap ends it. */
    fun follow(places: List<Rect>)
    /** Also asks the phone's own face finder, to compare. For the debug display. */
    var compareFaces: Boolean
    /** Called off the main thread with the faces of a frame, several times a second, while set. */
    var faceWatcher: ((FaceFrame) -> Unit)?
    /** Called off the main thread with the brightness of each frame, while set. The grid is reused: read it at once. */
    var watcher: ((LumaGrid) -> Unit)?
}
