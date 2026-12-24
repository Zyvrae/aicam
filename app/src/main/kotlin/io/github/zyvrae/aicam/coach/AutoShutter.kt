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

/** Which photo of a burst to keep: everyone in it, most eyes open, then the sharpest faces. One list of faces per photo. */
fun bestOf(photos: List<List<Face>>): Int {
    val most = photos.maxOfOrNull { it.size } ?: return 0
    if (most == 0) return 0
    // The same person sits at nearly the same place in every photo of a burst.
    val people = photos.first { it.size == most }
    fun same(photo: List<Face>, person: Face) = photo.filter { abs2(it, person) < person.height * person.height }.minByOrNull { abs2(it, person) }
    val open = people.map { p -> photos.maxOf { same(it, p)?.open ?: 0f } }
    val sharp = people.map { p -> photos.maxOf { same(it, p)?.sharp ?: 0f } }
    val scores = photos.map { photo ->
        people.indices.sumOf { i ->
            val f = same(photo, people[i]) ?: return@sumOf -1.0
            val eyes = if (open[i] <= 0f) 1f else (f.open / open[i]).coerceIn(0f, 1f)
            val clear = if (sharp[i] <= 0f) 1f else (f.sharp / sharp[i]).coerceIn(0f, 1f)
            (if (eyes >= .75f) 1.0 else eyes * .5) + clear * .5
        }
    }
    // The first one on a tie: it is nearest to the moment.
    return scores.indices.maxBy { scores[it] }
}

private fun abs2(a: Face, b: Face) = (a.x - b.x) * (a.x - b.x) + (a.y - b.y) * (a.y - b.y)
