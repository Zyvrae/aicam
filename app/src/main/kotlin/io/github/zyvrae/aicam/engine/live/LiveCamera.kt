package io.github.zyvrae.aicam.engine.live

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraExtensionCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Range
import android.util.Size
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.compose.CameraXViewfinder
import androidx.camera.core.AspectRatio
import androidx.camera.core.Camera
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceOrientedMeteringPointFactory
import androidx.camera.core.SurfaceRequest
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.viewfinder.compose.MutableCoordinateTransformer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.Observer
import io.github.zyvrae.aicam.engine.CameraEngine
import io.github.zyvrae.aicam.engine.CameraStats
import io.github.zyvrae.aicam.engine.CameraStatus
import io.github.zyvrae.aicam.engine.DeviceCapabilities
import io.github.zyvrae.aicam.engine.Film
import io.github.zyvrae.aicam.engine.Glimpse
import io.github.zyvrae.aicam.engine.Held
import io.github.zyvrae.aicam.engine.LongLens
import io.github.zyvrae.aicam.engine.LumaGrid
import io.github.zyvrae.aicam.engine.Manual
import io.github.zyvrae.aicam.engine.ManualControls
import io.github.zyvrae.aicam.engine.WhiteBalance
import io.github.zyvrae.aicam.engine.detectLenses
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.hypot

/** What CameraX says, in the finder's words. */
fun cameraStatus(type: CameraState.Type, error: Int?): CameraStatus = when (error) {
    CameraState.ERROR_CAMERA_IN_USE, CameraState.ERROR_MAX_CAMERAS_IN_USE -> CameraStatus.InUse
    CameraState.ERROR_CAMERA_DISABLED, CameraState.ERROR_DO_NOT_DISTURB_MODE_ENABLED -> CameraStatus.Blocked
    CameraState.ERROR_CAMERA_FATAL_ERROR, CameraState.ERROR_STREAM_CONFIG, CameraState.ERROR_CAMERA_REMOVED -> CameraStatus.Failed
    else -> when (type) {
        CameraState.Type.OPEN -> CameraStatus.Running
        // CameraX waits here while someone else has the camera, and opens it when they are done.
        CameraState.Type.PENDING_OPEN -> CameraStatus.InUse
        else -> CameraStatus.Starting
    }
}

/** The real camera: preview through CameraX, manual controls through Camera2. Call from the main thread. */
@OptIn(ExperimentalCamera2Interop::class)
class LiveCamera(private val context: Context, private val owner: LifecycleOwner) : CameraEngine {
    override var status by mutableStateOf(CameraStatus.Off); private set
    override var capabilities by mutableStateOf<DeviceCapabilities?>(null); private set
    override var front by mutableStateOf(false); private set
    override var stats by mutableStateOf(CameraStats()); private set
    override var focal = 1.05f; private set
    override var photo by mutableStateOf<Size?>(null); private set
    override var held by mutableStateOf(Held()); private set
    @Volatile override var watcher: ((LumaGrid) -> Unit)? = null

    private var request by mutableStateOf<SurfaceRequest?>(null)
    private val transformer = MutableCoordinateTransformer()
    private val main = ContextCompat.getMainExecutor(context)
    private val later = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val wanted = AtomicReference<CompletableDeferred<Glimpse?>?>(null)
    private var provider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var preview: Preview? = null
    private var analysis: ImageAnalysis? = null
    private var capture: ImageCapture? = null
    private var manual = Manual()
    private var lightHeld = false
    private var canHoldLight = false
    private var focusTurn = 0
    /** Frames may be stamped with a clock that stops while the phone sleeps. Then this is how far it lags. */
    @Volatile private var ownClock = false
    private var watched: CameraInfo? = null
    private val counter = FrameCounter { main.execute { stats = it.copy(size = stats.size) } }
    @Volatile private var lastIso = 400
    @Volatile private var lastShutter = 16_000_000L

    private val stateObserver = Observer<CameraState> { status = cameraStatus(it.type, it.error?.code) }

