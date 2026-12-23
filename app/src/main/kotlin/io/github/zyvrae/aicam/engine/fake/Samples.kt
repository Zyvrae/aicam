package io.github.zyvrae.aicam.engine.fake

import androidx.annotation.DrawableRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ColorMatrix
import io.github.zyvrae.aicam.R
import io.github.zyvrae.aicam.coach.CoachResult
import io.github.zyvrae.aicam.coach.CoachTarget
import io.github.zyvrae.aicam.engine.CoachEngine
import io.github.zyvrae.aicam.engine.CoachFrame
import io.github.zyvrae.aicam.engine.LookEngine
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay

/** Our own drawings (design/scenes). A scene is 660 x 880 units; at 1x the finder shows the middle 396 x 528. */
enum class SampleScene(@DrawableRes val image: Int, val title: String, private val spot: Offset, private val subject: String, private val tip: String) {
    Dusk(R.drawable.scene_dusk, "Pink and orange", Offset(416f, 408f), "Lighthouse", "Soft light, hold here"),
    Snow(R.drawable.scene_snow, "Bright", Offset(286f, 512f), "Red cabin", "Hold the horizon level"),
    Night(R.drawable.scene_night, "Dark", Offset(384f, 500f), "Tea stall", "Very dark, keep still"),
    Market(R.drawable.scene_market, "Busy", Offset(404f, 402f), "Apples on the scale", "Strong colours, hold here"),
    ;

    /** What a coach would say about this scene, when [view] is the part of it on screen. */
    fun ideas(view: Rect) = listOf(
        CoachTarget((spot.x - view.left) / view.width, (spot.y - view.top) / view.height, 1.87f, subject, tip),
        CoachTarget(.44f, .54f, 1.4f, "The whole scene", "Wait for a quiet moment"),
    )
}

const val SceneWidth = 660f
const val SceneHeight = 880f

/** Every answer the coach can give, for the debug tools and tests. */
enum class CoachScript(val title: String, internal val answer: CoachResult?) {
    Found("Finds a shot", null), NothingFound("Nothing found", CoachResult.NothingFound("Turn towards the window")), Offline("Offline", CoachResult.Offline),
    LimitReached("Limit reached", CoachResult.LimitReached("tomorrow at 9:00")), Failed("Fails", CoachResult.Failed),
    TimedOut("Too slow", CoachResult.TimedOut), SlowDown("Too many scans", CoachResult.SlowDown), SwitchedOff("Switched off", CoachResult.SwitchedOff),
    AlreadyGood("Already good", CoachResult.Found(listOf(CoachTarget(.5f, .5f, 1f, null, null, good = true)))),
    NoAnswer("Never answers", null),
}

/** Pretends to think, then follows [script]. Over the live camera it knows nothing about the scene, so it names nothing. */
class ScriptedCoach(private val scene: () -> SampleScene, private val view: () -> Rect) : CoachEngine {
    var script by mutableStateOf(CoachScript.Found)
    private var turn = 0

    override suspend fun find(frame: CoachFrame): CoachResult {
        if (script == CoachScript.NoAnswer) awaitCancellation()
        delay(2200)
        return script.answer ?: CoachResult.Found(if (frame.live) List(2) { places[turn++ % places.size] } else scene().ideas(view()))
    }

    private companion object {
        val places = listOf(72f to -58f, -84f to 40f, 60f to 70f, -66f to -64f).map { (x, y) ->
            CoachTarget(.5f + x / 396, .5f + y / 528, 1.87f, subject = null, tip = null)
        }
    }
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
