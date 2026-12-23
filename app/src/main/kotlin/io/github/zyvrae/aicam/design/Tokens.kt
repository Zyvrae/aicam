package io.github.zyvrae.aicam.design

import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import io.github.zyvrae.aicam.R

/** Each colour has one job. See DESIGN.md. */
object Ink {
    val Black = Color(0xFF000000)
    val Surface = Color(0xFF141416)
    val White = Color(0xFFFFFFFF)
    val Muted = Color(0xFF9A9AA2)
    val Lime = Color(0xFFE3EE4A)
    val Orchid = Color(0xFFD85A9E)
    val IndigoRim = Color(0xFF8F8CE0)
    val Ember = Color(0xFFF0532D)
    /** Dark edge under anything drawn on the live view. */
    val Edge = Color(0xB3000000)
}

@OptIn(ExperimentalTextApi::class)
private fun urbanist(weight: Int) =
    Font(R.font.urbanist, FontWeight(weight), variationSettings = FontVariation.Settings(FontVariation.weight(weight)))

val Urbanist = FontFamily(urbanist(500), urbanist(600), urbanist(700))

object Type {
    val Headline = style(24, 600, 29)
    val Label = style(16, 600, 20)
    val Selected = style(17, 700, 20)
    val Body = style(15, 500, 20)
    val Button = style(14, 600, 17)

    private fun style(size: Int, weight: Int, line: Int) = TextStyle(
        color = Ink.White, fontFamily = Urbanist, fontWeight = FontWeight(weight), fontSize = size.sp, lineHeight = line.sp,
    )
}

@Composable
fun Words(
    text: String, style: TextStyle, modifier: Modifier = Modifier,
    color: Color = Ink.White, align: TextAlign = TextAlign.Center, maxLines: Int = Int.MAX_VALUE,
) = BasicText(text, modifier, style.merge(color = color, textAlign = align), maxLines = maxLines, overflow = TextOverflow.Ellipsis)
