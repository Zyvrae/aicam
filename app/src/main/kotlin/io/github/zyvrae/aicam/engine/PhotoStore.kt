package io.github.zyvrae.aicam.engine

import android.graphics.Bitmap
import android.net.Uri

/** A photo in the phone's gallery. */
data class Saved(val uri: Uri)

interface PhotoStore {
    /** Cuts the photo to [aspect] (width / height), turns it upright and saves it. Null if that failed. Finishes even if the caller goes away. */
    suspend fun save(film: Film, aspect: Float): Saved?
    /** The newest photo we saved, or null. */
    suspend fun latest(): Saved?
    /** The photo with its short side near [side] pixels or above. Null if it is gone. */
    suspend fun open(photo: Saved, side: Int): Bitmap?
    suspend fun delete(photo: Saved): Boolean
}
