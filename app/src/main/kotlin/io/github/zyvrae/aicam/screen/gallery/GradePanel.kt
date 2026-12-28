package io.github.zyvrae.aicam.screen.gallery

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import io.github.zyvrae.aicam.control.Chip
import io.github.zyvrae.aicam.design.DotNumber
import io.github.zyvrae.aicam.control.Press
import io.github.zyvrae.aicam.control.Ring
import io.github.zyvrae.aicam.control.RingSpec
import io.github.zyvrae.aicam.control.RingState
import io.github.zyvrae.aicam.design.Ink
import io.github.zyvrae.aicam.design.Type
import io.github.zyvrae.aicam.design.Words
import io.github.zyvrae.aicam.engine.Frame
import io.github.zyvrae.aicam.engine.finish.Area
import io.github.zyvrae.aicam.engine.finish.Edit
import io.github.zyvrae.aicam.engine.finish.Grade
import io.github.zyvrae.aicam.engine.finish.Hue
import io.github.zyvrae.aicam.engine.finish.HueKnob
import io.github.zyvrae.aicam.engine.finish.Knob
import io.github.zyvrae.aicam.engine.finish.Tone
import io.github.zyvrae.aicam.screen.finder.FinderState
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/** What is being graded, and the steps back. One for each photo. */
@Stable
class Grading {
    /** Null is the whole photo. */
    var part by mutableStateOf<Area.Kind?>(null)
    var brush by mutableStateOf(.12f)
    var page by mutableStateOf(0)
    var hue by mutableStateOf(Hue.Red)
    var hueKnob by mutableStateOf(HueKnob.Amount)
    val past = mutableStateListOf<Edit>()
    /** Counts what did not come from a ring, so that the ring starts again from the new value. */
    var jumps by mutableStateOf(0)
    private var last = ""

    fun grade(e: Edit) = part?.let { p -> area(e, p).grade } ?: e.grade ?: Grade()
    fun area(e: Edit, kind: Area.Kind) = e.areas.find { it.kind == kind } ?: Area(kind)
    /** One turn of a ring is one step back, however many values it passed. */
    fun remember(e: Edit, what: String) { if (what == last && what.isNotEmpty()) return; last = what; past += e; if (past.size > 40) past.removeAt(0) }
    fun with(e: Edit, g: Grade): Edit = part?.let { p -> with(e, area(e, p).copy(grade = g)) } ?: e.copy(on = true, grade = g.takeIf { !it.none })
    fun with(e: Edit, a: Area): Edit = e.copy(on = true, areas = (e.areas.filter { it.kind != a.kind } + a).filter { !it.grade.none || it.strokes.isNotEmpty() }.sortedBy { it.kind })
    fun back(): Edit? { last = ""; jumps++; return past.removeLastOrNull() }
}

private const val Colours = 7
private const val Wheels = 8

