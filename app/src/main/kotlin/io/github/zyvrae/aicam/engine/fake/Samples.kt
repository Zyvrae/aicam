package io.github.zyvrae.aicam.engine.fake

import androidx.annotation.DrawableRes
import androidx.compose.ui.graphics.ColorMatrix
import io.github.zyvrae.aicam.R
import io.github.zyvrae.aicam.coach.CoachTarget
import io.github.zyvrae.aicam.engine.CoachEngine
import io.github.zyvrae.aicam.engine.LookEngine
import kotlinx.coroutines.delay

/** Our own drawings (design/scenes). A scene is 660 x 880 units; at 1x the finder shows the middle 396 x 528. */
enum class SampleScene(@DrawableRes val image: Int, val title: String, val target: CoachTarget) {
    Dusk(R.drawable.scene_dusk, "Pink and orange", CoachTarget(416f, 408f, 212f, "Lighthouse", "Soft light, hold here")),
    Snow(R.drawable.scene_snow, "Bright", CoachTarget(286f, 512f, 212f, "Red cabin", "Hold the horizon level")),
    Night(R.drawable.scene_night, "Dark", CoachTarget(384f, 500f, 212f, "Tea stall", "Very dark, keep still")),
    Market(R.drawable.scene_market, "Busy", CoachTarget(404f, 402f, 212f, "Apples on the scale", "Strong colours, hold here")),
}

const val SceneWidth = 660f
const val SceneHeight = 880f

class ScriptedCoach(private val scene: () -> SampleScene) : CoachEngine {
    override suspend fun find(): CoachTarget { delay(2200); return scene().target }
}

/** Rough colour matrices, so a Look visibly does something. Not the final grades. */
object SampleLooks : LookEngine {
    private class Grade(val saturation: Float, val contrast: Float, val warmth: Float, val lift: Float = 0f)

    private val grades = linkedMapOf(
        "Chalk" to Grade(.72f, .9f, .02f, 14f), "Monsoon" to Grade(.7f, 1.02f, -.09f),
        "Kulfi" to Grade(.9f, .92f, .07f, 12f), "Brass" to Grade(.95f, 1.08f, .13f),
        "Night bus" to Grade(1.05f, 1.15f, -.12f), "Pepper" to Grade(0f, 1.2f, 0f),
        "Tarmac" to Grade(.45f, 1.12f, -.03f), "Verandah" to Grade(1.05f, 1f, .1f, 5f),
        "Neon" to Grade(1.4f, 1.1f, -.04f), "Slate" to Grade(0f, .95f, -.05f, 8f),
    )
    override val names = grades.keys.toList()

    override fun preview(name: String?): ColorMatrix? = grades[name]?.let { g ->
        val m = ColorMatrix().apply { setToSaturation(g.saturation) }
        val offset = 128 * (1 - g.contrast) + g.lift
        listOf(g.contrast * (1 + g.warmth), g.contrast, g.contrast * (1 - g.warmth)).forEachIndexed { row, gain ->
            for (c in 0..2) m[row, c] *= gain
            m[row, 4] = offset
        }
        m
    }
}