    /** Starts once permission is there. Safe to call again. */
    fun start() {
        if (camera != null || status == CameraStatus.Starting) return
        status = CameraStatus.Starting
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            try {
                provider = future.get()
                bind()
            } catch (e: Exception) { status = CameraStatus.Failed }
        }, main)
    }

    fun close() {
        watched?.cameraState?.removeObserver(stateObserver)
        provider?.unbind(*listOfNotNull(preview, analysis, capture).toTypedArray())
        worker.shutdown()
    }

    private fun bind() {
        val p = provider ?: return
        val back = p.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)
        val selfie = p.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)
        if (!back && !selfie) { status = CameraStatus.Off; return }
        if (!back) front = true
        watched?.cameraState?.removeObserver(stateObserver)
        p.unbindAll()
        counter.reset()

        val shape = AspectRatioStrategy(AspectRatio.RATIO_4_3, AspectRatioStrategy.FALLBACK_RULE_AUTO)
        fun size(w: Int, h: Int) = ResolutionSelector.Builder().setAspectRatioStrategy(shape).setResolutionStrategy(
            ResolutionStrategy(Size(w, h), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER),
        ).build()
        val builder = Preview.Builder().setResolutionSelector(size(1440, 1080))
        Camera2Interop.Extender(builder).setSessionCaptureCallback(object : CameraCaptureSession.CaptureCallback() {
            override fun onCaptureCompleted(s: CameraCaptureSession, r: CaptureRequest, result: TotalCaptureResult) {
                result.get(CaptureResult.SENSOR_SENSITIVITY)?.let { lastIso = it }
                result.get(CaptureResult.SENSOR_EXPOSURE_TIME)?.let { lastShutter = it }
                counter.frame(result.get(CaptureResult.SENSOR_TIMESTAMP) ?: return, result.get(CaptureResult.SENSOR_FRAME_DURATION) ?: 0)
            }
        })
        val pre = builder.build().apply {
            setSurfaceProvider {
                stats = stats.copy(size = "${it.resolution.width} x ${it.resolution.height}")
                request = it
            }
        }
        val eye = ImageAnalysis.Builder().setResolutionSelector(size(1280, 960))
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
        // The largest size the camera takes at its normal speed.
        val still = ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).setJpegQuality(97).setResolutionSelector(
            ResolutionSelector.Builder().setAspectRatioStrategy(shape).setResolutionStrategy(ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY).build(),
        ).build()
        val mirrored = front
        eye.setAnalyzer(worker) { look(it, mirrored) }
        try {
            val cam = p.bindToLifecycle(owner, if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA, pre, eye, still)
            camera = cam; preview = pre; analysis = eye; capture = still
            lightHeld = false; held = Held(); manual = Manual()
            photo = still.resolutionInfo?.resolution?.let { Size(maxOf(it.width, it.height), minOf(it.width, it.height)) }
            capabilities = read(cam.cameraInfo, back, selfie)
            watched = cam.cameraInfo
            cam.cameraInfo.cameraState.observe(owner, stateObserver)
        } catch (e: Exception) { camera = null; status = CameraStatus.Failed }
    }

    private var portrait: LumaGrid? = null
    private var landscape: LumaGrid? = null

    private fun look(image: ImageProxy, mirrored: Boolean) = image.use {
        val turn = it.imageInfo.rotationDegrees
        wanted.getAndSet(null)?.let { ask ->
            ask.complete(runCatching {
                val raw = it.toBitmap()
                Glimpse(if (turn == 0) raw else Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, Matrix().apply { postRotate(turn.toFloat()) }, true), taken(it))
            }.getOrNull())
        }
        val watch = watcher ?: return@use
        val upright = (it.width > it.height) == (turn % 180 != 0)
        val grid = if (upright) portrait ?: LumaGrid(96, 128).also { g -> portrait = g } else landscape ?: LumaGrid(128, 96).also { g -> landscape = g }
        val plane = it.planes[0]
        grid.fill(plane.buffer, plane.rowStride, it.width, it.height, turn, mirrored)
        grid.at = taken(it)
        watch(grid)
    }

    /** When the frame was taken, on the clock the motion sensors use. */
    private fun taken(image: ImageProxy): Long {
        val now = SystemClock.elapsedRealtimeNanos()
        val at = image.imageInfo.timestamp + if (ownClock) now - System.nanoTime() else 0
        // A phone that mixes up its clocks would throw the ghost far off. Now is close enough.
        return if (now - at in 0..1_000_000_000L) at else now
    }

    override suspend fun shoot(): Film? {
        val still = capture ?: return null
        if (status != CameraStatus.Running) return null
        val mirror = front
        return withTimeoutOrNull(10_000) {
            suspendCancellableCoroutine { wait ->
                still.takePicture(worker, object : ImageCapture.OnImageCapturedCallback() {
                    override fun onCaptureSuccess(image: ImageProxy) {
                        val film = runCatching {
                            image.use {
                                val data = it.planes[0].buffer
                                Film(ByteArray(data.remaining()).also(data::get), it.imageInfo.rotationDegrees, mirror)
                            }
                        }.getOrNull()
                        if (wait.isActive) wait.resume(film)
                    }
                    override fun onError(e: ImageCaptureException) { if (wait.isActive) wait.resume(null) }
                })
            }
        }
    }

    override suspend fun grab(): Glimpse? {
        if (status != CameraStatus.Running) return null
        val ask = CompletableDeferred<Glimpse?>()
        wanted.getAndSet(ask)?.complete(null)
        return withTimeoutOrNull(1_500) { ask.await() }
    }

    private fun read(info: CameraInfo, back: Boolean, selfie: Boolean): DeviceCapabilities {
        val c2 = Camera2CameraInfo.from(info)
        fun <T> get(key: CameraCharacteristics.Key<T>): T? = c2.getCameraCharacteristic(key)
        val can = get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)?.toSet().orEmpty()
        val sensor = CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR in can
        val zoom = info.zoomState.value
        val min = zoom?.minZoomRatio ?: 1f
        val max = (zoom?.maxZoomRatio ?: 1f).coerceAtMost(10f)
        val own = info.intrinsicZoomRatio.takeIf { it > 0 } ?: 1f
        ownClock = get(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE) != CameraMetadata.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME
        canHoldLight = get(CameraCharacteristics.CONTROL_AE_LOCK_AVAILABLE) == true
        val parts = info.physicalCameraInfos.filter { it.intrinsicZoomRatio > 0 }
        val angles = parts.map { it.intrinsicZoomRatio / own }
        val lenses = detectLenses(min, max, angles)
        val long = lenses.firstOrNull { it > 1f }?.let { z ->
            val part = parts.minBy { abs(it.intrinsicZoomRatio / own - z) }
            runCatching { Camera2CameraInfo.from(part).getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE) }.getOrNull()
                ?.let { LongLens(z, it.width.toLong() * it.height) }
        }

        val glass = get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
        val chip = get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
        // The preview is 4:3 cut from the sensor, so measure along the sensor's diagonal, where 4:3 is 0.8 long.
        if (glass != null && chip != null && chip.width > 0) focal = glass / (hypot(chip.width, chip.height) * .8f)

        val ev = info.exposureState
        val awb = get(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES)?.toSet().orEmpty()
        val extensions = extensions(c2.cameraId)
        val rates = info.supportedFrameRateRanges
        val near = get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
        val gyro = context.getSystemService(android.hardware.SensorManager::class.java)
            ?.getDefaultSensor(android.hardware.Sensor.TYPE_GYROSCOPE) != null
        return DeviceCapabilities(
            "This phone", lenses, min, max,
            hasFront = selfie, hasBack = back, hasFlash = info.hasFlashUnit(),
            portrait = CameraExtensionCharacteristics.EXTENSION_BOKEH.takeIf { Build.VERSION.SDK_INT >= 31 } in extensions,
            night = info.isLowLightBoostSupported || CameraExtensionCharacteristics.EXTENSION_NIGHT.takeIf { Build.VERSION.SDK_INT >= 31 } in extensions,
            nightBoost = info.isLowLightBoostSupported,
            manual = ManualControls(
                exposureSteps = if (ev.isExposureCompensationSupported) minOf(-ev.exposureCompensationRange.lower, ev.exposureCompensationRange.upper) else 0,
                exposureStep = ev.exposureCompensationStep.toFloat(),
                iso = if (sensor) get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)?.let { it.lower..it.upper } else null,
                shutterNs = if (sensor) get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)?.let { it.lower..it.upper } else null,
                nearestFocus = near.takeIf { sensor && it > 0f },
                whiteBalance = CameraMetadata.CONTROL_AWB_MODE_DAYLIGHT in awb && CameraMetadata.CONTROL_AWB_MODE_INCANDESCENT in awb,
            ),
            frameRates = listOf(30) + if (rates.any { it.lower == 60 && it.upper == 60 }) listOf(60) else emptyList(),
            steadyVideo = CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON in
                get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)?.toSet().orEmpty(),
            gyroscope = gyro, longLens = long,
        )
    }

    private fun extensions(id: String): Set<Int?> = if (Build.VERSION.SDK_INT < 31) emptySet() else runCatching {
        context.getSystemService(CameraManager::class.java).getCameraExtensionCharacteristics(id).supportedExtensions.toSet()
    }.getOrDefault(emptySet())

    @Composable
    override fun Viewfinder(modifier: Modifier) {
        val now = request ?: return
        val view = LocalView.current
        val turned = LocalConfiguration.current
        LaunchedEffect(turned, now) {
            view.display?.rotation?.let { preview?.targetRotation = it; analysis?.targetRotation = it; capture?.targetRotation = it }
        }
        CameraXViewfinder(now, modifier, coordinateTransformer = transformer, contentScale = ContentScale.Crop)
    }

    override fun flip() {
        val c = capabilities ?: return
        if (!c.hasFront || !c.hasBack) return
        front = !front
        bind()
    }

    override fun retry() {
        camera = null
        if (provider == null) { status = CameraStatus.Off; start() } else { status = CameraStatus.Starting; bind() }
    }

    override fun zoom(ratio: Float) {
        val range = camera?.cameraInfo?.zoomState?.value ?: return
        camera?.cameraControl?.setZoomRatio(ratio.coerceIn(range.minZoomRatio, range.maxZoomRatio))
    }

    override fun focus(at: Offset, lock: Boolean) {
        val size = request?.resolution ?: return
        val p = with(transformer) { at.transform() }
        val point = SurfaceOrientedMeteringPointFactory(size.width.toFloat(), size.height.toFloat()).createPoint(p.x, p.y)
        val cam = camera ?: return
        val turn = ++focusTurn
        // Let go of the old brightness first, or it could not settle on the new place.
        holdLight(false)
        val action = FocusMeteringAction.Builder(point).apply { if (lock) disableAutoCancel() }.build()
        val focuses = cam.cameraInfo.isFocusMeteringSupported(FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AF).build())
        val done = cam.cameraControl.startFocusAndMetering(action)
        if (lock) done.addListener({
            // Another tap, a release or another camera came in between.
            if (turn != focusTurn || camera !== cam) return@addListener
            val worked = runCatching { done.get() }.isSuccess
            held = Held(focus = focuses && worked)
            // Brightness needs a moment more to settle on the place. Only then can it be held there.
            if (canHoldLight) later.postDelayed({
                if (turn == focusTurn && camera === cam) holdLight(true)?.let { set ->
                    set.addListener({ if (turn == focusTurn && camera === cam && runCatching { set.get() }.isSuccess) held = held.copy(brightness = true) }, main)
                }
            }, 400)
        }, main)
    }

    override fun release() {
        focusTurn++
        holdLight(false)
        camera?.cameraControl?.cancelFocusAndMetering()
    }

    private fun holdLight(on: Boolean): ListenableFuture<Void?>? {
        if (!on) held = Held()
        if (lightHeld == on) return null
        lightHeld = on
        return apply()
    }

    override fun exposure(step: Int) { camera?.cameraControl?.setExposureCompensationIndex(step) }
    override fun torch(on: Boolean) { if (camera?.cameraInfo?.hasFlashUnit() == true) camera?.cameraControl?.enableTorch(on) }
    override fun nightBoost(on: Boolean) { if (camera?.cameraInfo?.isLowLightBoostSupported == true) camera?.cameraControl?.enableLowLightBoostAsync(on) }

    override fun manual(values: Manual) { manual = values; apply() }

    /** Every setting that goes to the camera directly, together: each call replaces the one before. */
    private fun apply(): ListenableFuture<Void?>? {
        val control = camera?.cameraControl ?: return null
        val values = manual
        val o = CaptureRequestOptions.Builder()
        if (lightHeld && !values.exposure) o.setCaptureRequestOption(CaptureRequest.CONTROL_AE_LOCK, true)
        if (values.exposure) {
            // Switching automatic exposure off needs both numbers. The one still on Auto keeps its last measured value.
            o.setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
            o.setCaptureRequestOption(CaptureRequest.SENSOR_SENSITIVITY, values.iso ?: lastIso)
            o.setCaptureRequestOption(CaptureRequest.SENSOR_EXPOSURE_TIME, values.shutterNs ?: lastShutter)
        }
        values.focus?.let {
            o.setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF)
            o.setCaptureRequestOption(CaptureRequest.LENS_FOCUS_DISTANCE, it)
        }
        if (values.whiteBalance != WhiteBalance.Auto) o.setCaptureRequestOption(
            CaptureRequest.CONTROL_AWB_MODE,
            when (values.whiteBalance) {
                WhiteBalance.Lamp -> CameraMetadata.CONTROL_AWB_MODE_INCANDESCENT
                WhiteBalance.Tube -> CameraMetadata.CONTROL_AWB_MODE_FLUORESCENT
                WhiteBalance.Daylight -> CameraMetadata.CONTROL_AWB_MODE_DAYLIGHT
                WhiteBalance.Cloudy -> CameraMetadata.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT
                else -> CameraMetadata.CONTROL_AWB_MODE_SHADE
            },
        )
        if (values.frameRate == 60) o.setCaptureRequestOption(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, Range(60, 60))
        if (values.steady) o.setCaptureRequestOption(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON)
        return Camera2CameraControl.from(control).setCaptureRequestOptions(o.build())
    }
}

