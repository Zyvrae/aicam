package io.github.zyvrae.aicam.coach

/** What the phone can say about a framing before anyone moves: whether everybody is inside, and where they stand. Null without people. */
fun framingScore(faces: List<Face>, shape: Float): ShotScore? {
    val people = PeopleFraming.main(faces).ifEmpty { return null }
    return ShotScore.of(mapOf(Part.Inside to insideOf(people), Part.Framing to framingOf(PeopleFraming.plan(faces, shape, { 1f }))))
}

/** The faces as they would stand in the idea's photo. Those outside it are gone, a cut one stays cut. */
private fun CoachTarget.sees(faces: List<Face>): List<Face> {
    val left = x - .5f / zoom; val top = y - .5f / zoom
    return faces.map { it.copy(left = (it.left - left) * zoom, right = (it.right - left) * zoom, top = (it.top - top) * zoom, bottom = (it.bottom - top) * zoom, eyes = (it.eyes - top) * zoom) }
        .filter { it.right > 0 && it.left < 1 && it.bottom > 0 && it.top < 1 }
}

/** Small differences are noise, not a worse photo. */
private const val Margin = 5

/**
 * Drops ideas whose photo would be worse than the view the user has already. Only people can be judged here, so an
 * idea without anyone in it stays. [asked]: the first idea is what the user tapped or asked for, and that is theirs to choose.
 */
fun CoachResult.checked(faces: List<Face>, shape: Float, asked: Boolean = false): CoachResult {
    if (this !is CoachResult.Found) return this
    val now = framingScore(faces, shape) ?: return this
    val left = ideas.filterIndexed { n, idea ->
        idea.good || asked && n == 0 || framingScore(idea.sees(PeopleFraming.main(faces)), shape).let { it == null || it.total + Margin >= now.total }
    }
    return when {
        left.isNotEmpty() -> CoachResult.Found(left)
        // Nothing beats a view that is good already. That is an answer too.
        now.good -> CoachResult.Found(listOf(CoachTarget(.5f, .5f, 1f, null, null, good = true)))
        else -> CoachResult.NothingFound()
    }
}
