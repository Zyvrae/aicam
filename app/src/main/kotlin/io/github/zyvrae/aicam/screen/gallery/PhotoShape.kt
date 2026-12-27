package io.github.zyvrae.aicam.screen.gallery

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import io.github.zyvrae.aicam.control.Chip
import io.github.zyvrae.aicam.control.Press
import io.github.zyvrae.aicam.design.Ink
import io.github.zyvrae.aicam.design.Squircle
import io.github.zyvrae.aicam.design.Type
import io.github.zyvrae.aicam.design.Words
import io.github.zyvrae.aicam.engine.Frame
import io.github.zyvrae.aicam.screen.finder.FinderState

/** How wide a choice shows the photo, and how much too wide the camera then made it. */
private class Width(val title: String, val by: Float, val stretch: Float)
private val Widths = listOf(Width("75% wide", .75f, 4 / 3f), Width("As it came", 1f, 1f), Width("133% wide", 4 / 3f, .75f))

/** The same photo in three widths, narrowest first. The user taps the one that looks right, and that counts more than anything measured. */
@Composable
internal fun PhotoShape(state: FinderState, frame: Frame, modifier: Modifier = Modifier) = Column(modifier.fillMaxWidth()) {
    val chosen = state.chosenShape(frame)
    val now = frame.note.shape?.stretch ?: 1f
    val picture by produceState<ImageBitmap?>(null, frame.id) { value = state.unshaped(frame, 360)?.asImageBitmap() }
    Words("Tap the one that looks right. It counts for the ${state.cameraName(frame)}, also for photos not saved yet.", Type.Body, Modifier.padding(bottom = 10.dp), Ink.Muted, TextAlign.Start)
    picture?.let { p ->
        val shape = remember { Squircle(12.dp) }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val ratio = p.width.toFloat() / p.height; val gap = 8.dp; val rim = 5.dp
            // All equally high, so that only the width differs.
            val high = min((maxWidth - gap * 2 - rim * 6) / (ratio * Widths.sumOf { it.by.toDouble() }.toFloat()), 200.dp)
            Row(Modifier.align(Alignment.TopCenter), Arrangement.spacedBy(gap)) {
                for (w in Widths) {
                    val on = kotlin.math.abs(w.stretch - (chosen ?: now)) < .01f; val wide = (high * ratio * w.by).coerceAtLeast(38.dp)
                    Press(w.title + if (on) ", in use" else "", { state.chooseShape(frame, w.stretch) }) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(Modifier.border(2.dp, if (on) Ink.White else Ink.Surface, shape).padding(rim).size(wide, high.coerceAtLeast(38.dp)), Alignment.Center) {
                                Image(p, null, Modifier.fillMaxSize().clip(Squircle(8.dp)), contentScale = ContentScale.FillBounds)
                            }
                            Words(w.title, Type.Label, Modifier.width(wide + rim * 2).padding(top = 6.dp), if (on) Ink.White else Ink.Muted)
                        }
                    }
                }
            }
        }
    }
    Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Words(if (chosen == null) "Now chosen by the app." else "Chosen by you.", Type.Body, Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }, Ink.Muted, TextAlign.Start)
        if (chosen != null) Chip("Undo", false, { state.chooseShape(frame, null) })
    }
}
