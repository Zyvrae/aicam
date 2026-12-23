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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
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
import io.github.zyvrae.aicam.design.Icon
import io.github.zyvrae.aicam.design.Ink
import io.github.zyvrae.aicam.design.Type
import io.github.zyvrae.aicam.design.Words
import io.github.zyvrae.aicam.engine.Saved
import io.github.zyvrae.aicam.engine.fake.SampleLooks
import io.github.zyvrae.aicam.screen.finder.FinderState
import io.github.zyvrae.aicam.screen.finder.Kept
import io.github.zyvrae.aicam.screen.finder.Shot
import kotlinx.coroutines.launch

/** One page: a photo in the album, or the one that was just taken and is not in it yet. */
private class Page(val saved: Saved?, val shot: Shot?)

/** All photos in our album, one at a time. Newest first. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GalleryScreen(state: FinderState) {
    val shot = state.shot
    val pages = remember(shot, shot?.saved, state.photos) {
        buildList {
            if (shot != null && shot.saved == null) add(Page(null, shot))
            state.photos.forEach { add(Page(it, shot.takeIf { s -> s?.saved == it })) }
            // Saved, but the album has not been read again yet.
            if (isEmpty() && shot != null) add(Page(shot.saved, shot))
        }
    }
    if (pages.isEmpty()) return
    val pager = rememberPagerState { pages.size }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val page = pages[pager.settledPage.coerceIn(pages.indices)]
    var sure by remember { mutableStateOf(false) }
    var trouble by remember { mutableStateOf<String?>(null) }
    // A question belongs to one photo. Swiping on takes it back.
    LaunchedEffect(pager.currentPage) { sure = false; trouble = null }
    BackHandler { state.viewing = false }
    Column(
        // Takes every touch, so nothing behind it can be pressed.
        Modifier.fillMaxSize().background(Ink.Black).pointerInput(Unit) { detectTapGestures { } }
            .windowInsetsPadding(WindowInsets.safeDrawing).padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            RoundButton(Icon.Back, "Back to the camera", { state.viewing = false })
            Words(if (pages.size > 1) "${pager.currentPage + 1} of ${pages.size}" else "Last photo", Type.Label, Modifier.weight(1f).padding(end = 48.dp))
        }
        HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth().padding(vertical = 8.dp), pageSpacing = 12.dp, key = { pages[it].saved?.uri?.toString() ?: "new" }) { i ->
            Picture(pages[i], state, pager.settledPage == i)
        }
        val note = when {
            trouble != null -> trouble
            sure -> "Delete this photo from your phone?"
            page.saved != null -> null
            page.shot?.kept == Kept.Sample -> "A sample, not saved"
            page.shot?.kept == Kept.Saving -> "Saving"
            page.shot?.kept == Kept.Failed -> "Not saved. ${state.trouble?.reason?.why ?: "Take it again"}."
            else -> null
        }
        if (note != null) Words(note, Type.Body, Modifier.padding(12.dp).semantics { liveRegion = LiveRegionMode.Polite }, Ink.Muted)
        val saved = page.saved
        FlowRow(Modifier.padding(bottom = 8.dp), Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Arrangement.spacedBy(8.dp)) {
            if (saved == null) {
                if (page.shot?.kept == Kept.Failed && state.trouble != null) Chip("Try again", true, state::tryAgain)
            } else if (sure) {
                Chip("Keep", false, { sure = false })
                Chip("Delete", true, { scope.launch { if (!state.delete(saved)) trouble = "The phone would not delete it. Try in your gallery app."; sure = false } })
            } else {
                fun open(intent: Intent) = try { context.startActivity(intent) } catch (e: ActivityNotFoundException) { trouble = "No app on this phone can do that." }
                Chip("Share", false, {
                    val send = Intent(Intent.ACTION_SEND).setType("image/jpeg").putExtra(Intent.EXTRA_STREAM, saved.uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    open(Intent.createChooser(send, null))
                })
                Chip("Open in gallery", false, { open(Intent(Intent.ACTION_VIEW).setDataAndType(saved.uri, "image/jpeg").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) })
                Chip("Delete", false, { sure = true })
            }
        }
    }
}

@Composable
private fun Picture(page: Page, state: FinderState, active: Boolean) {
    // Three states: being read, read, and gone.
    val full by produceState<Result<ImageBitmap?>?>(null, page.saved) { value = page.saved?.let { Result.success(state.open(it)?.asImageBitmap()) } }
    val closer = remember { Closer() }
    // Every pixel, once someone looks closely.
    val fine by produceState<ImageBitmap?>(null, page.saved, closer.near) { value = if (closer.near) page.saved?.let { state.open(it, 3000) }?.asImageBitmap() else null }
    val real = fine ?: full?.getOrNull()
    // A sample has nothing but its small copy. A real photo is never replaced by one: it shows another moment.
    val picture = real ?: page.shot?.picture?.takeIf { page.shot.kept == Kept.Sample }
    Box(Modifier.fillMaxSize(), Alignment.Center) {
        if (picture != null) ZoomPicture(picture, "Photo", closer, active)
        else if (full != null) Words("This photo can't be opened. It may have been deleted.", Type.Body, Modifier.padding(24.dp), Ink.Muted)
    }
}
