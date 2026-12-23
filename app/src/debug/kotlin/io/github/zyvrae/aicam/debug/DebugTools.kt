package io.github.zyvrae.aicam.debug

import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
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
import io.github.zyvrae.aicam.engine.fake.SampleScene
import io.github.zyvrae.aicam.screen.finder.FinderState
import io.github.zyvrae.aicam.screen.finder.Preset
import kotlinx.coroutines.launch

const val HasDebugTools = true

private const val NotWired =
    "Live camera, real photos, saving and sound. The coach is scripted: it always finds the same subject in each sample scene. " +
        "The sound level while recording is made up. Flash does nothing yet. Looks are rough colour changes, not the final grades. " +
        "Tapping the last photo does nothing until the photo view exists."

/** Debug builds only: jump to a state, switch the phone profile, and look at every component. */
@Composable
fun DebugTools(finder: FinderState, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val haptics = LocalHaptics.current
    var count by remember { mutableIntStateOf(3) }
    Column(
        Modifier.fillMaxSize().background(Ink.Black).windowInsetsPadding(WindowInsets.safeDrawing)
            .verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            RoundButton(Icon.Back, "Back", onClose)
            Words("Preview build", Type.Headline, Modifier.weight(1f).padding(end = 48.dp))
        }
        Section("Not wired yet") { Words(NotWired, Type.Body, color = Ink.Muted, align = TextAlign.Start) }
        Section("Show a state") { Choices(Preset.entries, { it.name }, { false }) { scope.launch { finder.show(it); onClose() } } }
        Section("Sample scene") { Choices(SampleScene.entries, { it.title }, { it == finder.scene }) { finder.use(it) } }
        Section("Phone") { Choices(DeviceCapabilities.Profiles, { it.name }, { it == finder.capabilities }) { finder.use(it) } }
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
            @OptIn(ExperimentalLayoutApi::class)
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
            Press(name(item), { pick(item) }) {
                Words(
                    name(item), Type.Button,
                    Modifier.background(if (on(item)) Ink.White else Ink.Surface, CircleShape).padding(horizontal = 16.dp, vertical = 15.dp),
                    if (on(item)) Ink.Black else Ink.White,
                )
            }
        }
    }
