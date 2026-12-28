package io.github.zyvrae.aicam.engine.live

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Rect
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraExtensionCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.MeteringRectangle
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
import androidx.camera.core.TorchState
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceOrientedMeteringPointFactory
import androidx.camera.core.SurfaceRequest
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.extensions.ExtensionMode
import androidx.camera.extensions.ExtensionsManager
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.viewfinder.compose.MutableCoordinateTransformer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import io.github.zyvrae.aicam.engine.Enhance
import io.github.zyvrae.aicam.engine.FaceFrame
import io.github.zyvrae.aicam.engine.Film
import io.github.zyvrae.aicam.engine.face.CameraPicture
import io.github.zyvrae.aicam.engine.face.FaceFinder
import io.github.zyvrae.aicam.engine.face.faceFinder
import io.github.zyvrae.aicam.engine.Glimpse
import io.github.zyvrae.aicam.engine.Held
import io.github.zyvrae.aicam.engine.LongLens
import io.github.zyvrae.aicam.engine.LumaGrid
import io.github.zyvrae.aicam.engine.Manual
import io.github.zyvrae.aicam.engine.Shapes
import io.github.zyvrae.aicam.engine.Source
import io.github.zyvrae.aicam.engine.compared
import io.github.zyvrae.aicam.engine.ManualControls
import io.github.zyvrae.aicam.engine.WhiteBalance
import io.github.zyvrae.aicam.engine.detectLenses
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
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

