package io.github.zyvrae.aicam.screen.settings

import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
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
import io.github.zyvrae.aicam.engine.ScansADay
import io.github.zyvrae.aicam.screen.finder.FinderState
import io.github.zyvrae.aicam.screen.gallery.PhotoShape

@Composable
fun SettingsScreen(state: FinderState) {
    BackHandler { state.settings = false }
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
                Words("Private AI only", Type.Selected, align = TextAlign.Start)
                Small("Scans go only to AI services that don't train on your pictures.")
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
                androidx.compose.foundation.layout.FlowRow(Modifier.padding(top = 10.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
                    Chip("Ask me", !state.saveAll, { state.chooseSaveAll(false) })
                    Chip("Automatically", state.saveAll, { state.chooseSaveAll(true) })
                }
                Small(if (state.saveAll) "Every photo goes straight to your phone's gallery." else "Photos wait in the app until you save or delete them. Only you can see them there.")
            }
            Block {
                Words("Clean", Type.Selected, align = TextAlign.Start)
                Row(Modifier.padding(top = 10.dp), Arrangement.spacedBy(8.dp)) {
                    Chip("Strong", !state.natural, { state.chooseNatural(false) })
                    Chip("Natural", state.natural, { state.chooseNatural(true) })
                }
                Small(if (state.natural) "Grain is cleaned lightly in every light. A little of it stays, and so do the finest threads." else "In little light, grain is cleaned away. In good light the photo is only cleaned lightly.")
            }
            Block {
                Words("Auto Look", Type.Selected, align = TextAlign.Start)
                Row(Modifier.padding(top = 10.dp), Arrangement.spacedBy(8.dp)) {
                    Chip("Off", !state.autoLook, { state.chooseAutoLook(false) })
                    Chip("On", state.autoLook, { state.chooseAutoLook(true) })
                }
                Small(if (state.autoLook) "New photos get a gentle Look that suits them, at low strength. You can take it off." else "New photos keep their natural colours. Looks are only suggested.")
            }
            Block {
                Words("Photo shape", Type.Selected, align = TextAlign.Start)
                val sample = state.sampleOfShape
                if (sample == null) Small("Take a photo first, then come back.") else PhotoShape(state, sample, Modifier.padding(top = 6.dp))
            }
            Block {
                Words("Photos", Type.Selected, align = TextAlign.Start)
                Small("Saved in your phone's gallery, in the AI Cam album. The app also keeps the untouched originals of your newest $KeptOriginals saved photos, so you can change them later.")
                Small("Faces are found on this phone, and only to frame and focus. AI Cam never works out who someone is, and keeps no list of faces.")
            }
            Block {
                Words("Phone report", Type.Selected, align = TextAlign.Start)
                Small("What this phone's camera can do and the last error, as text you can send to a friend who can help. No photos and nothing about you.")
                val context = LocalContext.current
                var copied by remember { mutableStateOf(false) }
                Chip(if (copied) "Copied" else "Copy phone report", copied, {
                    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("AI Cam phone report", state.report(context)))
                    copied = true
                }, Modifier.padding(top = 10.dp).semantics { liveRegion = LiveRegionMode.Polite })
            }
        }
    }
}

@Composable
private fun Block(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().background(Ink.Surface.copy(alpha = .6f), Squircle(24.dp)).padding(horizontal = 18.dp, vertical = 14.dp), content = content)

@Composable
private fun Small(text: String) = Words(text, Type.Body, Modifier.padding(top = 6.dp), Ink.Muted, TextAlign.Start)
