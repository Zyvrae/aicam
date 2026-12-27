package io.github.zyvrae.aicam.design

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.random.Random

/** Rim, hue-shifted turn and near-black core of a glowing card. */
enum class Glow(
    internal val rim: Int, internal val turn: Int, internal val core: Int,
    /** How far the light reaches in, and how bright the rim is. The loud colours get less of both: they sit beside a photo. */
    internal val reach: Float = .33f, internal val strength: Float = 1f,
) {
    Graphite(0x4E4E54, 0x242428, 0x09090A),
    Orchid(0xD85A9E, 0x682270, 0x140511, .28f, .82f),
    Indigo(0x8F8CE0, 0x3A3FB8, 0x070818, .3f, .85f),
    Ember(0xF0532D, 0x802214, 0x160604, .27f, .8f),
    Sand(0xE9C48A, 0x7A4E28, 0x120C07),
}

/** Half a pixel per dp is enough: the glow has no hard edges, the clip supplies them. */
private const val Scale = 0.5f
private val cache = object : LinkedHashMap<Triple<Glow, Int, Int>, ImageBitmap>(16, 0.75f, true) {
    override fun removeEldestEntry(eldest: Map.Entry<Triple<Glow, Int, Int>, ImageBitmap>) = size > 12
}

/** Strongest at the rim, near-black in the middle, deeper at the top than the foot. [w] and [h] are dp. */
internal fun glowBitmap(glow: Glow, w: Int, h: Int): ImageBitmap = cache.getOrPut(Triple(glow, w, h)) {
    val pw = (w * Scale).roundToInt().coerceAtLeast(2)
    val ph = (h * Scale).roundToInt().coerceAtLeast(2)
    val radius = min(min(h, w) * .42f, 96f)
    val noise = Random(7)
    val pixels = IntArray(pw * ph)
    for (j in 0 until ph) {
        val y = (j + .5f) / Scale
        val v = y / h
        val depth = (1.05f - .6f * v * v * (3 - 2 * v)) * min(h, 190) * glow.reach
        val qy = abs(y - h / 2f) - h / 2f + radius
        for (i in 0 until pw) {
            val qx = abs((i + .5f) / Scale - w / 2f) - w / 2f + radius
            val corner = (max(qx, 0f).pow(SquircleN) + max(qy, 0f).pow(SquircleN)).pow(1 / SquircleN)
            val inward = radius - corner - min(max(qx, qy), 0f)
            val e = 1 - (1 - (inward / depth).coerceIn(0f, 1f)).pow(1.7f)
            val toRim = (1 - e).pow(1.5f) * glow.strength
            val toTurn = (1 - e) * e * 1.5f
            val n = noise.nextFloat() - .5f
            fun channel(shift: Int): Int {
                val c = glow.core shr shift and 255
                val r = glow.rim shr shift and 255
                val t = glow.turn shr shift and 255
                return (c + (r - c) * toRim + (t - c) * toTurn + n).roundToInt().coerceIn(0, 255) shl shift
            }
            pixels[j * pw + i] = (255 shl 24) or channel(16) or channel(8) or channel(0)
        }
    }
    Bitmap.createBitmap(pixels, pw, ph, Bitmap.Config.ARGB_8888).asImageBitmap()
}

/** A squircle card lit from its edge. [clear] below 1 lets the picture behind it through. Changing [glow] is one 240 ms cross-fade, drawn without recomposing. */
@Composable
fun GlowCard(glow: Glow, modifier: Modifier = Modifier, corner: Dp = 34.dp, clear: Float = 1f, content: @Composable BoxScope.() -> Unit) {
    var from by remember { mutableStateOf(glow) }
    var to by remember { mutableStateOf(glow) }
    val fade = remember { Animatable(1f) }
    LaunchedEffect(glow) {
        if (glow != to) {
            from = to
            fade.snapTo(0f)
            to = glow
            fade.animateTo(1f, tween(240))
        }
    }
    Box(
        modifier.clip(Squircle(corner)).drawWithCache {
            val w = size.width.toDp().value.roundToInt()
            val h = size.height.toDp().value.roundToInt()
            val below = glowBitmap(from, w, h)
            val above = glowBitmap(to, w, h)
            val dst = IntSize(size.width.roundToInt(), size.height.roundToInt())
            onDrawBehind {
                if (fade.value < 1f) drawImage(below, dstSize = dst, alpha = clear)
                drawImage(above, dstSize = dst, alpha = fade.value * clear)
            }
        },
        content = content,
    )
}
