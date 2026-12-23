package io.github.zyvrae.aicam.debug

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.zyvrae.aicam.control.Chip
import io.github.zyvrae.aicam.control.Press
import io.github.zyvrae.aicam.control.Ring
import io.github.zyvrae.aicam.control.RingSpec
import io.github.zyvrae.aicam.control.RingState
import io.github.zyvrae.aicam.control.RoundButton
import io.github.zyvrae.aicam.control.Shutter
import io.github.zyvrae.aicam.control.ShutterLook
import io.github.zyvrae.aicam.design.DotNumber
import io.github.zyvrae.aicam.design.Feel
import io.github.zyvrae.aicam.design.Glow
import io.github.zyvrae.aicam.design.GlowCard
import io.github.zyvrae.aicam.design.Glyph
import io.github.zyvrae.aicam.design.Icon
import io.github.zyvrae.aicam.design.Ink
import io.github.zyvrae.aicam.design.LocalHaptics
import io.github.zyvrae.aicam.design.Type
import io.github.zyvrae.aicam.design.Words
import io.github.zyvrae.aicam.engine.DeviceCapabilities
import io.github.zyvrae.aicam.engine.fake.CoachScript
import io.github.zyvrae.aicam.engine.fake.SampleScene
import io.github.zyvrae.aicam.screen.finder.FinderState
import io.github.zyvrae.aicam.screen.finder.Preset
import kotlinx.coroutines.launch

const val HasDebugTools = true

private const val NotWired =
    "Video and sound: nothing is recorded, and the sound level is made up. Flash for photos, blur in Portrait and long exposure in Night. " +
        "The AI also suggests a Look and light changes. They are not used yet: real Looks come next, and those on sample scenes are rough. " +
        "QR codes are not read. The gallery and editor come at checkpoint 4."

/** Debug builds only: jump to a state, switch the phone profile, and look at every component. */
@Composable
@OptIn(ExperimentalLayoutApi::class)
fun DebugTools(finder: FinderState, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val haptics = LocalHaptics.current
    var count by remember { mutableIntStateOf(3) }
    Column(
        Modifier.fillMaxSize().background(Ink.Black).pointerInput(Unit) { detectTapGestures { } }.windowInsetsPadding(WindowInsets.safeDrawing)
            .verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            RoundButton(Icon.Back, "Back", onClose)
            Words("Preview build", Type.Headline, Modifier.weight(1f).padding(end = 48.dp))
        }
        Section("Not wired yet") { Words(NotWired, Type.Body, color = Ink.Muted, align = TextAlign.Start) }
        Section("Speed") {
            val context = LocalContext.current
            Chip("Show frame rate and dropped frames", finder.overlay, { finder.overlay = !finder.overlay })
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("Count from zero", false, { ScreenFrames.reset(finder); onClose() })
                Chip("Copy report", false, {
                    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("AI Cam report", fullReport(finder, context)))
                })
            }
        }
        Section("Last scan") { Words(scanReport(finder), Type.Body, color = Ink.Muted, align = TextAlign.Start) }
        Section("Coach answers") {
            Choices((if (finder.hasCoach) listOf(null) else emptyList()) + CoachScript.entries, { it?.title ?: "The real AI" }, { if (finder.scripting) it == finder.scripted.script else it == null }) {
                finder.scripting = it != null
                if (it != null) finder.scripted.script = it
            }
        }
        val t = finder.tuning
        Section("Merge distance, dp") { Choices(listOf(10f, 16f, 24f, 32f), { "${it.toInt()}" }, { it == t.mergeAt }) { finder.tuning = t.copy(mergeAt = it, apartAt = maxOf(t.apartAt, it + 16)) } }
        Section("Hold together, milliseconds") { Choices(listOf(0L, 200L, 350L, 500L, 800L), { "$it" }, { it == t.holdMs }) { finder.tuning = t.copy(holdMs = it) } }
        Section("Drift before they part, dp") { Choices(listOf(28f, 40f, 56f, 72f).filter { it >= t.mergeAt + 12 }, { "${it.toInt()}" }, { it == t.apartAt }) { finder.tuning = t.copy(apartAt = it) } }
        Section("QR chip") { Chip("Show a sample link", finder.qr != null, { finder.qr = if (finder.qr == null) "https://example.com/menu" else null }) }
        Section("Show a state") { Choices(Preset.entries, { it.name.replace(Regex("(?<=.)[A-Z]")) { c -> " " + c.value.lowercase() } }, { false }) { scope.launch { finder.show(it); onClose() } } }
        Section("Sample scene") { Choices(SampleScene.entries, { it.title }, { it == finder.scene }) { finder.use(it) } }
        Section("Phone") { Choices(listOf(null) + DeviceCapabilities.Profiles, { it?.name ?: "This phone" }, { it == finder.profile }) { finder.use(it) } }
        Section("Feel") { Choices(Feel.entries, { it.name }, { false }) { haptics.play(it) } }
        Section("Ring") {
            val zoom = remember { RingState(RingSpec.zoom(listOf(.6f, 1f, 2f, 5f), 10f)) }
            val exposure = remember { RingState(RingSpec.exposure()) }
            listOf(zoom, exposure).forEach { ring ->
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    DotNumber(ring.text, "${ring.text} ${ring.spec.unit}", instant = { ring.moving })
                    Ring(ring, Modifier.padding(top = 6.dp))
                }
            }
        }
        Section("Dot numbers") {
            Press("Count", { count = if (count == 9) 0 else count + 1 }, Modifier.fillMaxWidth()) { DotNumber("$count", "$count", pitch = 14.dp) }
            DotNumber("0123456789", "All digits", Modifier.align(Alignment.CenterHorizontally), pitch = 5.dp)
            DotNumber("+1.5 -2 1/250s x:".replace(" ", ""), "All signs", Modifier.align(Alignment.CenterHorizontally), pitch = 4.dp)
        }
        Section("Shutter") {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { ShutterLook.entries.forEach { Shutter(it, {}, size = 76.dp) } }
        }
        Section("Cards") {
            Glow.entries.forEach { GlowCard(it, Modifier.fillMaxWidth().height(132.dp)) { Words(it.name, Type.Headline, Modifier.align(Alignment.Center)) } }
        }
        Section("Icons") {
            FlowRow { Icon.entries.forEach { Box(Modifier.size(56.dp), Alignment.Center) { Glyph(it) } } }
        }
        Box(Modifier.height(24.dp))
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        Words(title, Type.Selected, Modifier.padding(top = 12.dp))
        content()
    }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> Choices(items: List<T>, name: (T) -> String, on: (T) -> Boolean, pick: (T) -> Unit) =
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEach { item ->
            Chip(name(item), on(item), { pick(item) })
        }
    }
