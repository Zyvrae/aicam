package io.github.zyvrae.aicam.engine

import android.graphics.Bitmap
import android.net.Uri
import io.github.zyvrae.aicam.engine.finish.Edit

sealed interface SaveResult

/** A photo in the phone's gallery. */
data class Saved(val uri: Uri) : SaveResult

enum class NotSaved(val why: String) : SaveResult {
    NoRoom("The phone is full"), NotAllowed("Saving is not allowed"), NoPicture("The camera gave no picture"), Other("The phone would not save it"),
}

/** What really happened when a photo was taken. Written down at that moment and never changed. Stays on the phone. */
data class Note(
    /** Taken by itself, by the auto shutter. */
    val byItself: Boolean = false,
    /** The AI service that chose the framing, or null if this phone did, or the user alone. */
    val service: String? = null,
    /** This phone framed the people. */
    val phone: Boolean = false,
    val idea: String? = null, val reason: String? = null,
    /** 0 to 100 for the whole, then for each part that could be measured. */
    val score: Int? = null, val parts: List<Pair<String, Int>> = emptyList(),
    val wish: String? = null,
    val zoom: Float = 1f, val lens: String? = null,
    /** How the phone took it: "Full size", "HDR by the phone". */
    val way: String? = null,
    /** Chosen from this many. Only in photos from before build 9: now it is always the moment of the press. */
    val outOf: Int = 1,
    /** Photos laid over each other. 1 is a single one. */
    val merged: Int = 1,
    /** Photos of that moment that did not fit, being blurred or of something that moved. */
    val left: Int = 0,
    /** How strong the grain was in one photo, and what is left of it, in steps of 255. Null until it was measured. */
    val grain: Pair<Float, Float>? = null,
    /** What was measured about its shape, and the camera's sizes. Null if nothing was looked at. */
    val shape: Shape? = null,
    /** What the scan said the picture shows and how it feels, one word each. */
    val scene: String? = null, val mood: String? = null,
    /** Held upright, so that a shape measured later is turned the right way. */
    val upright: Boolean = true,
    /** What each step of merging and cleaning did, in numbers, for the phone report. */
    val work: String? = null,
    /** Taken in little light, with many photos. */
    val dark: Boolean = false,
    /** What "Auto photos" was waiting for when it took this one: "Fireworks" or "People". */
    val party: String? = null,
) {
    /** Sparks on a black sky: never merged, cleaned or brightened. */
    val sparks get() = party == "Fireworks"
}

/** A photo we took, with its untouched original in the app's own storage. */
data class Frame(
    val id: String, val edit: Edit, val note: Note = Note(),
    /** Where the finished copy is in the phone's gallery. Null while it is not saved. */
    val saved: Uri? = null,
    /** How it was finished when it was last saved. */
    val savedEdit: Edit? = null,
    /** Size of the photo in pixels, and what was done to it, once it has been finished in full. */
    val width: Int = 0, val height: Int = 0, val steps: List<Pair<String, String>> = emptyList(),
    /** Still as the camera gave it: not merged and not cleaned yet. */
    val raw: Boolean = false,
    /** It was being saved when the app was closed. */
    val interrupted: Boolean = false,
)

/** One more photo of the same moment. [stops] is how much more light it got on purpose. */
class More(val jpeg: ByteArray, val stops: Float = 0f)

/** A photo that is merged and cleaned. */
class Finished(val frame: Frame)

sealed interface KeepResult
data class Keep(val frame: Frame) : KeepResult
data class NoKeep(val reason: NotSaved) : KeepResult

/** A picture on its way to the screen, and what drew it, in plain words. */
class Shown(val picture: Bitmap, val by: String)

/** Small copies of one photo, [plain] and with every Look, and the names of those that suit it best. */
class Tries(val plain: Bitmap, val looks: Map<String, Bitmap>, val forThis: List<String>)

