package io.github.zyvrae.aicam.coach

import kotlin.math.max

/** Past this much enlarging a photo looks soft. In little light the grain is enlarged too. */
const val MostDigital = 1.5f
const val MostDigitalDim = 1.2f

/**
 * The zoom that may be set by itself when [want] is asked for. A longer real [lenses] loses nothing; enlarging what
 * a lens sees does. Counted as the camera counts zoom. The user's own zoom is not limited by this.
 */
fun allowedZoom(want: Float, lenses: List<Float>, dim: Boolean, most: Float = Float.MAX_VALUE): Float {
    val lens = lenses.filter { it <= want * 1.001f }.maxOrNull() ?: return want
    // Long lenses gather little light, and many phones quietly enlarge the main lens instead in the dark.
    val real = if (dim) max(lenses.filter { it <= 1f }.maxOrNull() ?: 1f, minOf(lens, 1f)) else lens
    return minOf(want, real * if (dim) MostDigitalDim else MostDigital, most)
}
