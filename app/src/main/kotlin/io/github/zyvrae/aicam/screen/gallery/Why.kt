package io.github.zyvrae.aicam.screen.gallery

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.zyvrae.aicam.control.Chip
import io.github.zyvrae.aicam.control.RoundButton
import io.github.zyvrae.aicam.design.Icon
import io.github.zyvrae.aicam.design.Ink
import io.github.zyvrae.aicam.design.Squircle
import io.github.zyvrae.aicam.design.Type
import io.github.zyvrae.aicam.design.Words
import io.github.zyvrae.aicam.engine.Frame
import io.github.zyvrae.aicam.screen.finder.FinderState
import java.util.Locale

private val Services = mapOf("groq" to "Groq", "workers_ai" to "Cloudflare Workers AI", "sambanova" to "SambaNova", "zai" to "Z.ai")

/** Why there is this photo, and what was done to it. Only what was written down when it happened; what is not known is left out. */
fun why(f: Frame): List<Pair<String, String>> = buildList {
    val n = f.note
    // An AI service can find the subject and this phone the framing round it.
    val framed = listOfNotNull(n.service?.let { Services[it] ?: it }, "this phone".takeIf { n.phone }).joinToString(" and ").ifEmpty { null }
    add("Taken by" to if (n.party != null) "Auto photos, ${n.party.lowercase()}" else if (n.byItself) "The auto shutter" else "You")
    add("Framed by" to (framed?.replaceFirstChar(Char::uppercase) ?: "You"))
    n.idea?.let { add("Idea" to it) }
    n.reason?.let { add("Reason" to it) }
    n.wish?.let { add("You asked for" to it) }
    n.score?.let { add("Score" to "$it of 100") }
    n.parts.forEach { (name, v) -> add("  $name" to "$v") }
    add("Zoom" to "%.1fx".format(Locale.ROOT, n.zoom) + (n.lens?.let { ", $it" } ?: ""))
    n.way?.let { add("Taken with" to it) }
    if (n.outOf > 1) add("Chosen from" to "${n.outOf} photos in a row")
    add("Version" to if (f.raw) "Quick one. The finished one is on its way" else if (n.grain == null) "As the camera gave it" else "Finished")
    if (f.raw) add("Photos merged" to "Still at work")
    else if (n.merged > 1 || n.left > 0) add("Photos merged" to "${n.merged}" + if (n.left > 0) ", ${n.left} left out" else "")
    if ("merge skipped" in n.work.orEmpty()) add("Merging" to "Left out, the photos did not fit each other")
    else if ("in parts" in n.work.orEmpty()) add("Merging" to "In parts, where it cost no detail")
    if ("then nowhere" in n.work.orEmpty()) add("Cleaning" to "Colour specks only, more would cost detail")
    else if ("then " in n.work.orEmpty()) add("Cleaning" to "More softly, to keep detail")
    else if ("flat places" in n.work.orEmpty()) add("Cleaning" to "Flat places only, to keep fine detail")
    n.grain?.let { (was, now) -> add("Grain" to "%.1f before, %.1f after".format(Locale.ROOT, was, now)) }
    n.shape?.let { s ->
        fun off(m: Float) = "%.2f times too ".format(Locale.ROOT, if (m > 1) m else 1 / m) + if (m > 1) "wide" else "tall"
        add("Shape" to when {
            s.chosen -> if (s.stretch == 1f) "As it came, chosen by you" else "The camera made it ${off(s.stretch)}, chosen by you. Corrected"
            s.waits -> "Not known yet. It is being measured"
            s.stretch != 1f -> if (s.measured != null) "The camera made it ${off(s.measured)}. Corrected" else if (s.remembered) "Corrected as measured on an earlier photo with this lens" else "Corrected"
            s.measured != null -> "Right, measured (%.2f)".format(Locale.ROOT, s.measured)
            s.remembered -> "Right on an earlier photo with this lens"
            else -> "Not measured, left as it came"
        })
        s.sizes?.let { add("Camera sizes" to it) }
    }
    if (f.width > 0) add("Size" to "${f.width} x ${f.height} pixels")
    if (f.saved != null) if (f.steps.isEmpty()) add("Edits" to "None") else f.steps.forEach { (a, b) -> add(a to b) }
    else add("Edits" to "Listed here once it is saved")
}

@Composable
internal fun WhyCard(state: FinderState, frame: Frame, modifier: Modifier, onClose: () -> Unit) {
    var shape by remember(frame.id) { mutableStateOf(false) }
    BackHandler { if (shape) shape = false else onClose() }
    Column(modifier.widthIn(max = 560.dp).fillMaxWidth().background(Ink.Surface, Squircle(28.dp)).padding(start = 18.dp, end = 8.dp, top = 8.dp, bottom = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Words(if (shape) "Photo shape" else "Why this photo", Type.Selected, Modifier.weight(1f), align = TextAlign.Start)
            RoundButton(Icon.Close, "Close", onClose)
        }
        Column(Modifier.weight(1f, false).heightIn(max = 420.dp).verticalScroll(rememberScrollState()).padding(end = 10.dp), Arrangement.spacedBy(9.dp)) {
            if (shape) { PhotoShape(state, frame); return@Column }
            why(frame).forEach { (name, text) ->
                Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { }, Arrangement.spacedBy(14.dp)) {
                    Words(name.trim(), Type.Body, Modifier.weight(1f).padding(start = if (name.startsWith(" ")) 14.dp else 0.dp), Ink.Muted, TextAlign.Start)
                    Words(text, Type.Body, Modifier.weight(1.3f), align = TextAlign.Start)
                }
            }
            Words("Kept on this phone only. Not in the shared photo.", Type.Label, Modifier.padding(top = 4.dp), Ink.Muted, TextAlign.Start)
        }
        Chip(if (shape) "Back" else "Photo shape", false, { shape = !shape }, Modifier.padding(top = 10.dp))
    }
}
