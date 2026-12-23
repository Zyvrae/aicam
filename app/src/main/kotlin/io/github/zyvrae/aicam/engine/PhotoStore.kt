package io.github.zyvrae.aicam.engine

import android.graphics.Bitmap
import android.net.Uri

/** How saving went. */
sealed interface SaveResult

/** A photo in the phone's gallery. */
data class Saved(val uri: Uri) : SaveResult

enum class NotSaved(val why: String) : SaveResult {
    NoRoom("The phone is full"), NotAllowed("Saving is not allowed"), NoPicture("The camera gave no picture"), Other("The phone would not save it"),
}

interface PhotoStore {
    /** Cuts the photo to [aspect] (width / height), turns it upright and saves it. Finishes even if the caller goes away. */
    suspend fun save(film: Film, aspect: Float): SaveResult
    /** The newest photo we saved, or null. */
    suspend fun latest(): Saved? = all().firstOrNull()
    /** Every photo in our album, newest first. */
    suspend fun all(): List<Saved>
    /** The photo with its short side near [side] pixels or above. Null if it is gone. */
    suspend fun open(photo: Saved, side: Int): Bitmap?
    suspend fun delete(photo: Saved): Boolean
}
