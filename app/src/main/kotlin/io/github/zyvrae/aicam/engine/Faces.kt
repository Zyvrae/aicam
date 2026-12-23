package io.github.zyvrae.aicam.engine

import android.graphics.Bitmap
import io.github.zyvrae.aicam.coach.Face

/** What was seen in one frame of the live picture. Everything is a share of the whole upright picture, mirrored for selfies as on screen. */
class FaceFrame(
    val faces: List<Face>,
    /** When the frame was taken, as in [Glimpse]. */
    val at: Long,
    /** Width / height of the whole picture, which is more than the finder shows. */
    val shape: Float,
    /** A small copy of the frame, for its brightness and lines. Not reused. */
    val grid: LumaGrid,
    /** For the debug display: how long it took, how large it looked, and how many faces the phone's own finder saw. */
    val ms: Int = 0, val side: Int = 0, val theirs: Int? = null,
)

/** Looks for faces in a still picture. On this phone, and nothing is kept. */
interface FaceEngine {
    /** Faces it is sure of at least [least], 0 to 1. */
    suspend fun find(picture: Bitmap, least: Float = Sure): List<Face>
    /** Which of these photos of one moment to keep. */
    suspend fun best(films: List<Film>): Int

    companion object {
        const val Sure = .68f
        /** For the question whether anyone could be in a picture that is about to be sent: better once too often. */
        const val Perhaps = .45f
    }
}