interface PhotoStore {
    /** Looks the user brought along. */
    suspend fun ownLooks(): List<String> = emptyList()
    /** Reads a `.cube` file. Gives the name of the new Look, or else why it cannot be used. */
    suspend fun bringLook(file: Uri): Pair<String?, String?> = null to "This does not work here."
    suspend fun removeLook(name: String) {}
    /** Keeps the grade and Look of [edit] as one of the user's own Looks. Gives its name. */
    suspend fun keepLook(edit: Edit): String? = null
    /** Grades this phone suggests for a photo by itself. */
    suspend fun suggest(frame: Frame): List<io.github.zyvrae.aicam.engine.finish.Suggestion> = emptyList()
    /** For choosing a Look. Null if the photo cannot be read. */
    suspend fun tries(frame: Frame): Tries? = null
    /** The Look that suits a photo best. */
    suspend fun suits(frame: Frame): String? = null
    /** The same, but only one that changes little. Null if none does. */
    suspend fun gentle(frame: Frame): String? = null

    /** Puts the original into the app's own storage at once, cut later to [aspect] (width / height). Finishes even if the caller goes away. */
    suspend fun keep(film: Film, aspect: Float, edit: Edit, note: Note): KeepResult
    /** Where to write down how long things take. */
    var times: Times?
        get() = null
        set(_) {}
    /** As many photos of one moment as this phone can finish in time. */
    fun most(dim: Boolean): Int = if (dim) 8 else 6
    /** The photo the user is looking at, which is finished before all others. */
    var open: () -> String?
        get() = { null }
        set(_) {}
    /** Whether cleaning leaves a trace of grain. */
    var natural: () -> Boolean
        get() = { false }
        set(_) {}
    /** Photos are being taken right now, so everything heavy waits. */
    var shooting: () -> Boolean
        get() = { false }
        set(_) {}
    /** The shape of a photo became known. Gives the photo as it is now, to be finished again if that changed it. */
    suspend fun reshape(frame: Frame, shape: Shape): Frame = frame.copy(note = frame.note.copy(shape = shape))
    /** Puts more photos of the same moment beside the first. */
    suspend fun add(frame: Frame, more: List<More>) {}
    /** The first photo as it came, only cut, turned and in shape, for the screen, while everything else is still on its way. */
    suspend fun quick(film: Film, aspect: Float, side: Int): Bitmap? = null
    /** Finishes the photo in the size of the screen, so that [show] has it long before the whole one is done. False if that was not possible. */
    suspend fun preview(frame: Frame): Boolean = false
    /** Lays the photos over each other and cleans them, once. Goes on if the caller goes away, and after a new start of the app if that ends too. */
    suspend fun finish(frame: Frame): Finished = Finished(frame)
    /** Every photo whose original is here, newest first. */
    suspend fun frames(): List<Frame>
    /** The photo finished with [Frame.edit], its short side near [side] pixels. Null if it cannot be read. */
    suspend fun show(frame: Frame, side: Int): Bitmap?
    /** The same for a photo being looked at: [step] gets a quick picture as soon as there is one, then the sharp one. */
    suspend fun show(frame: Frame, side: Int, step: (Shown) -> Unit) { show(frame, side)?.let { step(Shown(it, "ready")) } }
    /** Nobody looks at photos any more, so the memory for it can go. */
    fun rest() {}
    /** As the camera gave it, only cut and turned. */
    suspend fun original(frame: Frame, side: Int): Bitmap?
    /** Remembers [Frame.edit]. */
    suspend fun change(frame: Frame)
    /** Finishes the photo in full size and puts it into the phone's gallery, over an earlier copy if there is one. */
    suspend fun save(frame: Frame): Pair<Frame, SaveResult>
    /** Deletes the original and everything written down about it. The copy in the gallery is not touched. */
    suspend fun forget(frame: Frame)

    /** Every photo in our album, newest first. Null if the phone's gallery does not answer. */
    suspend fun all(): List<Saved>?
    /** The photo with its short side near [side] pixels or above. Null if it is gone. */
    suspend fun open(photo: Saved, side: Int): Bitmap?
    suspend fun delete(photo: Saved): Boolean
}

/** Originals of saved photos the app keeps. Photos that are not saved yet are always kept. */
const val KeptOriginals = 100
