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
import io.github.zyvrae.aicam.engine.compared
import io.github.zyvrae.aicam.engine.FaceEngine
import io.github.zyvrae.aicam.engine.FaceFrame
import io.github.zyvrae.aicam.engine.NotSaved
import io.github.zyvrae.aicam.engine.SaveResult
import io.github.zyvrae.aicam.engine.Film
import io.github.zyvrae.aicam.engine.Frame
import io.github.zyvrae.aicam.engine.Keep
import io.github.zyvrae.aicam.engine.KeepResult
import io.github.zyvrae.aicam.engine.NoKeep
import io.github.zyvrae.aicam.engine.Note
import io.github.zyvrae.aicam.engine.finish.Edit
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
class StillCamera(scene: SampleScene = SampleScene.Market, override var capabilities: DeviceCapabilities = DeviceCapabilities.Everything, own: Bitmap? = null) : CameraEngine {
    override var status by mutableStateOf(CameraStatus.Running)
    override var front by mutableStateOf(false)
    override val stats = CameraStats(30f, 900, 2, "1440 x 1080")
    override val focal = 1.05f
    override var watcher: ((LumaGrid) -> Unit)? = null
    override var faceWatcher: ((FaceFrame) -> Unit)? = null
    override var compareFaces = false
    override var dim by mutableStateOf(false)
    override val way get() = enhanced ?: "Full size"
    var followed: List<androidx.compose.ui.geometry.Rect> = emptyList()
    override fun follow(places: List<androidx.compose.ui.geometry.Rect>) { followed = places }

    private val picture: Bitmap = own ?: BitmapFactory.decodeResource(RuntimeEnvironment.getApplication().resources, scene.image)
        .let { Bitmap.createBitmap(it, it.width / 5, it.height / 5, it.width * 3 / 5, it.height * 3 / 5) }
    var lastZoom = 1f
    var lastManual = Manual()
    var lastExposure = 0
    var lastFocus: Pair<Offset, Boolean>? = null
    var torch = false
    var boost = false
    override var enhanced by mutableStateOf<String?>(null)
    var kind = io.github.zyvrae.aicam.engine.Enhance.None
    override fun enhance(kind: io.github.zyvrae.aicam.engine.Enhance) { this.kind = kind }
    override var session by mutableStateOf(0)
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
    /** Whether this phone manages test photos, and how many it took. */
    var probing = true
    var probes = 0
    override suspend fun probe(): Film? { if (squeezes == null || !probing || broken) return null; probes++; return shoot().also { shots-- } }
    /** How long one photo takes. */
    var takes = 0L
    /** Like a real camera: sideways, unmirrored, and zoomed in as told. */
    override suspend fun shoot(): Film? {
        shots++
        if (takes > 0) kotlinx.coroutines.delay(takes)
        if (broken) return null
        val w = (picture.width / lastZoom.coerceAtLeast(1f)).roundToInt()
        val h = (picture.height / lastZoom.coerceAtLeast(1f)).roundToInt()
        val raw = Bitmap.createBitmap(picture, (picture.width - w) / 2, (picture.height - h) / 2, w, h, Matrix().apply { postRotate(-turn.toFloat()) }, false)
        val from = if (squeezes == null) null else source!!
        if (from == null || !squeezed) return film(raw, from, w, h)
        // As some phones do: a 16:9 cut of the sensor, squeezed into a 4:3 file. The sensor lies on its side.
        val high = (raw.height * keeps).roundToInt()
        val cut = Bitmap.createBitmap(raw, 0, (raw.height - high) / 2, raw.width, high)
        // In the sensor's own size there is nothing to squeeze.
        return if (tall) film(cut, from, w, h) else film(Bitmap.createScaledBitmap(cut, raw.width, raw.height, true), from, w, h)
    }

    /** What the camera sends besides the photo to compare it with. */
    enum class Sends { Same, Plain, Moving }
    var squeezes: Sends? = null
    /** Whether its photos are a 16:9 cut squeezed into 4:3, and what its live picture shows of the view: all of it, the 4:3 piece of that same cut, or the cut, squeezed too. */
    var squeezed = true
    /** How much of the sensor's short side its cut keeps. */
    var keeps = .75f
    /** Photos in the sensor's own 16:9 size, if this phone has one. */
    var tall = false
    var hasTall = false
    override suspend fun tall(on: Boolean): Boolean { if (on && !hasTall || on == tall) return false; tall = on; return true }
    enum class Live { Whole, Piece, Squeezed }
    var sees = Live.Whole
    override val source get() = squeezes?.let { io.github.zyvrae.aicam.engine.Source(if (front) "front" else if (enhanced != null) "back hdr" else "back", "large", "1.0x", "photo large", listOfNotNull("dim".takeIf { dim }, "zoomed".takeIf { lastZoom > 1.03f }, "16:9".takeIf { tall }).joinToString(" ")) }
    override var brackets = false
    override val lit get() = .01f
    val lights = mutableListOf<Float>()
    override suspend fun shoot(stops: Float): Film? { lights += stops; return shoot().also { shots-- } }

