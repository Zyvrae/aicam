package io.github.zyvrae.aicam.screen.gallery

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.min
import io.github.zyvrae.aicam.control.Press
import io.github.zyvrae.aicam.control.Ring
import io.github.zyvrae.aicam.control.RingSpec
import io.github.zyvrae.aicam.control.RingState
import io.github.zyvrae.aicam.design.DotNumber
import io.github.zyvrae.aicam.design.Squircle
import io.github.zyvrae.aicam.engine.Frame
import io.github.zyvrae.aicam.screen.finder.Item
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlin.math.roundToInt
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.zyvrae.aicam.control.Chip
import io.github.zyvrae.aicam.control.RoundButton
import io.github.zyvrae.aicam.design.Glyph
import io.github.zyvrae.aicam.design.Icon
import io.github.zyvrae.aicam.design.Ink
import io.github.zyvrae.aicam.design.Type
import io.github.zyvrae.aicam.design.Words
import io.github.zyvrae.aicam.engine.fake.SampleLooks
import io.github.zyvrae.aicam.screen.finder.FinderState
import io.github.zyvrae.aicam.screen.finder.Kept
import io.github.zyvrae.aicam.screen.finder.Shot
import kotlinx.coroutines.launch

/** Our photos, one at a time: first those that wait for a decision, then the album, newest first. */
@Composable
fun GalleryScreen(state: FinderState) {
    val items = state.items
    val shot = state.shot
    // Of a sample scene, or not safe in the app yet.
    val loose = shot?.takeIf { it.frame == null && it.saved == null }
    val count = items.size + if (loose != null) 1 else 0
    if (count == 0) return
    fun item(page: Int): Item? = items.getOrNull(page - if (loose != null) 1 else 0)
    val pager = rememberPagerState(remember { (state.start ?: shot?.frame?.id)?.let { id -> items.indexOfFirst { it.frame?.id == id } }?.takeIf { it >= 0 } ?: 0 }) { count }
    val page = pager.settledPage.coerceIn(0, count - 1)
    val now = item(page)
    var panel by remember { mutableStateOf<Panel?>(null) }
    val tool = remember(now?.frame?.id) { Grading() }
    var menu by remember { mutableStateOf(false) }
    var why by remember { mutableStateOf(false) }
    DisposableEffect(state) { onDispose { state.rest(); state.looking = null } }
    LaunchedEffect(now?.frame?.id) { state.looking = now?.frame?.id }
    BackHandler { if (why) why = false else if (menu) menu = false else state.viewing = false }
    LaunchedEffect(pager.currentPage) { menu = false; why = false }
    val scope = rememberCoroutineScope()
    BoxWithConstraints(
        // Takes every touch, so nothing behind it can be pressed.
        Modifier.fillMaxSize().background(Ink.Black).pointerInput(Unit) { detectTapGestures { } }.windowInsetsPadding(WindowInsets.safeDrawing).padding(8.dp),
    ) {
        val wide = maxWidth > maxHeight
        val low = !wide && maxHeight < 700.dp
        val side = min(maxWidth * .44f, 380.dp)
        val top: @Composable () -> Unit = {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                RoundButton(Icon.Back, "Back to the camera", { state.viewing = false })
                Words(if (now != null && now.saved == null) "Not saved yet" else if (count > 1) "${page + 1} of $count" else "Last photo", Type.Label, Modifier.weight(1f))
                if (now?.frame != null) RoundButton(Icon.More, "More about this photo", { menu = !menu }) else Spacer(Modifier.size(48.dp))
            }
            if (panel != Panel.Look && panel != Panel.Grade) if (state.waiting.size > 1 || state.waiting.isNotEmpty() && now?.saved != null) WaitingRow(state, now?.frame?.id) { id -> scope.launch { pager.animateScrollToPage(items.indexOfFirst { it.frame?.id == id }.coerceAtLeast(0)) } }
        }
        val photo: @Composable (Modifier) -> Unit = { m ->
            HorizontalPager(pager, m, pageSpacing = 12.dp, key = { item(it)?.key ?: "new" }) { i ->
                val it = item(i)
                if (it == null) { if (loose != null) Loose(loose) } else Picture(it, state, pager.settledPage == i, tool.takeIf { panel == Panel.Grade && pager.settledPage == i })
            }
        }
        val foot: @Composable () -> Unit = {
            if (now?.frame != null) Finishing(state, now.frame, panel, tool, if (wide) null else maxHeight * .52f) { panel = it }
            // Choosing a Look needs the room. The photo matters more than its buttons then.
            if (!(low && panel == Panel.Look && now?.frame != null) && !(!wide && panel == Panel.Grade && now?.frame != null)) Actions(state, now, loose, page)
        }
        if (wide) Row(Modifier.fillMaxSize(), Arrangement.spacedBy(12.dp)) {
            photo(Modifier.weight(1f).fillMaxHeight())
            Column(Modifier.width(side).fillMaxHeight().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) { top(); foot() }
        } else Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            top()
            photo(Modifier.weight(1f).fillMaxWidth().padding(vertical = 8.dp))
            foot()
        }
        if (menu && now?.frame != null) Box(Modifier.align(Alignment.TopEnd).padding(top = 52.dp)) { Chip("Why this photo", true, { menu = false; why = true }) }
        if (why && now?.frame != null) WhyCard(state, now.frame, if (wide) Modifier.align(Alignment.BottomEnd).width(side) else Modifier.align(Alignment.BottomCenter)) { why = false }
    }
}

