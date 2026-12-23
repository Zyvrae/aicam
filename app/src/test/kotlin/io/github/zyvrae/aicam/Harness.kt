package io.github.zyvrae.aicam

import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
import io.github.zyvrae.aicam.engine.Manual
import io.github.zyvrae.aicam.engine.fake.SampleScene
import io.github.zyvrae.aicam.screen.finder.FinderScreen
import io.github.zyvrae.aicam.screen.finder.FinderState
import org.robolectric.RuntimeEnvironment

/** Stands in for the real camera: one of our drawings as the live picture, and a note of everything it was told. */
class StillCamera(scene: SampleScene = SampleScene.Market, override var capabilities: DeviceCapabilities = DeviceCapabilities.Everything) : CameraEngine {
    override var status by mutableStateOf(CameraStatus.Running)
    override var front by mutableStateOf(false)
    override val stats = CameraStats(30f, 900, 2, "1440 x 1080")
    override val focal = 1.05f
    override var watcher: ((LumaGrid) -> Unit)? = null

    private val picture: Bitmap = BitmapFactory.decodeResource(RuntimeEnvironment.getApplication().resources, scene.image)
        .let { Bitmap.createBitmap(it, it.width / 5, it.height / 5, it.width * 3 / 5, it.height * 3 / 5) }
    var lastZoom = 0f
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
    override fun focus(at: Offset, lock: Boolean) { lastFocus = at to lock }
    override fun release() { lastFocus = null }
    override fun exposure(step: Int) { lastExposure = step }
    override fun torch(on: Boolean) { torch = on }
    override fun nightBoost(on: Boolean) { boost = on }
    override fun manual(values: Manual) { lastManual = values }
    override suspend fun grab(): Bitmap? = picture.takeIf { status == CameraStatus.Running }
}

@Composable
fun Finder(
    scene: SampleScene = SampleScene.Dusk, engine: CoachEngine? = null, camera: CameraEngine? = null,
    now: () -> Long = { 0 }, onTurnOn: (() -> Unit)? = null, onState: (FinderState) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val state = remember { FinderState(scope, Haptics { }, scene, engine, camera, now).also(onState) }
    FinderScreen(state, onTurnOn, onDebug = {})
}