    private fun film(raw: Bitmap, from: io.github.zyvrae.aicam.engine.Source?, w: Int, h: Int): Film {
        var send = raw; var live = Bitmap.createBitmap(picture, (picture.width - w) / 2, (picture.height - h) / 2, w, h)
        // Upright the cut is the narrower one.
        if (sees != Live.Whole) live = Bitmap.createBitmap(live, live.width / 8, if (sees == Live.Piece) live.height / 8 else 0, live.width * 3 / 4, if (sees == Live.Piece) live.height * 3 / 4 else live.height)
            .let { if (sees == Live.Piece) it else Bitmap.createScaledBitmap(it, live.width, live.height, true) }
        if (squeezes == Sends.Plain) { send = raw.copy(Bitmap.Config.ARGB_8888, true).apply { eraseColor(0xFF808890.toInt()) }; live = live.copy(Bitmap.Config.ARGB_8888, true).apply { eraseColor(0xFF808890.toInt()) } }
        if (squeezes == Sends.Moving) live = Bitmap.createBitmap(live, 0, 0, live.width, live.height, Matrix().apply { postScale(-1f, -1f) }, true)
        return Film(ByteArrayOutputStream().also { send.compress(Bitmap.CompressFormat.JPEG, 98, it) }.toByteArray(), turn, front, seen = from?.let { seen(live) }, from = from)
    }
}

/** A gallery in memory, which develops photos the real way. */
class StillStore : PhotoStore {
    val photos = linkedMapOf<Saved, Bitmap>()
    val films = linkedMapOf<String, Pair<Film, Float>>()
    private var given = 0
    val kept = linkedMapOf<String, Frame>()
    var full = false
    /** The app's own storage is full too. */
    var stuffed = false
    var changes = 0
    override suspend fun keep(film: Film, aspect: Float, edit: Edit, note: Note): KeepResult {
        if (stuffed) return NoKeep(NotSaved.NoRoom)
        val f = Frame("${++given}", edit, note)
        films[f.id] = film to aspect; kept[f.id] = f
        return Keep(f)
    }
    /** What came beside the first photo, and which photos were finished. */
    val beside = linkedMapOf<String, List<io.github.zyvrae.aicam.engine.More>>()
    val finished = mutableListOf<String>()
    override suspend fun add(frame: Frame, more: List<io.github.zyvrae.aicam.engine.More>) { beside[frame.id] = more }
    override suspend fun finish(frame: Frame): io.github.zyvrae.aicam.engine.Finished {
        finished += frame.id
        gate?.await()
        val n = beside[frame.id].orEmpty().size
        val done = kept.getValue(frame.id).let { it.copy(raw = false, note = it.note.copy(merged = n + 1, grain = if (n > 0) 3.2f to .7f else null)) }
        kept[frame.id] = done
        return io.github.zyvrae.aicam.engine.Finished(done)
    }
    /** Holds finishing up until it opens. */
    var gate: kotlinx.coroutines.CompletableDeferred<Unit>? = null
    override suspend fun reshape(frame: Frame, shape: io.github.zyvrae.aicam.engine.Shape): Frame {
        val (film, aspect) = films.getValue(frame.id); val again = film.stretch != shape.stretch; film.stretch = shape.stretch
        return kept.getValue(frame.id).copy(raw = again || kept.getValue(frame.id).raw, note = kept.getValue(frame.id).note.copy(shape = shape)).also { kept[frame.id] = it; films[frame.id] = film to aspect }
    }
    /** Whether the phone's own gallery lets go of a photo. */
    var holdsOn = false
    override suspend fun frames() = kept.values.reversed()
    override suspend fun show(frame: Frame, side: Int) = films[frame.id]?.let { (f, a) -> develop(f, a) }?.let { b ->
        val e = frame.edit; if (e.grade == null && e.areas.none { it.works }) b else b.copy(Bitmap.Config.ARGB_8888, true).also { c -> val p = io.github.zyvrae.aicam.engine.live.BitmapPixels(c); val f = io.github.zyvrae.aicam.engine.finish.Finish; f.areas(p, e.areas); val (t, m) = f.tone(e, null); f.look(p, t, m, io.github.zyvrae.aicam.engine.finish.Edges(0f, 0f)) }
    }
    override suspend fun original(frame: Frame, side: Int) = show(frame.copy(edit = Edit()), side)
    val own = mutableListOf<String>()
    override suspend fun ownLooks() = own.toList()
    override suspend fun removeLook(name: String) { own -= name }
    override suspend fun suits(frame: Frame) = "Brass"
    override suspend fun suggest(frame: Frame) = io.github.zyvrae.aicam.engine.finish.suggest(io.github.zyvrae.aicam.engine.finish.Sight(.4f, .7f, .3f, .1f, .5f, .1f, false, false))
    override suspend fun keepLook(edit: Edit) = "My Look".also { own += it }
    override suspend fun gentle(frame: Frame) = "Brass"
    /** Real Looks on the photo, so that the picker can be judged by eye. */
    override suspend fun tries(frame: Frame): io.github.zyvrae.aicam.engine.Tries? {
        val b = show(frame, 0) ?: return null
        val k = 132f / minOf(b.width, b.height)
        val small = Bitmap.createScaledBitmap(b, (b.width * k).toInt(), (b.height * k).toInt(), true)
        fun with(name: String): Bitmap { val c = small.copy(Bitmap.Config.ARGB_8888, true); io.github.zyvrae.aicam.engine.finish.Finish.look(io.github.zyvrae.aicam.engine.live.BitmapPixels(c), looks.table(name), 1f, io.github.zyvrae.aicam.engine.finish.Edges(0f, 0f)); return c }
        val book = io.github.zyvrae.aicam.engine.finish.LookBook
        return io.github.zyvrae.aicam.engine.Tries(small, book.Names.associateWith(::with), book.forPhoto(book.sight(io.github.zyvrae.aicam.engine.live.BitmapPixels(small), false), null, null, looks::table))
    }
    private val looks by lazy { io.github.zyvrae.aicam.engine.finish.Looks(java.io.File(PictureSet.root, "app/src/main/assets/looks.bin").readBytes()) }
    override suspend fun change(frame: Frame) { kept[frame.id] = frame; changes++ }
    override suspend fun save(frame: Frame): Pair<Frame, SaveResult> {
        if (full) return frame to NotSaved.NoRoom
        val uri = frame.saved ?: Uri.parse("content://test/${photos.size}")
        photos[Saved(uri)] = show(frame, 0)!!
        val done = frame.copy(saved = uri, savedEdit = frame.edit, width = photos[Saved(uri)]!!.width, height = photos[Saved(uri)]!!.height, steps = listOf("Contrast" to "12%"))
        kept[frame.id] = done
        return done to Saved(uri)
    }
    override suspend fun forget(frame: Frame) { kept -= frame.id; films -= frame.id }
    override suspend fun all() = photos.keys.reversed()
    override suspend fun open(photo: Saved, side: Int) = photos[photo]
    override suspend fun delete(photo: Saved) = !holdsOn && photos.remove(photo) != null
}

