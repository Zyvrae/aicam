package io.github.zyvrae.aicam.screen.finder

import io.github.zyvrae.aicam.control.RingSpec
import io.github.zyvrae.aicam.control.RingState
import io.github.zyvrae.aicam.design.Icon
import io.github.zyvrae.aicam.engine.Manual
import io.github.zyvrae.aicam.engine.ManualControls
import io.github.zyvrae.aicam.engine.WhiteBalance
import java.util.Locale
import kotlin.math.roundToInt

enum class Dial(val title: String) { Iso("ISO"), Speed("Speed"), Focus("Focus"), White("White balance"), Exposure("EV") }

private val Isos = listOf(50, 64, 80, 100, 125, 160, 200, 250, 320, 400, 500, 640, 800, 1000, 1250, 1600, 2000, 2500, 3200, 4000, 5000, 6400)
/** As fractions of a second. Slower than 1/4 would freeze the live picture. */
private val Speeds = listOf(4, 6, 8, 10, 15, 20, 30, 40, 60, 80, 125, 160, 250, 320, 500, 640, 1000, 1250, 2000, 2500, 4000, 8000)

/** One ring per manual control the camera really has. */
class ProDials(private val can: ManualControls) {
    private val isos = can.iso?.let { r -> Isos.filter { it in r } }.orEmpty()
    private val speeds = can.shutterNs?.let { r -> Speeds.filter { 1_000_000_000L / it in r } }.orEmpty()
    /** Dioptres, far to near. */
    private val focuses = can.nearestFocus?.let { near -> List(21) { it / 20f * near } }.orEmpty()
    private val whites = if (can.whiteBalance) WhiteBalance.entries.drop(1) else emptyList()

    val rings: Map<Dial, RingState> = buildMap {
        if (isos.size > 1) put(Dial.Iso, RingState(RingSpec.choices("ISO", "", isos.map { "$it" }, 6)))
        if (speeds.size > 1) put(Dial.Speed, RingState(RingSpec.choices("Speed", "s", speeds.map { "1/$it" }, 6)))
        if (focuses.isNotEmpty()) put(Dial.Focus, RingState(RingSpec.choices("Focus", "m", focuses.map(::metres), 5)))
        if (whites.isNotEmpty()) put(Dial.White, RingState(RingSpec.choices("White balance", "", whites.map { it.title }, 1, listOf(Icon.Auto, Icon.Lamp, Icon.Tube, Icon.Sun, Icon.Cloud, Icon.Shade))))
        if (can.exposureSteps > 0) put(Dial.Exposure, RingState(RingSpec.exposure(can.exposureSteps, can.exposureStep)))
    }

    private fun metres(d: Float) = when {
        d < .05f -> "Far"
        1 / d >= 10 -> "${(1 / d).roundToInt()}"
        1 / d >= 1 -> "%.1f".format(Locale.ROOT, 1 / d)
        else -> "%.2f".format(Locale.ROOT, 1 / d)
    }

    private fun <T> pick(dial: Dial, from: List<T>): T? = rings[dial]?.detent?.let { from.getOrNull(it - 1) }

    val manual: Manual get() = Manual(
        iso = pick(Dial.Iso, isos), shutterNs = pick(Dial.Speed, speeds)?.let { 1_000_000_000L / it },
        focus = pick(Dial.Focus, focuses), whiteBalance = pick(Dial.White, whites) ?: WhiteBalance.Auto,
    )

    /** With ISO or speed set by hand the camera ignores exposure steps, so that ring is not offered. */
    val offered: List<Dial> get() = rings.keys.filter { it != Dial.Exposure || !manual.exposure }
    val exposureStep: Int get() = if (manual.exposure) 0 else rings[Dial.Exposure]?.detent ?: 0
}
