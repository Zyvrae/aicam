package io.github.zyvrae.aicam.engine

import androidx.compose.ui.graphics.ColorMatrix
import io.github.zyvrae.aicam.coach.CoachTarget

/** What this phone can do. Anything missing here is not shown. */
data class DeviceCapabilities(val name: String, val lenses: List<Float>, val maxZoom: Float) {
    companion object {
        val Budget = DeviceCapabilities("Budget phone, one lens", listOf(1f), 8f)
        val ThreeLenses = DeviceCapabilities("Three lenses", listOf(.6f, 1f, 2f), 10f)
        val Everything = DeviceCapabilities("Everything", listOf(.6f, 1f, 2f, 5f), 10f)
        val Profiles = listOf(Budget, ThreeLenses, Everything)
    }
}

/** Finds the photo in the scene. The real AI plugs in here. */
fun interface CoachEngine { suspend fun find(): CoachTarget }

interface LookEngine {
    val names: List<String>
    /** Null for no look. */
    fun preview(name: String?): ColorMatrix?
}