@Composable
fun Finder(
    scene: SampleScene = SampleScene.Dusk, engine: CoachEngine? = null, camera: CameraEngine? = null,
    now: () -> Long = { 0 }, onTurnOn: (() -> Unit)? = null, store: PhotoStore? = StillStore(), memory: Memory = Memory.Short(saveAll = true), faces: FaceEngine? = null, ears: io.github.zyvrae.aicam.engine.Ears? = null, onState: (FinderState) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val state = remember { FinderState(scope, Haptics { }, scene, engine, camera, now, store, memory, faces, ears).also(onState) }
    FinderScreen(state, onTurnOn, onDebug = {})
}

/** Pretend ears: the test says what they hear. */
class StillEars(override var private: Boolean = false, var allowed: Boolean = true) : io.github.zyvrae.aicam.engine.Ears {
    override val able = true
    var asked = 0
    var listening = false
    lateinit var words: (String) -> Unit
    lateinit var end: (io.github.zyvrae.aicam.engine.Heard) -> Unit
    override fun allow(then: (Boolean) -> Unit) { asked++; then(allowed) }
    override fun listen(words: (String) -> Unit, end: (io.github.zyvrae.aicam.engine.Heard) -> Unit) { listening = true; this.words = words; this.end = { listening = false; end(it) } }
    override fun stop() { listening = false }
    override fun drop() { listening = false }
}

/** A picture as a camera would send it, for comparing: averaged down like a photo, or picked cell by cell like a live frame. */
internal fun seen(b: Bitmap): LumaGrid {
    val g = compared(b.width, b.height)
    val s = Bitmap.createScaledBitmap(b, g.width * 2, g.height * 2, true)
    for (y in 0 until g.height) for (x in 0 until g.width) {
        var v = 0
        for (j in 0..1) for (i in 0..1) { val c = s.getPixel(x * 2 + i, y * 2 + j); v += ((c shr 16 and 255) * 77 + (c shr 8 and 255) * 150 + (c and 255) * 29) shr 8 }
        g.cells[y * g.width + x] = (v / 4).toByte()
    }
    return g
}
