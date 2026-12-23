package io.github.zyvrae.aicam.engine

import android.graphics.Bitmap
import android.util.Size
import androidx.compose.ui.graphics.ColorMatrix
import io.github.zyvrae.aicam.coach.CoachResult

/** A real longer lens: the zoom it starts at, and the pixels of its photos. */
data class LongLens(val zoom: Float, val pixels: Long)

/** The picture the coach is asked about: upright, and exactly what the user sees. [live] is false for a sample scene. */
class CoachFrame(
    val picture: Bitmap, val live: Boolean, val front: Boolean = false,
    /** False when the user keeps the zoom to themselves: the coach then only says where to point. */
    val autoZoom: Boolean = true,
    /** Pixels a photo of exactly this view would have, how much closer the camera can go, and with which lens. */
    val photo: Size? = null, val most: Float? = null, val lens: LongLens? = null,
)

/** What the last scan did. For the debug screen, on this phone only. */
data class ScanReport(val answer: String, val provider: String?, val ms: Long, val serverMs: Long?, val picture: String, val errors: String)

/** Finds the photo in the scene. Any AI plugs in here. Callers add the timeout. */
fun interface CoachEngine {
    suspend fun find(frame: CoachFrame): CoachResult
    val last: ScanReport? get() = null
}

/** Longest wait for an answer before the finder says it did not work. */
const val CoachTimeoutMs = 8_000L

interface LookEngine {
    val names: List<String>
    /** Null for no look. */
    fun preview(name: String?): ColorMatrix?
}