/** Counts camera frames and the gaps where one should have been. Reports once a second. */
internal class FrameCounter(private val report: (CameraStats) -> Unit) {
    private var last = 0L
    private var since = 0L
    private var inWindow = 0
    private var frames = 0
    private var dropped = 0
    private var lastDuration = 0L

    @Synchronized fun reset() { last = 0; lastDuration = 0; since = 0; inWindow = 0; frames = 0; dropped = 0 }

    /** [duration] is how long the camera meant this frame to take, or 0 if it does not say. */
    @Synchronized fun frame(at: Long, duration: Long) {
        // The preview and the analysis stream report the same frame. Count it once.
        if (at == last) return
        val gap = at - last
        // A frame is due when the one before it should have ended.
        val due = lastDuration.takeIf { it > 0 } ?: 33_333_333L
        lastDuration = duration
        if (last != 0L && gap in 1 until 1_000_000_000L && gap > due * 3 / 2) dropped += ((gap + due / 2) / due).toInt() - 1
        if (last == 0L || gap >= 1_000_000_000L) { since = at; inWindow = 0 }
        last = at
        frames++; inWindow++
        if (at - since >= 1_000_000_000L) {
            report(CameraStats((inWindow - 1) * 1e9f / (at - since), frames, dropped))
            since = at; inWindow = 1
        }
    }
}