private enum class Panel { Auto, Look, Grade }

/** Small pictures of everything that waits. */
@Composable
private fun WaitingRow(state: FinderState, chosen: String?, onChoose: (String) -> Unit) {
    val shape = remember { Squircle(12.dp) }
    LazyRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (chosen == null || state.waiting.none { it.id == chosen }) item { Words("Not saved yet", Type.Label, Modifier.padding(horizontal = 6.dp), Ink.Muted) }
        items(state.waiting, { it.id }) { f ->
            val picture by produceState<ImageBitmap?>(null, f.id, f.note.shape?.stretch) { value = state.original(f, 160)?.asImageBitmap() }
            Press("Photo that is not saved yet", { onChoose(f.id) }) {
                Box(Modifier.size(52.dp).clip(shape).background(Ink.Surface).border(if (f.id == chosen) 2.dp else 0.dp, if (f.id == chosen) Ink.White else Ink.Surface, shape)) {
                    picture?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alpha = if (f.id == chosen) 1f else .5f) }
                }
            }
        }
        if (state.waiting.size > 1) item { Chip("Save all", false, { state.waiting.forEach(state::save) }) }
    }
}

@Composable
private fun Loose(shot: Shot) = Box(Modifier.fillMaxSize(), Alignment.Center) {
    // Only a sample is shown from its small copy. A preview frame is another moment than the photo.
    if (shot.kept == Kept.Sample) Image(
        shot.picture, "Photo", Modifier.fillMaxSize(), contentScale = ContentScale.Fit,
        colorFilter = remember(shot.look) { SampleLooks.preview(shot.look)?.let(ColorFilter::colorMatrix) },
    )
}

