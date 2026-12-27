package io.github.zyvrae.aicam.screen.finder

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.zyvrae.aicam.control.Chip
import io.github.zyvrae.aicam.control.RoundButton
import io.github.zyvrae.aicam.design.Glyph
import io.github.zyvrae.aicam.design.Icon
import io.github.zyvrae.aicam.design.Ink
import io.github.zyvrae.aicam.design.Squircle
import io.github.zyvrae.aicam.design.Type
import io.github.zyvrae.aicam.design.Words

/** Where the user says or types what they want. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WishPanel(state: FinderState) = Column(
    Modifier.fillMaxWidth().background(Color(0xF0000000), Squircle(28.dp)).padding(14.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally,
) {
    val step = state.talk ?: return@Column
    val words: @Composable (String, Color) -> Unit = { t, c ->
        Words(t, Type.Body, Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).semantics { liveRegion = LiveRegionMode.Polite }, c)
    }
    when (step) {
        Talk.Telling -> {
            words("Your phone's speech service turns your voice into words. Your voice may go to its provider. AI Cam never gets it.", Ink.White)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("Type instead", false, state::type)
                Chip("Use my voice", true, state::agreeVoice)
            }
        }
        is Talk.Listening -> {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Glyph(Icon.Mic, color = Ink.Ember, size = 20.dp)
                Words("Listening", Type.Label)
            }
            words(step.words.ifEmpty { "Say what you want, or \"timer five\"" }, if (step.words.isEmpty()) Ink.Muted else Ink.White)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("Cancel", false, state::closeTalk)
                Chip("Stop", true, state::stopTalk)
            }
        }
        is Talk.Editing -> {
            step.note?.let { Words(it, Type.Body, color = Ink.Muted) }
            val focus = remember { FocusRequester() }
            // Typing starts at once only where nothing was said.
            LaunchedEffect(Unit) { if (step.text.isEmpty()) runCatching { focus.requestFocus() } }
            BasicTextField(
                step.text, state::edit,
                Modifier.weight(1f, fill = false).fillMaxWidth().heightIn(min = 48.dp).background(Ink.Surface, Squircle(18.dp)).padding(horizontal = 16.dp, vertical = 13.dp).focusRequester(focus).semantics { contentDescription = "What you want" },
                textStyle = Type.Body.copy(textAlign = TextAlign.Start), cursorBrush = SolidColor(Ink.Lime), maxLines = 3,
                keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { state.useWish() }),
                decorationBox = { field -> if (step.text.isEmpty()) Words("My mum in front of the temple, warm", Type.Body, color = Ink.Muted, align = TextAlign.Start); field() },
            )
            Words("Goes along with your next scan, as text.", Type.Body, color = Ink.Muted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("Cancel", false, state::closeTalk)
                if (state.canHear) Chip("Say it", false, state::talkNow)
                Chip("Use it", true, state::useWish)
            }
        }
    }
}

/** What was asked for, until it is cleared. */
@Composable
internal fun WishChip(text: String, clear: String, onOpen: () -> Unit, onClear: () -> Unit, modifier: Modifier = Modifier) =
    Row(modifier.background(Color(0xCC000000), Squircle(24.dp)), verticalAlignment = Alignment.CenterVertically) {
        io.github.zyvrae.aicam.control.Press("Change: $text", onOpen, Modifier.weight(1f, fill = false)) {
            Words(text, Type.Button, Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp), maxLines = 2, align = TextAlign.Start)
        }
        RoundButton(Icon.Close, clear, onClear, fill = Color.Transparent)
    }