/** Like ISO 800 at 1/30 s behind an f/1.8 lens: a dim room in the evening. */
private const val DimWork = 8.2f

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
    @Volatile override var faceWatcher: ((FaceFrame) -> Unit)? = null
    override var dim by mutableStateOf(false); private set
    override var compareFaces = false
        set(on) { if (field != on) { field = on; theirs = null; apply() } }

    // ---- The phone's own processing (CameraX Extensions) ----

    /** What the finder would like, what is on, and what turned out not to work here, by camera. */
    private var kind = Enhance.None
    private var mode by mutableStateOf<Int?>(null)
    private val broken = HashSet<Pair<Boolean, Int>>()
    private var own: ExtensionsManager? = null
    @Volatile private var seenFrame = false
    override var session by mutableIntStateOf(0); private set
    override val enhanced get() = when (mode) {
        ExtensionMode.AUTO -> "Auto processing by the phone"
        ExtensionMode.HDR -> "HDR by the phone"
        ExtensionMode.NIGHT -> "Night mode by the phone"
        else -> null
    }

    override fun enhance(kind: Enhance) {
        if (this.kind == kind) return
        this.kind = kind
        if (camera != null && pick() != mode) bind()
    }

    /** Only a mode that lets us go on looking for faces. */
    private fun pick(): Int? = own?.let { m ->
        enhanceModes(kind).firstOrNull { (front to it) !in broken && runCatching { m.isExtensionAvailable(selector(), it) && m.isImageAnalysisSupported(selector(), it) }.getOrDefault(false) }
    }

    // ---- The right shape ----

    // The sizes never change because of a photo's shape: starting the camera again makes the live view black. A stretched photo is corrected.
    private var origin: Source? = null
    override val source get() = origin?.copy(lens = lens(), way = listOfNotNull("dim".takeIf { dimSeen }, "zoomed".takeIf { zoomedIn() }, Shapes.Tall.takeIf { tall }).joinToString(" "))
    /** Photos in the sensor's own 16:9 size. */
    @Volatile private var tall = false
    private fun zoomedIn(): Boolean { val l = capabilities?.lenses.orEmpty().sorted().lastOrNull { it <= zoomedTo * 1.02f } ?: 1f; return zoomedTo > l * 1.03f }

    /** As large as the 4:3 photo is long, or it would cost pixels. */
    private fun hasTall(): Boolean = runCatching {
        val sizes = Camera2CameraInfo.from(provider!!.getCameraInfo(selector())).getCameraCharacteristic(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)!!.getOutputSizes(android.graphics.ImageFormat.JPEG)
        val long = sizes.maxOf { it.width }
        sizes.any { it.width >= long * .9f && abs(it.width * 9f / it.height / 16 - 1) < .02f }
    }.getOrDefault(false)

    override suspend fun tall(on: Boolean): Boolean = oneByOne.withLock {
        val p = provider; val was = capture
        if (on == tall || p == null || was == null || camera == null || mode != null || on && !hasTall()) return@withLock false
        tall = on
        try {
            val next = still()
            was.targetRotation.let { next.targetRotation = it }
            p.unbind(was); capture = null
            camera = p.bindToLifecycle(owner, selector(), next)
            capture = next
            photo = next.resolutionInfo?.resolution?.let { Size(maxOf(it.width, it.height), minOf(it.width, it.height)) }
            origin = origin?.copy(sizes = came(next, preview, analysis))
            apply()
            true
        } catch (e: Exception) { failed("16:9", e); tall = false; bind(); false }
    }
    private fun came(still: ImageCapture?, pre: Preview?, eye: ImageAnalysis?) = listOf("photo" to still?.resolutionInfo, "live" to pre?.resolutionInfo, "analysis" to eye?.resolutionInfo)
        .joinToString { (n, r) -> "$n ${r?.resolution?.let { "${it.width} x ${it.height}" } ?: "unknown"}" }
    @Volatile override var outlines: ((LumaGrid) -> Unit)? = null
    /** The lens at work inside a camera of several, if the phone says so. */
    @Volatile private var inside: String? = null
    @Volatile private var zoomedTo = 1f

    private val liveSize = Size(1440, 1080)
    private val eyeSize = Size(1280, 960)
    private val setup = "photo largest, live $liveSize, $eyeSize"

    private fun called(m: Int?) = (if (front) "front" else "back") + when (m) { null -> ""; ExtensionMode.AUTO -> " auto"; ExtensionMode.HDR -> " hdr"; ExtensionMode.NIGHT -> " night"; else -> " own $m" }

    private fun lens(): String = inside ?: capabilities?.lenses.orEmpty().sorted().lastOrNull { it <= zoomedTo * 1.02f }.let { "%.1fx".format(java.util.Locale.ROOT, it ?: 1f) }

    /** The last few seconds of the live picture, very small, to find the one that belongs to a photo. Used on [worker] only. */
    private val recent = ArrayDeque<Pair<Long, LumaGrid>>()

    private fun remember(image: ImageProxy, turn: Int) {
        val at = image.imageInfo.timestamp
        if (recent.isNotEmpty() && at - recent.last().first in 0 until 90_000_000L) return
        // Those handed out are read by others, so none is used again.
        if (recent.size >= 40) recent.removeFirst()
        val g = if (turn % 180 == 0) compared(image.width, image.height) else compared(image.height, image.width)
        val plane = image.planes[0]
        g.fillSmooth(plane.buffer, plane.rowStride, image.width, image.height, turn)
        g.at = taken(image)
        recent += at to g
        outlines?.invoke(g)
    }

    /** Back to the plain camera, and not tried again until the app starts anew. */
    private fun giveUp(why: String) {
        val m = mode ?: return
        broken += front to m
        lastError = "own processing $m: $why"
        bind()
    }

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
    private var canSetLight = false
    private var shutters: Range<Long>? = null
    private var sensitivities: Range<Int>? = null
    private var focusTurn = 0
    // Faces are looked for on a thread of their own, so nothing else waits for them.
    private val faceThread = Executors.newSingleThreadExecutor { Thread(it, "faces").apply { priority = Thread.NORM_PRIORITY - 1; isDaemon = true } }
    private val finder by lazy { faceFinder(context) }
    private val facePicture = CameraPicture()
    private val looking = AtomicBoolean()
    private var lookedAt = 0L
    private var usualMs = 0f
    @Volatile private var theirs: Int? = null
    /** Where the focus stays, on the sensor. */
    private var places: List<MeteringRectangle> = emptyList()
    private var sensor: Sensor? = null
    /** Upright is this far clockwise from how the sensor sees it. */
    @Volatile private var lastTurn = 90

    /** What [follow] needs to know about the camera in use. */
    private class Sensor(val area: Rect, val focusPlaces: Int, val zoomed: Boolean)
    /** Frames may be stamped with a clock that stops while the phone sleeps. Then this is how far it lags. */
    @Volatile private var ownClock = false
    private var watched: CameraInfo? = null
    private val counter = FrameCounter { main.execute { stats = it.copy(size = stats.size) } }
    @Volatile private var lastIso = 400
    @Volatile private var lastShutter = 16_000_000L

    override var lastError: String? = null; private set
    /** The kind only. A message could hold anything. */
    private fun failed(doing: String, e: Throwable) { lastError = "$doing: ${e.javaClass.simpleName}" }

    private val stateObserver = Observer<CameraState> { s ->
        status = cameraStatus(s.type, s.error?.code)
        s.error?.let { lastError = "camera: code ${it.code}"; if (mode != null && it.code == CameraState.ERROR_STREAM_CONFIG) later.post { giveUp("streams") } }
    }

    /** Starts once permission is there. Safe to call again. */
    fun start() {
        if (camera != null || status == CameraStatus.Starting) return
        status = CameraStatus.Starting
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            try {
                val p = future.get()
                provider = p
                var begun = false
                fun go() { if (!begun) { begun = true; bind() } else if (camera != null && pick() != mode) bind() }
                // The live picture never waits long for the maker's part.
                later.postDelayed({ if (!begun) go() }, 800)
                val extra = ExtensionsManager.getInstanceAsync(context, p)
                extra.addListener({ own = runCatching { extra.get() }.getOrNull(); go() }, main)
            } catch (e: Exception) { status = CameraStatus.Failed; failed("start", e) }
        }, main)
    }

    fun close() {
        watched?.cameraState?.removeObserver(stateObserver)
        provider?.unbind(*listOfNotNull(preview, analysis, capture).toTypedArray())
        worker.shutdown()
        faceThread.shutdown()
    }

    private fun bind() {
        tall = false
        val p = provider ?: return
        val back = p.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)
        val selfie = p.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)
        if (!back && !selfie) { status = CameraStatus.Off; return }
        if (!back) front = true
        watched?.cameraState?.removeObserver(stateObserver)
        p.unbindAll()
        counter.reset()
        val extra = pick()
        mode = extra
        origin = null; inside = null
        worker.execute { recent.clear() }
        seenFrame = false
        session++

        val shape = AspectRatioStrategy(AspectRatio.RATIO_4_3, AspectRatioStrategy.FALLBACK_RULE_AUTO)
        fun size(w: Int, h: Int) = ResolutionSelector.Builder().setAspectRatioStrategy(shape).setResolutionStrategy(
            ResolutionStrategy(Size(w, h), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER),
        ).build()
        val builder = Preview.Builder().setResolutionSelector(size(liveSize.width, liveSize.height))
        Camera2Interop.Extender(builder).setSessionCaptureCallback(object : CameraCaptureSession.CaptureCallback() {
            override fun onCaptureCompleted(s: CameraCaptureSession, r: CaptureRequest, result: TotalCaptureResult) {
                if (compareFaces) theirs = result.get(CaptureResult.STATISTICS_FACES)?.size
                // While a shorter or longer photo is taken the numbers are ours, not the camera's own.
                if (bracket == 0f) {
                    result.get(CaptureResult.SENSOR_SENSITIVITY)?.let { lastIso = it }
                    result.get(CaptureResult.SENSOR_EXPOSURE_TIME)?.let { lastShutter = it }
                    notice(result)
                }
                if (Build.VERSION.SDK_INT >= 29) inside = result.get(CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID)?.let { "no. $it" }
                counter.frame(result.get(CaptureResult.SENSOR_TIMESTAMP) ?: return, result.get(CaptureResult.SENSOR_FRAME_DURATION) ?: 0)
            }
        })
        val pre = builder.build().apply {
            setSurfaceProvider {
                stats = stats.copy(size = "${it.resolution.width} x ${it.resolution.height}")
                request = it
            }
        }
        val eye = ImageAnalysis.Builder().setResolutionSelector(size(eyeSize.width, eyeSize.height))
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
        val still = still()
        val mirrored = front
        eye.setAnalyzer(worker) { look(it, mirrored) }
        try {
            val cam = p.bindToLifecycle(owner, if (extra == null) selector() else own!!.getExtensionEnabledCameraSelector(selector(), extra), pre, eye, still)
            val plain = if (extra == null) cam.cameraInfo else p.getCameraInfo(selector())
            if (extra != null) {
                missing(cam, plain, still)?.let { giveUp(it); return }
                // Some say yes to everything and then send no pictures.
                val turn = session
                later.postDelayed({ if (session == turn && status == CameraStatus.Running && !seenFrame) giveUp("no frames") }, 4_000)
            }
            camera = cam; preview = pre; analysis = eye; capture = still
            lightHeld = false; held = Held(); manual = Manual(); places = emptyList()
            photo = still.resolutionInfo?.resolution?.let { Size(maxOf(it.width, it.height), minOf(it.width, it.height)) }
            capabilities = read(plain, back, selfie)
            Camera2CameraInfo.from(plain).let { c ->
                canSetLight = c.getCameraCharacteristic(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)?.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR) == true
                shutters = c.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE); sensitivities = c.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
            }
            origin = Source(called(extra), setup, "", came(still, pre, eye))
            watched = cam.cameraInfo
            cam.cameraInfo.cameraState.observe(owner, stateObserver)
        } catch (e: Exception) { if (extra != null) giveUp(e.javaClass.simpleName) else { camera = null; status = CameraStatus.Failed; failed("open", e) } }
    }

    /** What the finder needs and the phone's own mode would take away, or null if all is there. */
    private fun missing(cam: Camera, plain: CameraInfo, still: ImageCapture): String? {
        val got = cam.cameraInfo.zoomState.value; val had = plain.zoomState.value
        val size = still.resolutionInfo?.resolution
        val full = Camera2CameraInfo.from(plain).getCameraCharacteristic(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)?.getOutputSizes(android.graphics.ImageFormat.JPEG)?.maxOfOrNull { it.width.toLong() * it.height }
        return whatIsLost(
            got?.let { it.minZoomRatio..it.maxZoomRatio }, had?.let { it.minZoomRatio..it.maxZoomRatio },
            cam.cameraInfo.exposureState.isExposureCompensationSupported, plain.exposureState.isExposureCompensationSupported,
            size?.let { it.width.toLong() * it.height }, full,
        )
    }

    private fun selector() = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA

    /** Photos: the largest size the camera takes at its normal speed, the very moment the shutter is pressed. The best-quality way of CameraX first focuses and measures again, for up to a second. */
    override val way get() = enhanced ?: "Full size"

    private fun still(): ImageCapture {
        val builder = ImageCapture.Builder().setJpegQuality(97)
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
            .setResolutionSelector(
                ResolutionSelector.Builder().setAspectRatioStrategy(AspectRatioStrategy(if (tall) AspectRatio.RATIO_16_9 else AspectRatio.RATIO_4_3, AspectRatioStrategy.FALLBACK_RULE_AUTO))
                    .setResolutionStrategy(ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY)
                    .build(),
            )
        // The phone knows its own sensor's grain best. Sharpening is left as it is: ours comes last, after a look at the photo.
        if (mode != null) return builder.build()
        val modes = runCatching {
            provider?.getCameraInfo(selector())?.let { Camera2CameraInfo.from(it).getCameraCharacteristic(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES) }
        }.getOrNull()
        if (modes?.contains(CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY) == true)
            Camera2Interop.Extender(builder).setCaptureRequestOption(CaptureRequest.NOISE_REDUCTION_MODE, CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY)
        return builder.build()
    }

    /** Little light, from how hard the camera works for its picture. Changes only when it is clear. */
    private fun notice(r: TotalCaptureResult) {
        val iso = r.get(CaptureResult.SENSOR_SENSITIVITY) ?: return
        val time = r.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: return
        val hole = r.get(CaptureResult.LENS_APERTURE) ?: 1.8f
        val works = iso * (time / 1e9f) / (hole * hole)
        val now = if (dim) works > DimWork * .7f else works > DimWork
        if (now != dimSeen) { dimSeen = now; main.execute { dim = now } }
    }
    @Volatile private var dimSeen = false

    /** With the phone's own processing nobody says how hard the camera works. A picture that stays dark anyway says enough. */
    private fun noticeLight(image: ImageProxy) {
        val plane = image.planes[0]; val data = plane.buffer
        var sum = 0L; var n = 0
        for (y in 0 until image.height step 32) for (x in 0 until image.width step 32) { sum += data.get(y * plane.rowStride + x * plane.pixelStride).toInt() and 255; n++ }
        val mean = sum / n
        val now = if (dimSeen) mean < 65 else mean < 45
        if (now != dimSeen) { dimSeen = now; main.execute { dim = now } }
    }

    private var portrait: LumaGrid? = null
    private var landscape: LumaGrid? = null

    private fun look(image: ImageProxy, mirrored: Boolean) = image.use {
        val turn = it.imageInfo.rotationDegrees
        seenFrame = true
        if (mode != null) { counter.frame(it.imageInfo.timestamp, 0); noticeLight(it) }
        wanted.getAndSet(null)?.let { ask ->
            ask.complete(runCatching {
                val raw = it.toBitmap()
                Glimpse(if (turn == 0) raw else Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, Matrix().apply { postRotate(turn.toFloat()) }, true), taken(it))
            }.getOrNull())
        }
        lastTurn = turn
        if (faceWatcher != null) lookForFaces(it, turn, mirrored)
        remember(it, turn)
        val watch = watcher ?: return@use
        val upright = (it.width > it.height) == (turn % 180 != 0)
        val grid = if (upright) portrait ?: LumaGrid(96, 128).also { g -> portrait = g } else landscape ?: LumaGrid(128, 96).also { g -> landscape = g }
        val plane = it.planes[0]
        grid.fill(plane.buffer, plane.rowStride, it.width, it.height, turn, mirrored)
        grid.at = taken(it)
        watch(grid)
    }

    /** Takes a copy of the frame if the finder has time for another one. At most twelve a second: more would only warm the phone. */
    private fun lookForFaces(image: ImageProxy, turn: Int, mirrored: Boolean) {
        val now = SystemClock.elapsedRealtime()
        if (now - lookedAt < 80 || !looking.compareAndSet(false, true)) return
        lookedAt = now
        try {
            facePicture.take(image.planes, image.width, image.height, turn, mirrored)
            val at = taken(image)
            faceThread.execute {
                try {
                    val start = SystemClock.elapsedRealtimeNanos()
                    val found = finder.find(facePicture)
                    // Nobody? Then every second look goes into the shadows. What works is kept.
                    if (found.isEmpty()) finder.lift = !finder.lift
                    val ms = (SystemClock.elapsedRealtimeNanos() - start) / 1e6f
                    val side = finder.side
                    usualMs = if (usualMs == 0f) ms else usualMs * .8f + ms * .2f
                    // A slow phone looks a little less closely rather than less often.
                    if (side == FaceFinder.Fine && usualMs > 130) { finder.side = FaceFinder.Quick; usualMs = 0f }
                    val upright = facePicture.width < facePicture.height
                    val grid = if (upright) LumaGrid(48, 64) else LumaGrid(64, 48)
                    grid.fill(facePicture)
                    grid.at = at
                    faceWatcher?.invoke(FaceFrame(found, at, facePicture.width.toFloat() / facePicture.height, grid, ms.toInt(), side, theirs))
                } catch (e: Exception) { /* One frame without faces. The next one is a moment away. */ } finally { looking.set(false) }
            }
        } catch (e: Exception) { looking.set(false) }
    }

    /** When the frame was taken, on the clock the motion sensors use. */
    private fun taken(image: ImageProxy): Long {
        val now = SystemClock.elapsedRealtimeNanos()
        val at = image.imageInfo.timestamp + if (ownClock) now - System.nanoTime() else 0
        // A phone that mixes up its clocks would throw the ghost far off. Now is close enough.
        return if (now - at in 0..1_000_000_000L) at else now
    }

    override suspend fun shoot(): Film? {
        val extra = mode
        oneByOne.withLock { take() }?.let { return it }
        if (extra == null || mode != extra) return null
        // The phone's own mode let us down. Better a plain photo now than none.
        giveUp("no photo")
        withTimeoutOrNull(3_000) { while (status != CameraStatus.Running) delay(50) }
        return oneByOne.withLock { take() }
    }

    override suspend fun probe(): Film? {
        if (!oneByOne.tryLock()) return null
        return try { take() } finally { oneByOne.unlock() }
    }

    /** In stops, while such a photo is taken. */
    @Volatile private var bracket = 0f
    override val brackets get() = mode == null && !manual.exposure && !lightHeld && canSetLight && camera?.cameraInfo?.torchState?.value != TorchState.ON
    override val lit get() = if (mode == null) lastShutter / 1e9f else null
    override val strong: Boolean get() {
        val hot = Build.VERSION.SDK_INT >= 29 && (power?.currentThermalStatus ?: 0) >= android.os.PowerManager.THERMAL_STATUS_MODERATE
        return !hot && !small
    }
    private val power by lazy { context.getSystemService(android.os.PowerManager::class.java) }
    private val small by lazy { context.getSystemService(android.app.ActivityManager::class.java)?.isLowRamDevice == true }

    /** One photo after the other: the next press must not get the light of a shorter one. */
    private val oneByOne = Mutex()

    override suspend fun shoot(stops: Float): Film? = if (stops == 0f) shoot() else oneByOne.withLock {
        if (!brackets) return null
        bracket = stops
        try {
            // The camera says when the new light has arrived. If it does not, this photo is left out.
            val set = apply()
            val arrived = if (set == null) false else withTimeoutOrNull(300) { suspendCancellableCoroutine { w -> set.addListener({ if (w.isActive) w.resume(runCatching { set.get() }.isSuccess) }, main) } }
            if (arrived == true) take() else null
        } finally { bracket = 0f; apply() }
    }

    /** Shutter and ISO while light is gathered longer. */
    @Volatile private var longer: Pair<Long, Int>? = null

    override suspend fun gather(on: Boolean) {
        if (!on) { if (longer != null) { longer = null; apply() }; return }
        if (!brackets) return
        val time = lastShutter; val iso = lastIso
        val turning = turning() ?: return
        val to = longer(time, iso, turning, shutters?.upper ?: time, sensitivities?.lower ?: iso) ?: return
        longer = to
        oneByOne.withLock {
            val set = apply()
            // The first pictures after a change still have the old light, which is just as bright.
            if (set != null) withTimeoutOrNull(300) { suspendCancellableCoroutine { w -> set.addListener({ if (w.isActive) w.resume(Unit) }, main) } }
        }
    }

    /** How fast the phone turns in the hand, in radians a second, over a moment. Null without a gyroscope. */
    private suspend fun turning(): Float? {
        val all = context.getSystemService(android.hardware.SensorManager::class.java) ?: return null
        val gyro = all.getDefaultSensor(android.hardware.Sensor.TYPE_GYROSCOPE) ?: return null
        var most = 0f; var n = 0
        val ear = object : android.hardware.SensorEventListener {
            override fun onSensorChanged(e: android.hardware.SensorEvent) { val v = e.values; most = maxOf(most, kotlin.math.sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2])); n++ }
            override fun onAccuracyChanged(s: android.hardware.Sensor?, a: Int) {}
        }
        all.registerListener(ear, gyro, android.hardware.SensorManager.SENSOR_DELAY_GAME)
        try { delay(140) } finally { all.unregisterListener(ear) }
        return if (n >= 3) most else null
    }

    private suspend fun take(): Film? {
        val still = capture ?: return null
        if (status != CameraStatus.Running) return null
        val mirror = front
        val from = source
        val asked = SystemClock.elapsedRealtimeNanos()
        // A phone's own night mode collects light for seconds.
        return withTimeoutOrNull(if (mode == null) 10_000 else 20_000) {
            suspendCancellableCoroutine { wait ->
                still.takePicture(worker, object : ImageCapture.OnImageCapturedCallback() {
                    override fun onCaptureSuccess(image: ImageProxy) {
                        val film = runCatching {
                            image.use {
                                val data = it.planes[0].buffer
                                // The frame of the same moment, or the first one after the press if the photo's time makes no sense.
                                val at = it.imageInfo.timestamp
                                val seen = recent.minByOrNull { r -> abs(r.first - at) }?.takeIf { r -> abs(r.first - at) < 300_000_000L } ?: recent.minByOrNull { r -> abs(r.second.at - asked) }
                                Film(ByteArray(data.remaining()).also(data::get), it.imageInfo.rotationDegrees, mirror, seen = seen?.second, from = from)
                            }
                        }.getOrNull()
                        if (wait.isActive) wait.resume(film)
                    }
                    override fun onError(e: ImageCaptureException) { main.execute { lastError = "photo: code ${e.imageCaptureError}" }; if (wait.isActive) wait.resume(null) }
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

    override fun follow(places: List<androidx.compose.ui.geometry.Rect>) {
        val s = sensor ?: return
        if (s.focusPlaces == 0) return
        val next = places.take(s.focusPlaces).map(::onSensor)
        val before = this.places
        // Every change is a new request to the camera. Small ones are not worth it.
        if (next.size == before.size && next.zip(before).all { (a, b) -> maxOf(abs(a.x + a.width / 2 - b.x - b.width / 2), abs(a.y + a.height / 2 - b.y - b.height / 2)) < b.width / 3 }) return
        this.places = next
        if (mode == null) { apply(); return }
        val cam = camera ?: return
        if (places.isEmpty()) { cam.cameraControl.cancelFocusAndMetering(); return }
        val points = places.take(s.focusPlaces).map { val a = placeOnSensor(it, lastTurn, front); SurfaceOrientedMeteringPointFactory(1f, 1f).createPoint(a.center.x, a.center.y, maxOf(a.width, a.height).coerceIn(.02f, 1f)) }
        val action = FocusMeteringAction.Builder(points[0], FocusMeteringAction.FLAG_AF).apply { points.drop(1).forEach { addPoint(it, FocusMeteringAction.FLAG_AF) } }.disableAutoCancel().build()
        if (cam.cameraInfo.isFocusMeteringSupported(action)) cam.cameraControl.startFocusAndMetering(action)
    }

    /** From a share of the upright picture to the sensor's own pixels. */
    private fun onSensor(r: androidx.compose.ui.geometry.Rect): MeteringRectangle {
        val s = sensor!!
        val a = placeOnSensor(r, lastTurn, front)
        // Newer phones count within what the zoom shows. Older ones count on the whole sensor.
        val z = if (s.zoomed) 1f else camera?.cameraInfo?.zoomState?.value?.zoomRatio?.coerceAtLeast(1f) ?: 1f
        // The picture is the largest 4:3 part of the sensor.
        val w = minOf(s.area.width().toFloat(), s.area.height() * 4f / 3) / z
        val h = minOf(s.area.height().toFloat(), s.area.width() * 3f / 4) / z
        fun x(v: Float) = (s.area.exactCenterX() + (v - .5f) * w).toInt().coerceIn(s.area.left, s.area.right - 1)
        fun y(v: Float) = (s.area.exactCenterY() + (v - .5f) * h).toInt().coerceIn(s.area.top, s.area.bottom - 1)
        val left = x(a.left); val top = y(a.top)
        return MeteringRectangle(left, top, (x(a.right) - left).coerceAtLeast(1), (y(a.bottom) - top).coerceAtLeast(1), MeteringRectangle.METERING_WEIGHT_MAX - 1)
    }

    private fun read(info: CameraInfo, back: Boolean, selfie: Boolean): DeviceCapabilities {
        val c2 = Camera2CameraInfo.from(info)
        fun <T> get(key: CameraCharacteristics.Key<T>): T? = c2.getCameraCharacteristic(key)
        val can = get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)?.toSet().orEmpty()
        val byHand = CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR in can
        sensor = get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)?.let {
            Sensor(it, get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF) ?: 0, Build.VERSION.SDK_INT >= 30 && get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE) != null)
        }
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
                iso = if (byHand) get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)?.let { it.lower..it.upper } else null,
                shutterNs = if (byHand) get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)?.let { it.lower..it.upper } else null,
                nearestFocus = near.takeIf { byHand && it > 0f },
                whiteBalance = CameraMetadata.CONTROL_AWB_MODE_DAYLIGHT in awb && CameraMetadata.CONTROL_AWB_MODE_INCANDESCENT in awb,
            ),
            frameRates = listOf(30) + if (rates.any { it.lower == 60 && it.upper == 60 }) listOf(60) else emptyList(),
            steadyVideo = CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON in
                get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)?.toSet().orEmpty(),
            gyroscope = gyro, longLens = long, faceFocus = (sensor?.focusPlaces ?: 0) > 0,
            steadyPhoto = CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON in
                get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)?.toSet().orEmpty(),
        )
    }

    override fun facts(): List<String> = runCatching {
        val manager = context.getSystemService(CameraManager::class.java)
        manager.cameraIdList.map { id ->
            val c = manager.getCameraCharacteristics(id)
            val side = when (c.get(CameraCharacteristics.LENS_FACING)) { CameraMetadata.LENS_FACING_FRONT -> "front"; CameraMetadata.LENS_FACING_BACK -> "back"; else -> "other" }
            val level = when (c.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)) { 0 -> "limited"; 1 -> "full"; 2 -> "legacy"; 3 -> "level 3"; else -> "external" }
            val glass = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.joinToString("/") { "%.1f".format(java.util.Locale.ROOT, it) }
            val sizes = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)?.getOutputSizes(android.graphics.ImageFormat.JPEG)?.sortedByDescending { it.width.toLong() * it.height }?.take(3)?.joinToString()
            val parts = if (Build.VERSION.SDK_INT >= 28) c.physicalCameraIds.size else 0
            val modes = extensions(id).filterNotNull().joinToString("/") { listOf("auto", "beauty", "portrait", "HDR", "night").getOrElse(it) { n -> "$n" } }
            "Camera $id: $side, $level, $glass mm, $sizes" + (if (parts > 1) ", $parts lenses in one" else "") + ", face finder ${c.get(CameraCharacteristics.STATISTICS_INFO_AVAILABLE_FACE_DETECT_MODES)?.maxOrNull() ?: 0}" + if (modes.isEmpty()) "" else ", modes $modes"
        }
    }.getOrDefault(emptyList())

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
        zoomedTo = ratio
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
        // The user's own choice wins over the faces.
        if (places.isNotEmpty()) { places = emptyList(); apply() }
        val action = FocusMeteringAction.Builder(point).apply { if (lock) disableAutoCancel() }.build()
        val focuses = cam.cameraInfo.isFocusMeteringSupported(FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AF).build())
        val done = cam.cameraControl.startFocusAndMetering(action)
        if (lock) done.addListener({
            // Another tap, a release or another camera came in between.
            if (turn != focusTurn || camera !== cam) return@addListener
            val worked = runCatching { done.get() }.isSuccess
            held = Held(focus = focuses && worked)
            // Brightness needs a moment more to settle on the place. Only then can it be held there.
            if (canHoldLight && mode == null) later.postDelayed({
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
    override fun nightBoost(on: Boolean) { if (mode == null && camera?.cameraInfo?.isLowLightBoostSupported == true) camera?.cameraControl?.enableLowLightBoostAsync(on) }

    override fun manual(values: Manual) { manual = values; apply() }

    /** Every setting that goes to the camera directly, together: each call replaces the one before. */
    private fun apply(): ListenableFuture<Void?>? {
        val control = camera?.cameraControl ?: return null
        // The phone's own processing sets all of this itself.
        if (mode != null) return null
        val values = manual
        val o = CaptureRequestOptions.Builder()
        if (bracket != 0f) {
            // Less light by a shorter time. More by a longer one, which the finder only asks for while a hand can hold it.
            val time = (lastShutter * Math.pow(2.0, bracket.toDouble())).toLong()
            val least = shutters?.lower ?: time; val most = shutters?.upper ?: time
            val short = time.coerceIn(least, most)
            // What the shortest time cannot do, the sensor's sensitivity does.
            val iso = (lastIso.toDouble() * time / short).toInt().let { v -> sensitivities?.clamp(v) ?: v }
            o.setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
            o.setCaptureRequestOption(CaptureRequest.SENSOR_SENSITIVITY, iso)
            o.setCaptureRequestOption(CaptureRequest.SENSOR_EXPOSURE_TIME, short)
        }
        longer?.takeIf { bracket == 0f && !values.exposure && !lightHeld }?.let { (time, iso) ->
            o.setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
            o.setCaptureRequestOption(CaptureRequest.SENSOR_SENSITIVITY, iso)
            o.setCaptureRequestOption(CaptureRequest.SENSOR_EXPOSURE_TIME, time)
        }
        if (lightHeld && !values.exposure) o.setCaptureRequestOption(CaptureRequest.CONTROL_AE_LOCK, true)
        if (values.exposure) {
            // Switching automatic exposure off needs both numbers. The one still on Auto keeps its last measured value.
            o.setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
            o.setCaptureRequestOption(CaptureRequest.SENSOR_SENSITIVITY, values.iso ?: lastIso)
            o.setCaptureRequestOption(CaptureRequest.SENSOR_EXPOSURE_TIME, values.shutterNs ?: lastShutter)
        }
        if (values.focus != null) {
            o.setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF)
            o.setCaptureRequestOption(CaptureRequest.LENS_FOCUS_DISTANCE, values.focus)
        } else if (places.isNotEmpty()) o.setCaptureRequestOption(CaptureRequest.CONTROL_AF_REGIONS, places.toTypedArray())
        if (compareFaces) o.setCaptureRequestOption(CaptureRequest.STATISTICS_FACE_DETECT_MODE, CameraMetadata.STATISTICS_FACE_DETECT_MODE_SIMPLE)
        values.steadyPhoto?.let {
            o.setCaptureRequestOption(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, if (it) CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON else CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_OFF)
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

/** Which of the phone's own modes suit, best first. */
internal fun enhanceModes(kind: Enhance): List<Int> = when (kind) {
    Enhance.None -> emptyList()
    Enhance.Photo -> listOf(ExtensionMode.AUTO, ExtensionMode.HDR)
    Enhance.Night -> listOf(ExtensionMode.NIGHT)
}

/** Why a mode is not worth it: it takes away a lens, zoom, the exposure slider or a good part of the photo's size. Null if all is there. */
internal fun whatIsLost(zoom: ClosedFloatingPointRange<Float>?, had: ClosedFloatingPointRange<Float>?, exposure: Boolean, hadExposure: Boolean, pixels: Long?, full: Long?): String? = when {
    had != null && (zoom == null || zoom.start > had.start * 1.05f || zoom.endInclusive < minOf(had.endInclusive, 10f) * .8f) -> "zoom"
    hadExposure && !exposure -> "exposure"
    pixels != null && full != null && pixels < full * .6f -> "photo size"
    else -> null
}

/** Turns a place in the upright picture, seen as on screen, into the same place in the sensor's own picture. */
internal fun placeOnSensor(r: androidx.compose.ui.geometry.Rect, turn: Int, mirror: Boolean): androidx.compose.ui.geometry.Rect {
    val (l, e) = if (mirror) 1 - r.right to 1 - r.left else r.left to r.right
    return when (turn) {
        90 -> androidx.compose.ui.geometry.Rect(r.top, 1 - e, r.bottom, 1 - l)
        180 -> androidx.compose.ui.geometry.Rect(1 - e, 1 - r.bottom, 1 - l, 1 - r.top)
        270 -> androidx.compose.ui.geometry.Rect(1 - r.bottom, l, 1 - r.top, e)
        else -> androidx.compose.ui.geometry.Rect(l, r.top, e, r.bottom)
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

/**
 * A longer shutter and lower ISO of the same brightness, for a phone that turns by [turning] radians a second. The picture may smear by about
 * two pixels, no more. Null if that wins less than half a stop.
 */
internal fun longer(time: Long, iso: Int, turning: Float, longest: Long, lowest: Int): Pair<Long, Int>? {
    if (time <= 0 || iso <= 0) return null
    val still = minOf(.0006f / maxOf(turning, .0001f), .25f)
    val k = minOf(still * 1e9f / time, longest.toFloat() / time, iso.toFloat() / maxOf(lowest, 1), 6f)
    return if (k < 1.4f) null else (time * k).toLong() to (iso / k).toInt()
}
