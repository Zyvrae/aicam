package io.github.zyvrae.aicam.engine

import android.graphics.Bitmap
import androidx.compose.ui.graphics.ColorMatrix
import io.github.zyvrae.aicam.coach.CoachResult

/** The picture the coach is asked about: small and upright. [live] is false for a sample scene. */
class CoachFrame(val picture: Bitmap, val live: Boolean)

/** Finds the photo in the scene. The real AI plugs in here. Callers add the timeout. */
fun interface CoachEngine { suspend fun find(frame: CoachFrame): CoachResult }

/** Longest wait for an answer before the finder says it did not work. */
const val CoachTimeoutMs = 8_000L

interface LookEngine {
    val names: List<String>
    /** Null for no look. */
    fun preview(name: String?): ColorMatrix?
}
