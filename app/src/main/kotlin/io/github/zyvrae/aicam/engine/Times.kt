package io.github.zyvrae.aicam.engine

import java.util.Locale

/** How long each step takes on this phone, for the phone report. Only numbers, only in memory. */
class Times {
    private val known = LinkedHashMap<String, ArrayDeque<Int>>()

    @Synchronized fun note(step: String, ms: Long) { known.getOrPut(step) { ArrayDeque() }.apply { addLast(ms.toInt()); if (size > 40) removeFirst() } }
    /** The middle of the last few, or null if there were none. */
    @Synchronized fun usual(step: String): Int? = known[step]?.takeLast(5)?.sorted()?.let { it[it.size / 2] }
    @Synchronized fun lines(): List<String> = known.map { (step, l) -> "Time, $step: %d ms, slowest %d, of %d".format(Locale.ROOT, l.sorted()[l.size / 2], l.max(), l.size) }

    inline fun <T> of(step: String, work: () -> T): T { val t = System.nanoTime(); return work().also { note(step, (System.nanoTime() - t) / 1_000_000) } }

    companion object {
        const val First = "press to first photo"; const val Last = "press to last photo"; const val Written = "write down"; const val Seen = "press to photo on screen"
        const val Ready = "press to finished photo on screen"; const val Full = "press to finished photo in full size"; const val Work = "finish one photo"; const val Delete = "delete"; const val Framed = "find the shot, by the phone"; const val Answered = "find the shot, by the AI"
        /** All photos of one press are taken by then, and this is about how long finishing them in full size may take, behind the finished one on the screen. */
        const val CaptureMs = 1_000L; const val WorkMs = 4_000
        /** The same in little light, where only more photos take the grain out. The finder says "Hold still" meanwhile. */
        const val DimCaptureMs = 2_500L; const val DimWorkMs = 12_000
    }
}