@Composable
private fun Picture(item: Item, state: FinderState, active: Boolean, tool: Grading? = null) {
    val closer = remember { Closer() }
    var held by remember { mutableStateOf(false) }
    // Three states: being read, read, and gone. A new finish replaces the old one only when it is there.
    val latest by rememberUpdatedState(item)
    var drawnBy by remember { mutableStateOf("") }
    // The photo as it came from the camera goes over softly into the merged and cleaned one.
    var raw by remember { mutableStateOf(false) }
    var older by remember { mutableStateOf<ImageBitmap?>(null) }
    val fade = remember(older) { Animatable(1f) }
    LaunchedEffect(older) { if (older != null) { fade.animateTo(0f, tween(450)); older = null } }
    // A new save writes the same picture again, so only a photo without its original depends on it.
    val full by produceState<Result<ImageBitmap?>?>(null, item.frame?.id ?: item.saved, closer.near) {
        // Every pixel the screen can use, once someone looks closely.
        val side = if (closer.near) 2400 else 1080
        if (latest.frame == null) value = Result.success(latest.saved?.let { state.open(it, side) }?.asImageBitmap())
        else snapshotFlow { latest.frame?.let { Triple(it.edit, it.raw, it.note.shape?.stretch) } }.collectLatest { now ->
            val frame = latest.frame?.copy(edit = now?.first ?: return@collectLatest) ?: return@collectLatest
            var some = false
            state.show(frame, side) { if (raw && !frame.raw) older = value?.getOrNull(); raw = frame.raw; value = Result.success(it.picture.asImageBitmap()); drawnBy = it.by; some = true }
            if (!some && value == null) value = Result.success(null)
        }
    }
    val untouched by produceState<ImageBitmap?>(null, item.frame?.id, held, item.frame?.note?.shape?.stretch) { if (held) value = item.frame?.let { state.original(it) }?.asImageBitmap() }
    // It is on the glass when the frame after the one that draws it begins.
    LaunchedEffect(full) { if (drawnBy != "") { withFrameNanos { }; withFrameNanos { }; state.seen(drawnBy) } }
    val picture = full?.getOrNull()
    Box(Modifier.fillMaxSize(), Alignment.Center) {
        if (picture != null) {
            ZoomPicture(untouched.takeIf { held } ?: picture, "Photo", closer, active, onHold = if (item.frame != null) ({ held = it }) else null)
            older?.let { o -> if (!held) Image(o, null, Modifier.fillMaxSize().clipToBounds().graphicsLayer { alpha = fade.value; scaleX = closer.scale; scaleY = closer.scale; translationX = closer.move.x; translationY = closer.move.y }, contentScale = ContentScale.Fit) }
            val frame = item.frame; val part = tool?.part
            if (tool != null && part != null && frame != null) PartTouch(tool, part, tool.area(frame.edit, part), androidx.compose.ui.geometry.Size(picture.width.toFloat(), picture.height.toFloat()), closer) { a ->
                tool.remember(frame.edit, ""); state.change(frame, tool.with(frame.edit, a))
            }
            if (held && untouched != null) Words("Original", Type.Label, Modifier.align(Alignment.TopCenter).padding(10.dp).background(Color(0xCC000000), CircleShape).padding(horizontal = 14.dp, vertical = 8.dp))
        } else Words(if (full == null) "Finishing" else "This photo can't be opened. It may have been deleted.", Type.Body, Modifier.padding(24.dp), Ink.Muted)
    }
}

/** How strongly the photo is finished, and with which Look. */
@Composable
private fun Finishing(state: FinderState, frame: Frame, open: Panel?, tool: Grading, most: androidx.compose.ui.unit.Dp?, onOpen: (Panel?) -> Unit) = Column(horizontalAlignment = Alignment.CenterHorizontally) {
    val edit = frame.edit
    val latest by rememberUpdatedState(frame)
    LaunchedEffect(state) { state.findLooks() }
    when (open) {
        Panel.Auto -> PercentDial("Auto", frame.id, edit.auto, wait = 120) { state.change(latest, latest.edit.copy(on = true, auto = it)) }
        Panel.Look -> {
            if (edit.look != null) PercentDial("Look", frame.id + edit.look, edit.strength) { state.change(latest, latest.edit.copy(on = true, strength = it)) }
            LookPicker(state, frame) { name -> state.change(latest, latest.edit.copy(on = true, look = name)) }
        }
        Panel.Grade -> Column(if (most != null) Modifier.heightIn(max = most).verticalScroll(rememberScrollState()) else Modifier) { GradePanel(state, frame, tool) { state.change(latest, it) } }
        null -> Unit
    }
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 8.dp), Arrangement.spacedBy(8.dp)) {
        fun toggle(p: Panel) { onOpen(if (open == p) null else p); if (!edit.on) state.change(frame, edit.copy(on = true)) }
        Chip(if (edit.on) "Auto ${(edit.auto * 100).roundToInt()}%" else "Auto", edit.on && open == Panel.Auto, { toggle(Panel.Auto) })
        Chip(if (edit.on && edit.look != null) edit.look else "Look", edit.on && open == Panel.Look, { toggle(Panel.Look) })
        if (edit.on && open == Panel.Look && edit.look != null) {
            val liked = edit.look in state.hearts
            Press(if (liked) "Remove ${edit.look} from favourites" else "Add ${edit.look} to favourites", { state.heart(edit.look) }) {
                Box(Modifier.size(48.dp).background(if (liked) Ink.White else Ink.Surface, CircleShape), Alignment.Center) { Glyph(Icon.Heart, color = if (liked) Ink.Black else Ink.White) }
            }
            if (edit.look in state.ownLooks) { val scope = rememberCoroutineScope(); Chip("Remove this Look", false, { scope.launch { state.removeLook(edit.look) } }) }
        }
        Chip("Grade", edit.on && open == Panel.Grade, { toggle(Panel.Grade) })
        Chip("Off", !edit.on, { onOpen(null); state.change(frame, edit.copy(on = !edit.on)) })
    }
}

