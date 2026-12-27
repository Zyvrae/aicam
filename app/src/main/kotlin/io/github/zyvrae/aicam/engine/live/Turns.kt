package io.github.zyvrae.aicam.engine.live

import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** One at a time, but not in the order they came: whoever matters most when the place gets free is next. */
class Turns {
    private class Waiting(val rank: () -> Long, val go: CancellableContinuation<Unit>)
    private val line = ArrayList<Waiting>()
    private var taken = false

    /** [rank] is asked again each time the place gets free, as the user may have opened another photo by then. The highest goes first. */
    suspend fun <T> take(rank: () -> Long, work: suspend () -> T): T {
        val free = synchronized(this) { if (taken) false else { taken = true; true } }
        if (!free) suspendCancellableCoroutine { go ->
            val mine = Waiting(rank, go)
            val now = synchronized(this) { if (taken) { line += mine; false } else { taken = true; true } }
            go.invokeOnCancellation { synchronized(this) { line -= mine } }
            if (now) go.resume(Unit) { _, _, _ -> next() }
        }
        try { return work() } finally { next() }
    }

    private fun next() {
        val w = synchronized(this) { line.maxByOrNull { it.rank() }?.also { line -= it } ?: run { taken = false; null } } ?: return
        w.go.resume(Unit) { _, _, _ -> next() }
    }
}
