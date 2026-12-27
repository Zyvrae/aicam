package io.github.zyvrae.aicam.engine

/** Turns speech into words. Listens only between [listen] and the end, [stop] or [drop]. */
interface Ears {
    /** This phone can do it at all. */
    val able: Boolean
    /** On the phone itself. If not, the phone's own speech service may send the voice to its provider. */
    val private: Boolean
    /** The user may be asked for the microphone. Calls back with yes or no, at once if it was answered before. */
    fun allow(then: (Boolean) -> Unit)
    /** [words] is called with what it has understood so far, [end] once with the result. */
    fun listen(words: (String) -> Unit, end: (Heard) -> Unit)
    /** The user has finished. The result still comes. */
    fun stop()
    /** Forget it. Nothing comes any more. */
    fun drop()
}

sealed interface Heard {
    data class Said(val words: String) : Heard
    /** [why] in plain words. */
    data class Nothing(val why: String) : Heard
    /** The phone cannot do this language by itself. The normal service might. */
    data object NotHere : Heard
}
