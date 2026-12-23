package io.github.zyvrae.aicam.engine

import kotlin.math.abs
import kotlin.math.roundToInt

/** Manual controls one camera offers. Null means the phone does not have it. */
data class ManualControls(
    /** Steps either side of zero, and stops per step. */
    val exposureSteps: Int = 0, val exposureStep: Float = 1 / 3f,
    val iso: IntRange? = null, val shutterNs: LongRange? = null,
    /** Nearest focus in dioptres (1 / metres). */
    val nearestFocus: Float? = null, val whiteBalance: Boolean = false,
) {
    val any get() = iso != null || shutterNs != null || nearestFocus != null || whiteBalance
}

/** What the camera in use can do. Anything missing here is not shown. */
data class DeviceCapabilities(
    val name: String,
    /** Zoom ratio of every real lens that zoom can reach. Always holds 1. */
    val lenses: List<Float>, val minZoom: Float, val maxZoom: Float,
    val hasFront: Boolean = true, val hasBack: Boolean = true, val hasFlash: Boolean = true,
    val portrait: Boolean = false, val night: Boolean = false,
    /** The live picture itself can be brightened in the dark. */
    val nightBoost: Boolean = false,
    val manual: ManualControls = ManualControls(exposureSteps = 6),
    val frameRates: List<Int> = listOf(30), val steadyVideo: Boolean = false, val gyroscope: Boolean = true,
    /** The lens itself moves against shaking, for photos. Never where the phone does not say so. */
    val steadyPhoto: Boolean = false,
    /** The first real lens longer than the main one. */
    val longLens: LongLens? = null,
) {
    /** Printed on the ring. A phone with one lens still gets a 2x mark. */
    val zoomMarks: List<Float> get() = if (lenses.size == 1 && maxZoom >= 2f) lenses + 2f else lenses

    companion object {
        private val full = ManualControls(9, 1 / 3f, 50..6400, 125_000L..250_000_000L, 10f, true)
        val Budget = DeviceCapabilities("Budget phone, one lens", listOf(1f), 1f, 8f, gyroscope = false)
        val ThreeLenses = DeviceCapabilities("Three lenses", listOf(.6f, 1f, 2f), .6f, 10f, night = true, manual = full, frameRates = listOf(30, 60))
        val Everything = DeviceCapabilities(
            "Everything", listOf(.6f, 1f, 2f, 5f), .6f, 10f, portrait = true, night = true, manual = full, frameRates = listOf(30, 60), steadyVideo = true, steadyPhoto = true,
        )
        val Profiles = listOf(Budget, ThreeLenses, Everything)
    }
}

/**
 * The real lenses behind one zoom range. A wide lens shows up as zoom below 1. A longer lens counts only if its
 * angle of view is clearly narrower than the main one's, which leaves out macro and depth cameras.
 * [angles] are the other lenses' focal lengths as a multiple of the main lens, corrected for sensor size.
 */
fun detectLenses(minZoom: Float, maxZoom: Float, angles: List<Float>): List<Float> {
    val wide = if (minZoom < .92f) listOf((minZoom * 10).roundToInt() / 10f) else emptyList()
    val long = angles.filter { it in 1.7f..maxZoom }.map { if (it < 2.4f) 2f else it.roundToInt().toFloat() }.distinct().sorted()
    return wide + 1f + long.filterIndexed { i, z -> long.take(i).none { abs(it - z) < .5f } }
}