@Composable
fun GradePanel(state: FinderState, frame: Frame, tool: Grading, onChange: (Edit) -> Unit) = Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
    val edit by rememberUpdatedState(frame.edit)
    val grade = tool.grade(frame.edit)
    val scope = rememberCoroutineScope()
    var told by remember(frame.id) { mutableStateOf<String?>(null) }
    var ask by remember(frame.id) { mutableStateOf(false) }
    fun put(what: String, next: Edit) { if (next != edit) { tool.remember(edit, what); told = null; onChange(next) } }
    val ideas = state.graded?.takeIf { it.id == frame.id }
    val note = told ?: when {
        ask -> "A small copy of this photo goes to an AI service, without place or name. Only settings come back."
        state.grading == frame.id -> "Looking at the photo"
        ideas != null && frame.edit.grade == null && tool.part == null -> ideas.why
        tool.part == Area.Kind.Brush && tool.area(frame.edit, Area.Kind.Brush).strokes.isEmpty() -> "Paint on the photo, then set how it changes"
        tool.part == Area.Kind.Gradient && tool.area(frame.edit, Area.Kind.Gradient).strokes.isEmpty() -> "Draw a line on the photo, it fades along it"
        else -> null
    }
    note?.let { Words(it, Type.Body, Modifier.padding(horizontal = 12.dp, vertical = 4.dp).semantics { liveRegion = LiveRegionMode.Polite }, Ink.Muted) }
    Line {
        if (ask) {
            Chip("Send it", true, { ask = false; state.agreeCoach(); state.gradeIt(frame, true) })
            Chip("Only this phone", false, { ask = false; state.gradeIt(frame, false) })
        } else {
            if (ideas == null) Chip("Grade it for me", state.grading == frame.id, { if (state.grading == null) if (state.asksFirst) ask = true else state.gradeIt(frame, true) })
            else ideas.all.forEach { s -> Chip(s.name, frame.edit.grade == s.grade, { tool.part = null; tool.jumps++; put("", edit.copy(on = true, grade = s.grade)) }) }
            if (tool.past.isNotEmpty()) Chip("Undo", false, { tool.back()?.let { told = null; onChange(it) } })
            if (frame.edit.grade != null || frame.edit.areas.isNotEmpty()) Chip("Reset", false, { tool.jumps++; put("", edit.copy(grade = null, areas = emptyList())) })
            if (frame.edit.grade != null) Chip("Save as my Look", false, { scope.launch { told = state.keepLook(edit)?.let { "Saved. Find \"$it\" under Look, Yours." } ?: "Not saved. Is the phone full?" } })
        }
    }
    Line {
        Tab("Whole photo", tool.part == null) { tool.part = null; tool.jumps++ }
        Area.Kind.entries.forEach { k -> Tab(k.title, tool.part == k) { tool.part = k; tool.jumps++ } }
        if (tool.part == Area.Kind.Brush) listOf("Small" to .06f, "Medium" to .12f, "Large" to .25f).forEach { (n, v) -> Chip(n, tool.brush == v, { tool.brush = v }) }
        tool.part?.let { p -> if (tool.area(frame.edit, p).strokes.isNotEmpty()) Chip("Clear", false, { tool.jumps++; put("", tool.with(edit, Area(p))) }) }
    }
    if (tool.page == Colours) Line {
        Tab("Back", false) { tool.page = 0 }
        Hue.entries.forEach { h -> Tab(h.title, tool.hue == h) { tool.hue = h } }
    } else Line {
        Knob.entries.forEach { k -> Tab(k.title, tool.page == k.ordinal) { tool.page = k.ordinal } }
        Tab("Single colours", false) { tool.page = Colours }
        Tab("Wheels", tool.page == Wheels) { tool.page = Wheels }
    }
    when (tool.page) {
        Wheels -> Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), Arrangement.SpaceEvenly) {
            Tone.entries.forEach { t ->
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Wheel(t.title, grade[t], { x, y -> put("wheel $t ${tool.part}", tool.with(edit, tool.grade(edit).with(t, x, y))) })
                    Words(t.title, Type.Label, Modifier.padding(top = 4.dp), Ink.Muted, maxLines = 1)
                }
            }
        }
        Colours -> {
            Line { HueKnob.entries.forEach { k -> Chip(k.title, tool.hueKnob == k, { tool.hueKnob = k }) } }
            SignedDial("${tool.hue.title}, ${tool.hueKnob.title.lowercase()}", "${frame.id} ${tool.part} ${tool.jumps}", grade[tool.hue, tool.hueKnob]) { put("${tool.hue} ${tool.hueKnob} ${tool.part}", tool.with(edit, tool.grade(edit).with(tool.hue, tool.hueKnob, it))) }
        }
        else -> Knob.entries[tool.page].let { k -> SignedDial(k.title, "${frame.id} ${tool.part} ${tool.jumps}", grade[k]) { put("$k ${tool.part}", tool.with(edit, tool.grade(edit).with(k, it))) } }
    }
}

@Composable
private fun Line(content: @Composable RowScope.() -> Unit) = Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 2.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically, content)

@Composable
private fun Tab(name: String, on: Boolean, onClick: () -> Unit) = Press(name, onClick, Modifier.semantics { selected = on }) {
    Words(name, if (on) Type.Selected else Type.Label, Modifier.padding(horizontal = 9.dp), if (on) Ink.White else Ink.Muted, maxLines = 1)
}

/** From -100 to 100 in steps of 5. */
@Composable
private fun SignedDial(name: String, id: String, value: Float, onChange: (Float) -> Unit) {
    val ring = remember(name, id) { RingState(RingSpec.signed(name, (value * 20).roundToInt())) }
    val change by rememberUpdatedState(onChange)
    LaunchedEffect(ring) { snapshotFlow { ring.detent }.drop(1).collect { change(it / 20f) } }
    DotNumber(ring.text, "$name ${ring.text}", instant = { ring.moving })
    Ring(ring, Modifier.padding(top = 4.dp))
}

/** Colours round the wheel as OKLab has them, against the clock from the right. */
private val Round = listOf(0xFFE0607F, 0xFFE2674F, 0xFFCF7E22, 0xFFAD9412, 0xFF80A53A, 0xFF3FAF6E, 0xFF00B0A0, 0xFF00ABC6, 0xFF3B9FE0, 0xFF7F8FE6, 0xFFAE7DD6, 0xFFCF6BB0).map { Color(it) }
private val Clockwise = listOf(Round[0]) + Round.drop(1).reversed() + Round[0]

