package io.github.zyvrae.aicam.coach


/** Waits for a good score that has stopped getting better, then says so once. Pure. */
class AutoShutter(private val fillMs: Long = 1_000, private val calmMs: Long = 300, private val risingMs: Long = 500, private val patienceMs: Long = 2_500) {
    private var calmSince = -1L
    private var fillSince = -1L
    private var bestAt = -1L
    private var best = 0
    private var restUntil = 0L

    /** 0 to 1, for the ring around the shutter. */
    var progress = 0f; private set

    /** True exactly once, when the photo should be taken. [ready] is false while anything else is going on. */
    fun update(ready: Boolean, score: Int, now: Long): Boolean {
        // Once filling, a little less is still good: a hand always moves.
        if (!ready || now < restUntil || score < ShotScore.Good - if (fillSince >= 0) 6 else 0) { stop(); return false }
        if (calmSince < 0) calmSince = now
        if (now - calmSince < calmMs) return false
        if (fillSince < 0) fillSince = now
        if (score > best + 2) { best = score; bestAt = now }
        val waited = now - fillSince
        progress = (waited.toFloat() / fillMs).coerceIn(0f, 1f)
        if (progress < 1f) return false
        // Still getting better, or just now a little worse: the best moment is near, but not for ever.
        if ((now - bestAt < risingMs || score < best - 6) && waited < patienceMs) return false
        stop()
        return true
    }

    /** A tap, or a photo just taken. */
    fun rest(now: Long, ms: Long = 2_500) { stop(); restUntil = now + ms }

    private fun stop() { calmSince = -1; fillSince = -1; bestAt = -1; best = 0; progress = 0f }
}
