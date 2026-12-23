package io.github.zyvrae.aicam.screen.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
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
import io.github.zyvrae.aicam.engine.KeptOriginals
import io.github.zyvrae.aicam.engine.OtherServices
import io.github.zyvrae.aicam.engine.ScansADay
import io.github.zyvrae.aicam.screen.finder.FinderState

@Composable
fun SettingsScreen(state: FinderState) {
    var asking by remember { mutableStateOf(false) }
    BackHandler { if (asking) asking = false else state.settings = false }
    Column(
        Modifier.fillMaxSize().background(Ink.Black).pointerInput(Unit) { detectTapGestures { } }
            .windowInsetsPadding(WindowInsets.safeDrawing).padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            RoundButton(Icon.Back, "Back to the camera", { state.settings = false })
            Words("Settings", Type.Label, Modifier.weight(1f).padding(end = 48.dp))
        }
        Column(Modifier.widthIn(max = 560.dp).verticalScroll(rememberScrollState()).padding(top = 12.dp, bottom = 16.dp), Arrangement.spacedBy(10.dp)) {
            Block {
                Switch("Private AI only", state.privateOnly && !asking) { if (it) { asking = false; state.choosePrivateOnly(true) } else asking = true }
                Small("Only uses AI services that don't train on your pictures. Turn off for more scans.")
                Small("Pictures with people always go to private services only.")
                if (asking) Column(Modifier.padding(top = 14.dp).semantics { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(12.dp)) {
                    val names = OtherServices.joinToString(" and ")
                    Words("Also use $names? ${if (OtherServices.size == 1) "It" else "They"} may learn from pictures you scan.", Type.Body, align = TextAlign.Start)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Chip("Keep private", true, { asking = false })
                        Chip("Allow", false, { asking = false; state.choosePrivateOnly(false) })
                    }
                }
            }
            Block {
                val left = state.scansLeft
                Words(
                    when (left) { null -> "About $ScansADay scans left today"; 0 -> "No scans left today"; 1 -> "About 1 scan left today"; else -> "About $left scans left today" },
                    Type.Selected, align = TextAlign.Start,
                )
                Small("Only \"Find the shot\" uses scans. Framing people and the auto shutter work without internet.")
            }
            Block {
                Words("Save photos", Type.Selected, align = TextAlign.Start)
                Row(Modifier.padding(top = 10.dp), Arrangement.spacedBy(8.dp)) {
                    Chip("Ask me", !state.saveAll, { state.chooseSaveAll(false) })
                    Chip("Automatically", state.saveAll, { state.chooseSaveAll(true) })
                }
                Small(if (state.saveAll) "Every photo goes straight to your phone's gallery." else "Photos wait in the app until you save or delete them. Only you can see them there.")
            }
            Block {
                Words("Photos", Type.Selected, align = TextAlign.Start)
                Small("Saved in your phone's gallery, in the AI Cam album. The app also keeps the untouched originals of your newest $KeptOriginals saved photos, so you can change them later.")
                Small("Faces are found on this phone, and only to frame and focus. AI Cam never works out who someone is, and keeps no list of faces.")
            }
        }
    }
}

@Composable
private fun Block(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().background(Ink.Surface.copy(alpha = .6f), Squircle(24.dp)).padding(horizontal = 18.dp, vertical = 14.dp), content = content)

@Composable
private fun Small(text: String) = Words(text, Type.Body, Modifier.padding(top = 6.dp), Ink.Muted, TextAlign.Start)

@Composable
private fun Switch(name: String, on: Boolean, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = onChange).padding(vertical = 10.dp),
    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
) {
    Words(name, Type.Selected, Modifier.weight(1f), align = TextAlign.Start)
    Canvas(Modifier.size(52.dp, 30.dp)) {
        drawRoundRect(if (on) Ink.Orchid else Ink.Muted.copy(alpha = .35f), cornerRadius = CornerRadius(size.height / 2))
        drawCircle(Ink.White, 11.dp.toPx(), Offset(if (on) size.width - size.height / 2 else size.height / 2, center.y))
    }
}
