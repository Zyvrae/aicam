package io.github.zyvrae.aicam.screen.finder

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.lerp

/** Where the phone pointed over the last second or so, so that movement can be counted from a moment that has already passed. */
internal class Trail {
    private val times = LongArray(Size)
    private val places = Array(Size) { Offset.Zero }
    private var count = 0
    private var from = Long.MIN_VALUE

    fun add(at: Long, place: Offset) { times[count % Size] = at; places[count % Size] = place; count++ }

    /** Movement from before the picture was taken is already in the picture. It may arrive late. */
    fun before(at: Long) = at <= from

    /** Counts from the moment [at], and says where the phone pointed then. [now] is where it points if nothing was noted. */
    fun start(at: Long, now: Offset): Offset = place(at, now).also { from = at; count = 0 }

    /** Where the phone pointed at the moment [at]. */
    fun place(at: Long, now: Offset): Offset {
        val kept = (maxOf(0, count - Size) until count).map { times[it % Size] to places[it % Size] }
        val before = kept.lastOrNull { it.first <= at }
        val after = kept.firstOrNull { it.first > at }
        return when {
            before == null -> after?.second ?: now
            after == null -> before.second
            else -> lerp(before.second, after.second, ((at - before.first).toDouble() / (after.first - before.first)).toFloat())
        }
    }

    private companion object { const val Size = 128 }
}