/** Drag the dot towards a colour. Two taps bring it back to the middle. */
@Composable
private fun Wheel(name: String, at: Pair<Float, Float>, onChange: (Float, Float) -> Unit) {
    val change by rememberUpdatedState(onChange)
    val ring = remember { Brush.sweepGradient(Clockwise) }
    Canvas(
        Modifier.widthIn(max = 96.dp).fillMaxWidth().aspectRatio(1f).semantics { contentDescription = "Tint for ${name.lowercase()} parts"; stateDescription = "${(kotlin.math.hypot(at.first, at.second) * 100).roundToInt()} percent" }
            .pointerInput(Unit) {
                var before = 0L
                awaitEachGesture {
                    val r = size.width / 2f - 14.dp.toPx()
                    fun put(o: Offset) = change((o.x - size.width / 2f) / r, (size.height / 2f - o.y) / r)
                    val down = awaitFirstDown(); down.consume()
                    if (down.uptimeMillis - before < 300) { change(0f, 0f); before = 0; return@awaitEachGesture }
                    before = down.uptimeMillis
                    while (true) {
                        val e = awaitPointerEvent().changes.first()
                        if (!e.pressed) break
                        if ((e.position - down.position).getDistance() > viewConfiguration.touchSlop / 2) { put(e.position); before = 0 }
                        e.consume()
                    }
                }
            },
    ) {
        val r = size.width / 2
        drawCircle(ring, r - 6.dp.toPx(), style = androidx.compose.ui.graphics.drawscope.Stroke(6.dp.toPx()))
        drawCircle(Ink.Surface, r - 10.dp.toPx())
        drawCircle(Ink.Muted, 1.5.dp.toPx())
        val p = Offset(r + at.first * (r - 14.dp.toPx()), r - at.second * (r - 14.dp.toPx()))
        drawCircle(Ink.Black, 9.dp.toPx(), p); drawCircle(Ink.White, 7.dp.toPx(), p)
    }
}

/** Lies over the photo while a part is chosen: a finger paints, or draws the line a gradient follows. */
@Composable
fun PartTouch(tool: Grading, kind: Area.Kind, area: Area, picture: Size, closer: Closer, onArea: (Area) -> Unit) {
    var line by remember { mutableStateOf<List<Float>>(emptyList()) }
    val now by rememberUpdatedState(area); val done by rememberUpdatedState(onArea)
    fun place(view: Size): Rect {
        val k = min(view.width / picture.width, view.height / picture.height) * closer.scale
        val w = picture.width * k; val h = picture.height * k
        return Rect(Offset(view.width / 2 + closer.move.x - w / 2, view.height / 2 + closer.move.y - h / 2), Size(w, h))
    }
    Canvas(
        Modifier.fillMaxSize().semantics { contentDescription = if (kind == Area.Kind.Brush) "Paint on the photo" else "Draw a line on the photo" }
            .pointerInput(kind, picture) {
                awaitEachGesture {
                    val box = place(Size(size.width.toFloat(), size.height.toFloat()))
                    fun at(o: Offset) = listOf(((o.x - box.left) / box.width).coerceIn(0f, 1f), ((o.y - box.top) / box.height).coerceIn(0f, 1f))
                    val down = awaitFirstDown(); if (!box.contains(down.position)) return@awaitEachGesture
                    down.consume(); line = at(down.position)
                    var last = down.position
                    while (true) {
                        val e = awaitPointerEvent().changes.first()
                        e.consume()
                        if (kind == Area.Kind.Gradient) line = line.take(2) + at(e.position)
                        // Not every point a finger passes is needed.
                        else if ((e.position - last).getDistance() > 6.dp.toPx() && line.size < 2_000) { line = line + at(e.position); last = e.position }
                        if (!e.pressed) break
                    }
                    val drawn = line; line = emptyList()
                    if (kind == Area.Kind.Brush) done(now.copy(strokes = (now.strokes + listOf(drawn)).takeLast(60), size = tool.brush))
                    else if (drawn.size == 4 && (Offset(drawn[0] * box.width, drawn[1] * box.height) - Offset(drawn[2] * box.width, drawn[3] * box.height)).getDistance() > 24.dp.toPx()) done(now.copy(strokes = listOf(drawn)))
                }
            },
    ) {
        val box = place(size)
        // What was painted stays marked until it changes something.
        val marks = if (line.isNotEmpty()) listOf(line) else if (area.grade.none || kind == Area.Kind.Gradient) area.strokes else emptyList()
        marks.forEach { stroke(it, kind, box, (if (line.isNotEmpty()) tool.brush else area.size) * min(box.width, box.height)) }
    }
}

private fun DrawScope.stroke(s: List<Float>, kind: Area.Kind, box: Rect, r: Float) {
    fun p(i: Int) = Offset(box.left + s[i * 2] * box.width, box.top + s[i * 2 + 1] * box.height)
    if (kind == Area.Kind.Gradient) {
        if (s.size < 4) return
        drawLine(Ink.Black, p(0), p(1), 5.dp.toPx(), StrokeCap.Round, alpha = .5f); drawLine(Ink.White, p(0), p(1), 2.dp.toPx(), StrokeCap.Round)
        drawCircle(Ink.White, 8.dp.toPx(), p(0)); drawCircle(Ink.White, 4.dp.toPx(), p(1))
    } else {
        val path = androidx.compose.ui.graphics.Path().apply { moveTo(p(0).x, p(0).y); for (i in 1 until s.size / 2) lineTo(p(i).x, p(i).y); if (s.size == 2) lineTo(p(0).x + .1f, p(0).y) }
        drawPath(path, Ink.Lime, .35f, androidx.compose.ui.graphics.drawscope.Stroke(r * 1.6f, cap = StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
    }
}