@Composable
private fun PercentDial(name: String, id: String, value: Float, wait: Long = 0, onChange: (Float) -> Unit) {
    val ring = remember(name, id) { RingState(RingSpec.percent(name, (value * 100).roundToInt())) }
    val change by rememberUpdatedState(onChange)
    LaunchedEffect(ring) { snapshotFlow { ring.detent }.drop(1).collectLatest { delay(wait); change(it / 20f) } }
    DotNumber(ring.text, "${ring.text} percent", instant = { ring.moving })
    Ring(ring, Modifier.padding(top = 4.dp))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Actions(state: FinderState, item: Item?, loose: Shot?, page: Int) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var sure by remember { mutableStateOf(false) }
    var trouble by remember { mutableStateOf<String?>(null) }
    // A question belongs to one photo. Swiping on takes it back.
    LaunchedEffect(page) { sure = false; trouble = null }
    val frame = item?.frame
    val saving = frame != null && frame.id in state.saving
    val note = when {
        trouble != null -> trouble
        sure -> if (item?.saved == null) "Delete this photo for good?" else "Delete this photo from your phone?"
        item == null && loose?.kept == Kept.Sample -> "A sample, not saved"
        item == null && loose?.kept == Kept.Failed || state.trouble != null && item?.saved == null -> "Not saved. ${state.trouble?.reason?.why ?: "Take it again"}."
        saving -> "Saving"
        else -> null
    }
    if (note != null) Words(note, Type.Body, Modifier.padding(6.dp).semantics { liveRegion = LiveRegionMode.Polite }, Ink.Muted)
    FlowRow(Modifier.padding(bottom = 8.dp), Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Arrangement.spacedBy(8.dp)) {
        if (item == null) { if (loose?.kept == Kept.Failed && state.trouble != null) Chip("Try again", true, state::tryAgain) }
        else if (sure) {
            Chip("Keep", false, { sure = false })
            Chip("Delete", true, { sure = false; state.delete(item) })
        } else {
            fun open(intent: Intent) = try { context.startActivity(intent) } catch (e: ActivityNotFoundException) { trouble = "No app on this phone can do that." }
            if (frame != null && !saving && (frame.saved == null || frame.edit != frame.savedEdit)) Chip(if (frame.saved == null) "Save" else "Save again", true, { state.save(frame) })
            item.saved?.let { saved ->
                Chip("Share", false, {
                    val send = Intent(Intent.ACTION_SEND).setType("image/jpeg").putExtra(Intent.EXTRA_STREAM, saved.uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    open(Intent.createChooser(send, null))
                })
                Chip("Open in gallery", false, { open(Intent(Intent.ACTION_VIEW).setDataAndType(saved.uri, "image/jpeg").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) })
            }
            if (!saving) Chip("Delete", false, { sure = true })
        }
    }
}
