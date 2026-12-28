package io.github.zyvrae.aicam.screen.gallery

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.zyvrae.aicam.control.Chip
import io.github.zyvrae.aicam.control.Press
import io.github.zyvrae.aicam.design.Glyph
import io.github.zyvrae.aicam.design.Icon
import io.github.zyvrae.aicam.design.Ink
import io.github.zyvrae.aicam.design.Squircle
import io.github.zyvrae.aicam.design.Type
import io.github.zyvrae.aicam.design.Words
import io.github.zyvrae.aicam.engine.Frame
import io.github.zyvrae.aicam.engine.finish.LookBook
import io.github.zyvrae.aicam.screen.finder.FinderState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** One place in the row. [look] null is the photo without a Look; [add] opens a file. */
private class Tile(val group: String, val look: String?, val add: Boolean = false)

private const val ForThis = "For this photo"
private const val Hearts = "Favourites"
private const val Yours = "Yours"

/** Every Look on the photo itself, group after group. The five that suit it come first. */
@Composable
fun LookPicker(state: FinderState, frame: Frame, onChoose: (String?) -> Unit) {
    val edit = frame.edit
    val pictures by produceState<Triple<ImageBitmap, Map<String, ImageBitmap>, List<String>>?>(null, frame.id, edit.auto, edit.strength, state.ownLooks) {
        // The large picture follows the finger, the small ones follow once it rests.
        if (value != null) delay(300)
        state.tries(frame)?.let { t -> value = Triple(t.plain.asImageBitmap(), t.looks.mapValues { it.value.asImageBitmap() }, t.forThis) }
    }
    // Hearts given now move into their group the next time, so nothing jumps under the finger.
    val hearts = remember(frame.id) { state.hearts }
    val forThis = pictures?.third.orEmpty()
    val tiles = remember(forThis, hearts, state.ownLooks) {
        buildList {
            add(Tile(ForThis, null))
            // Beside the first picture, where nobody has to look for it.
            add(Tile(ForThis, null, add = true))
            forThis.forEach { add(Tile(ForThis, it)) }
            state.ownLooks.forEach { add(Tile(Yours, it)) }
            (LookBook.Names + state.ownLooks).filter { it in hearts }.forEach { add(Tile(Hearts, it)) }
            LookBook.Groups.forEach { (g, l) -> l.forEach { add(Tile(g, it)) } }
        }
    }
    val groups = tiles.map { it.group }.distinct()
    val list = rememberLazyListState(); val heads = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val at by remember(tiles) { derivedStateOf { if (!list.canScrollForward && list.canScrollBackward) tiles.last().group else tiles.getOrNull(list.firstVisibleItemIndex)?.group ?: ForThis } }
    LaunchedEffect(at) { heads.animateScrollToItem(groups.indexOf(at).coerceAtLeast(0)) }
    // Opens where the photo's own Look is.
    LaunchedEffect(frame.id, forThis.isEmpty()) { if (edit.look != null && edit.look !in forThis && forThis.isNotEmpty()) tiles.indexOfFirst { it.look == edit.look }.takeIf { it >= 0 }?.let { list.scrollToItem(it) } }
    var trouble by remember { mutableStateOf<String?>(null) }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { file ->
        if (file != null) scope.launch { val (name, why) = state.bringLook(file); trouble = why; if (name != null) onChoose(name) }
    }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        trouble?.let { Words(it, Type.Body, Modifier.padding(horizontal = 12.dp, vertical = 6.dp).semantics { liveRegion = LiveRegionMode.Polite }, Ink.Muted) }
        LazyRow(state = heads, contentPadding = PaddingValues(horizontal = 4.dp)) {
            itemsIndexed(groups) { _, g ->
                Press("Looks, $g", { scope.launch { list.animateScrollToItem(tiles.indexOfFirst { it.group == g }) } }, Modifier.semantics { selected = g == at }) {
                    Words(g, if (g == at) Type.Selected else Type.Label, Modifier.padding(horizontal = 10.dp), if (g == at) Ink.White else Ink.Muted, maxLines = 1)
                }
            }
        }
        val wide = 72.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.7f)
        val shape = remember { Squircle(14.dp) }
        LazyRow(state = list, horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(horizontal = 4.dp)) {
            itemsIndexed(tiles, key = { _, t -> "${t.group}/${t.look}/${t.add}" }) { i, t ->
                val on = !t.add && edit.on && t.look == edit.look
                val name = if (t.add) "Add your own Look, a .cube file" else t.look ?: "No Look"
                // A little room between groups.
                Press(name, { trouble = null; if (t.add) open.launch(arrayOf("*/*")) else onChoose(t.look) }, Modifier.padding(start = if (i > 0 && tiles[i - 1].group != t.group) 14.dp else 0.dp).semantics { selected = on }, give = .96f) {
                    Column(Modifier.width(wide), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.size(wide).clip(shape).background(Ink.Surface).border(if (on) 2.5.dp else 0.dp, if (on) Ink.White else Color.Transparent, shape), Alignment.Center) {
                            val p = pictures
                            if (t.add) Glyph(Icon.Add) else (if (t.look == null) p?.first else p?.second?.get(t.look))?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                            if (t.look != null && t.look in state.hearts) Box(Modifier.align(Alignment.TopEnd).padding(5.dp).size(20.dp).background(Color(0x99000000), CircleShape), Alignment.Center) { Glyph(Icon.Heart, size = 13.dp) }
                        }
                        Words(if (t.add) "Add your own (.cube)" else name, Type.Label, Modifier.padding(top = 5.dp, bottom = 4.dp).wrapContentWidth(), if (on) Ink.White else Ink.Muted, TextAlign.Center, maxLines = if (t.add) 3 else 1)
                    }
                }
            }
        }
    }
}
