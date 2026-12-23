package io.github.zyvrae.aicam

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.SystemClock
import android.util.Size
import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import io.github.zyvrae.aicam.design.Haptics
import io.github.zyvrae.aicam.engine.CameraEngine
import io.github.zyvrae.aicam.engine.CameraStats
import io.github.zyvrae.aicam.engine.CameraStatus
import io.github.zyvrae.aicam.engine.CoachEngine
import io.github.zyvrae.aicam.engine.DeviceCapabilities
import io.github.zyvrae.aicam.engine.LumaGrid
import io.github.zyvrae.aicam.engine.FaceEngine
import io.github.zyvrae.aicam.engine.FaceFrame
import io.github.zyvrae.aicam.engine.NotSaved
import io.github.zyvrae.aicam.engine.SaveResult
import io.github.zyvrae.aicam.engine.Film
import io.github.zyvrae.aicam.engine.Glimpse
import io.github.zyvrae.aicam.engine.Held
import io.github.zyvrae.aicam.engine.Manual
import io.github.zyvrae.aicam.engine.Memory
import io.github.zyvrae.aicam.engine.PhotoStore
import io.github.zyvrae.aicam.engine.Saved
import io.github.zyvrae.aicam.engine.live.develop
import io.github.zyvrae.aicam.engine.fake.SampleScene
import io.github.zyvrae.aicam.screen.finder.FinderScreen
import io.github.zyvrae.aicam.screen.finder.FinderState
import org.robolectric.RuntimeEnvironment
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt

/** Stands in for the real camera: one of our drawings as the live picture, and a note of everything it was told. */
class StillCamera(scene: SampleScene = SampleScene.Market, override var capabilities: DeviceCapabilities = DeviceCapabilities.Everything) : CameraEngine {
    override var status by mutableStateOf(CameraStatus.Running)
    override var front by mutableStateOf(false)
    override val stats = CameraStats(30f, 900, 2, "1440 x 1080")
    override val focal = 1.05f
    override var watcher: ((LumaGrid) -> Unit)? = null
    override var faceWatcher: ((FaceFrame) -> Unit)? = null
    override var compareFaces = false
    override var dim by mutableStateOf(false)
    override var quick = false
    var followed: List<androidx.compose.ui.geometry.Rect> = emptyList()
    override fun follow(places: List<androidx.compose.ui.geometry.Rect>) { followed = places }

    private val picture: Bitmap = BitmapFactory.decodeResource(RuntimeEnvironment.getApplication().resources, scene.image)
        .let { Bitmap.createBitmap(it, it.width / 5, it.height / 5, it.width * 3 / 5, it.height * 3 / 5) }
    var lastZoom = 1f
    var lastManual = Manual()
    var lastExposure = 0
    var lastFocus: Pair<Offset, Boolean>? = null
    var torch = false
    var boost = false
    var retries = 0

    @Composable override fun Viewfinder(modifier: Modifier) = Image(picture.asImageBitmap(), null, modifier, contentScale = ContentScale.Crop)
    override fun flip() { front = !front }
    override fun retry() { retries++ }
    override fun zoom(ratio: Float) { lastZoom = ratio }
    override var held by mutableStateOf(Held())
    /** What this pretend phone can hold. */
    var holds = Held(true, true)
    override fun focus(at: Offset, lock: Boolean) { lastFocus = at to lock; held = if (lock) holds else Held() }
    override fun release() { lastFocus = null; held = Held() }
    override fun exposure(step: Int) { lastExposure = step }
    override fun torch(on: Boolean) { torch = on }
    override fun nightBoost(on: Boolean) { boost = on }
    override fun manual(values: Manual) { lastManual = values }
    override val photo = Size(4000, 3000)
    override suspend fun grab(): Glimpse? = Glimpse(picture, SystemClock.elapsedRealtimeNanos() - 1).takeIf { status == CameraStatus.Running }

    /** Turns of the sensor, as on a real phone. */
    var turn = 90
    var broken = false
    var shots = 0
    /** Like a real camera: sideways, unmirrored, and zoomed in as told. */
    override suspend fun shoot(): Film? {
        shots++
        if (broken) return null
        val w = (picture.width / lastZoom).roundToInt()
        val h = (picture.height / lastZoom).roundToInt()
        val raw = Bitmap.createBitmap(picture, (picture.width - w) / 2, (picture.height - h) / 2, w, h, Matrix().apply { postRotate(-turn.toFloat()) }, false)
        return Film(ByteArrayOutputStream().also { raw.compress(Bitmap.CompressFormat.JPEG, 98, it) }.toByteArray(), turn, front)
    }
}

/** A gallery in memory, which develops photos the real way. */
class StillStore : PhotoStore {
    val photos = linkedMapOf<Saved, Bitmap>()
    var full = false
    override suspend fun save(film: Film, aspect: Float): SaveResult =
        if (full) NotSaved.NoRoom else Saved(Uri.parse("content://test/${photos.size}")).also { photos[it] = develop(film, aspect)!! }
    override suspend fun all() = photos.keys.reversed()
    override suspend fun open(photo: Saved, side: Int) = photos[photo]
    override suspend fun delete(photo: Saved) = photos.remove(photo) != null
}

@Composable
fun Finder(
    scene: SampleScene = SampleScene.Dusk, engine: CoachEngine? = null, camera: CameraEngine? = null,
    now: () -> Long = { 0 }, onTurnOn: (() -> Unit)? = null, store: PhotoStore? = StillStore(), memory: Memory = Memory.Short(), faces: FaceEngine? = null, onState: (FinderState) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val state = remember { FinderState(scope, Haptics { }, scene, engine, camera, now, store, memory, faces).also(onState) }
    FinderScreen(state, onTurnOn, onDebug = {})
}
