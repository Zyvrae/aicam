package io.github.zyvrae.aicam.coach

import io.github.zyvrae.aicam.engine.finish.Pixels
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min

/** What a subject is. The names are the Worker's. [low] and [high]: how much of a photo it fills nicely, on the side that fits worst. */
enum class Kind(val low: Float, val high: Float) {
    Person(.66f, .92f), Group(.66f, .94f), Animal(.45f, .85f), Food(.55f, .92f), Thing(.4f, .8f), Place(.6f, 1f);
    companion object { fun of(name: String?) = entries.find { it.name.equals(name, true) } }
}

/** Where a subject is, in shares of the view. [facing]: -1 looks left, 1 right, 0 neither. */
data class Thing(val left: Float, val top: Float, val right: Float, val bottom: Float, val kind: Kind, val facing: Int = 0) {
    val width get() = right - left
    val height get() = bottom - top
}

/** How much there is to see in each part of a picture: edges, and colours unlike the rest. The mean is 1. */
class Interest(val width: Int, val height: Int, private val cells: FloatArray) {
    /** The share of all there is to see that lies in this part of the picture. */
    fun within(l: Float, t: Float, r: Float, b: Float): Float {
        var sum = 0f
        for (j in 0 until height) {
            val v = min(b, (j + 1f) / height) - max(t, j.toFloat() / height); if (v <= 0) continue
            for (i in 0 until width) { val u = min(r, (i + 1f) / width) - max(l, i.toFloat() / width); if (u > 0) sum += u * v * cells[j * width + i] }
        }
        return sum
    }

    /** The one part that stands out, if there is one. */
    fun spot(): Thing? {
        // Neighbours count too, so a pattern of small bright spots is one thing.
        val soft = FloatArray(cells.size) { i ->
            val x = i % width; val y = i / width; var s = 0f; var n = 0
            for (v in max(0, y - 1)..min(height - 1, y + 1)) for (u in max(0, x - 1)..min(width - 1, x + 1)) { s += cells[v * width + u]; n++ }
            s / n
        }
        val high = max(1.5f, soft.max() * .45f)
        val seen = BooleanArray(cells.size); val sums = ArrayList<Pair<Float, Thing>>()
        for (from in cells.indices) if (!seen[from] && soft[from] >= high) {
            val line = ArrayDeque(listOf(from)); seen[from] = true
            var sum = 0f; var l = width; var r = 0; var t = height; var b = 0
            while (line.isNotEmpty()) {
                val i = line.removeFirst(); val x = i % width; val y = i / width
                sum += soft[i]; l = min(l, x); r = max(r, x + 1); t = min(t, y); b = max(b, y + 1)
                for ((u, v) in listOf(x - 1 to y, x + 1 to y, x to y - 1, x to y + 1)) if (u in 0 until width && v in 0 until height) { val k = v * width + u; if (!seen[k] && soft[k] >= high) { seen[k] = true; line += k } }
            }
            sums += sum to Thing(l.toFloat() / width, t.toFloat() / height, r.toFloat() / width, b.toFloat() / height, Kind.Thing)
        }
        val top = sums.maxByOrNull { it.first } ?: return null
        // Two that are alike are a scene, not a subject. So is one that is everywhere, and a speck is nothing.
        if (sums.any { it !== top && it.first > top.first * .6f }) return null
        return top.second.takeIf { it.width * it.height in .02f.. .45f && max(it.width, it.height) < .8f }
    }

    /** Where most is to be seen, even if nothing stands out. Null on a bare wall, where every place is as good as the next. */
    fun liveliest(): Thing? {
        var best: Thing? = null; var most = 0f
        for (size in floatArrayOf(.3f, .42f)) for (j in 0..6) for (i in 0..6) {
            val x = (1 - size) * i / 6; val y = (1 - size) * j / 6
            // How much more than its share. A larger part has it harder, so it gets a little credit.
            val v = within(x, y, x + size, y + size) / total / (size * size) * (1 + size * .2f)
            if (v > most) { most = v; best = Thing(x, y, x + size, y + size, Kind.Thing) }
        }
        return best.takeIf { most > 1.25f }
    }
    private val total = within(0f, 0f, 1f, 1f)

    companion object {
        fun of(p: Pixels): Interest {
            val w = if (p.width < p.height) 24 else 32; val h = if (p.width < p.height) 32 else 24
            val n = w * h
            val sum = Array(3) { FloatArray(n) }; val rough = FloatArray(n); val count = IntArray(n)
            val row = IntArray(p.width); var above = FloatArray(p.width); var here = FloatArray(p.width)
            for (y in 0 until p.height) {
                p.read(y, 1, row)
                for (x in 0 until p.width) {
                    val c = row[x]; val o = y * h / p.height * w + x * w / p.width
                    val r = c shr 16 and 255; val g = c shr 8 and 255; val b = c and 255
                    here[x] = .3f * r + .59f * g + .11f * b
                    sum[0][o] += here[x]; sum[1][o] += (r - here[x]) * 1.5f; sum[2][o] += (b - here[x]) * 1.5f; count[o]++
                    rough[o] += (if (x > 0) abs(here[x] - here[x - 1]) else 0f) + if (y > 0) abs(here[x] - above[x]) else 0f
                }
                val t = above; above = here; here = t
            }
            val mean = FloatArray(3)
            for (k in 0..2) for (i in 0 until n) { sum[k][i] /= max(1, count[i]).toFloat(); mean[k] += sum[k][i] / n }
            val cells = FloatArray(n) { i -> min(rough[i] / max(1, count[i]), 40f) * 1.5f + (0..2).sumOf { abs(sum[it][i] - mean[it]).toDouble() }.toFloat() * .35f + 1f }
            val all = cells.sum() / n
            for (i in cells.indices) cells[i] /= all
            return Interest(w, h, cells)
        }
    }
}

/**
 * The phone's own ways to frame what a scan found: closer, on a third, centred, with more room, people with the view.
 * They are scored together with the scan's own ideas and with the view as it is. Pure, so it runs in a millisecond.
 */
object Framings {
    /** This much better than the view the user has, or it is not worth moving. */
    private const val Better = 3f
    private const val Decent = 58f
    const val Most = 3

    private class Crop(val x: Float, val y: Float, val size: Float) { val zoom get() = 1 / size }
    private class Try(val target: CoachTarget, val crop: Crop, val score: Float, val of: Int)

    private fun of(t: CoachTarget) = (1 / t.zoom).let { Crop(t.x - it / 2, t.y - it / 2, it) }
    private fun overlap(a: Crop, b: Crop): Float {
        val w = min(a.x + a.size, b.x + b.size) - max(a.x, b.x); val h = min(a.y + a.size, b.y + b.size) - max(a.y, b.y)
        return if (w <= 0 || h <= 0) 0f else w * h / (a.size * a.size + b.size * b.size - w * h)
    }

    /** 0 to 100: is the subject whole, large enough, well placed, and is the rest of the photo quiet? */
    fun score(x: Float, y: Float, size: Float, s: Thing, map: Interest?): Float {
        // What the picture itself cuts off cannot be helped here.
        fun out(v: Float, edge: Boolean) = if (edge) 0f else max(0f, v)
        val lost = max(out(x - s.left, s.left < .02f) + out(s.right - x - size, s.right > .98f), 0f) / s.width + max(out(y - s.top, s.top < .02f) + out(s.bottom - y - size, s.bottom > .98f), 0f) / s.height
        val whole = (1 - lost * (if (s.kind == Kind.Place) 1f else 4f)).coerceIn(.03f, 1f)
        val l = max(s.left, x); val r = min(s.right, x + size); val t = max(s.top, y); val b = min(s.bottom, y + size)
        val fill = max(r - l, b - t) / size
        val far = if (fill < s.kind.low) log2(s.kind.low / max(fill, .02f)) else if (fill > s.kind.high) log2(fill / s.kind.high) * 2 else 0f
        // Inside its range too, the middle is a little better.
        val large = (1 - far * .5f - abs(log2(fill.coerceIn(s.kind.low, s.kind.high) / (s.kind.low * .35f + s.kind.high * .65f))) * .25f).coerceIn(.05f, 1f)
        // Anywhere from third to third is fine. Room belongs where the subject looks. A subject that fills the photo has no place to be wrong in.
        val cx = ((l + r) / 2 - x) / size; val cy = ((t + b) / 2 - y) / size
        val from = if (s.facing < 0) .44f else .31f; val to = if (s.facing > 0) .56f else .69f
        val off = max(0f, max(from - cx, cx - to)) * (1 - (r - l) / size * .6f) + max(0f, max(.3f - cy, cy - .72f)) * (1 - (b - t) / size * .6f)
        /** Squeezed against one edge with empty space on the other side: 0 in the middle, 1 at the edge. */
        fun squeezed(c: Float, part: Float) = max(0f, abs(c - .5f) / max((1 - part) / 2, .02f) - .55f) * min(1f, (1 - part) / .15f)
        val place = (1 - off * 3.2f - squeezed(cx, (r - l) / size) * .8f - squeezed(cy, (b - t) / size) * .5f).coerceIn(.05f, 1f)
        // Things that catch the eye beside the subject, and those cut by the edge.
        var quiet = 1f
        if (map != null) {
            val all = map.within(x, y, x + size, y + size); val own = map.within(l, t, r, b)
            val room = max(size * size - (r - l) * (b - t), .01f)
            quiet = (1.12f - (all - own) / room * .3f * min(1f, room / (size * size) * 2)).coerceIn(.4f, 1f)
        }
        val mean = exp((3 * ln(whole) + 3 * ln(large) + 2 * ln(place) + 2 * ln(quiet)) / 10f) * 100
        // Going closer costs pixels.
        return mean - log2(1 / size) * 3
    }

    /** Whether a head is cut by the edge, with hair and a little neck. Someone wholly outside is not cut. */
    private fun cuts(c: Crop, faces: List<Face>) = faces.any { f ->
        val l = f.left - f.width * .25f; val r = f.right + f.width * .25f; val t = f.top - f.height * .35f; val b = f.bottom + f.height * .3f
        val touches = r > c.x && l < c.x + c.size && b > c.y && t < c.y + c.size
        val whole = max(l, 0f) >= c.x - .002f && min(r, 1f) <= c.x + c.size + .002f && max(t, 0f) >= c.y - .002f && min(b, 1f) <= c.y + c.size + .002f
        touches && !whole
    }

    /**
     * @param ideas what the scan found, best first. Those without a [CoachTarget.thing] are kept as they are
     * @param shape width / height of the view
     * @param most how much closer the camera can go with a photo that is still good
     * @param asked the first idea's subject is what the user tapped or asked for
     * @return the best clearly different photos, best first. The first is [CoachTarget.good] if nothing beats the view
     */
    fun best(ideas: List<CoachTarget>, faces: List<Face>, shape: Float, most: Float, map: Interest?, asked: Boolean = false, better: Float = Better): List<CoachTarget> {
        if (ideas.none { it.thing != null }) return ideas
        val main = PeopleFraming.main(faces)
        val people = framingScore(faces, shape)?.total
        val all = ArrayList<Try>()
        val whole = Crop(0f, 0f, 1f)
        ideas.forEachIndexed { n, idea ->
            val s = idea.thing ?: return@forEachIndexed
            // The scan's order counts: it knows what is special here.
            val rank = -7f * n
            val human = s.kind == Kind.Person || s.kind == Kind.Group
            fun add(c: Crop, own: Boolean, extra: Float = 0f) {
                // With people in it the heads decide first.
                if (c.zoom > 1.01f && cuts(c, if (human) main else faces)) return
                val v = score(c.x, c.y, c.size, s, map) + rank + extra
                all += Try(if (c.zoom < 1.01f && abs(c.x) + abs(c.y) < .02f) idea.copy(x = .5f, y = .5f, zoom = 1f, good = true) else idea.copy(x = c.x + c.size / 2, y = c.y + c.size / 2, zoom = c.zoom, good = false, own = own), c, v, n)
            }
            add(whole, false)
            // The scan's own framing, with a little credit for having seen the picture.
            if (!idea.good && idea.zoom <= most * 1.01f) add(of(idea), false, 2f)
            val now = max(s.width, s.height)
            for (want in floatArrayOf(s.kind.high * .97f, (s.kind.low + s.kind.high) / 2, s.kind.low)) {
                val zoom = min(want / now, most)
                if (zoom < 1.15f) continue
                val size = 1 / zoom
                for (seatX in Seats) for (seatY in Rows) {
                    val x = ((s.left + s.right) / 2 - seatX * size).coerceIn(0f, 1 - size); val y = ((s.top + s.bottom) / 2 - seatY * size).coerceIn(0f, 1 - size)
                    add(Crop(x, y, size), true)
                }
            }
        }
        // The rules for people know best how people stand: closer, or small in the view.
        val first = ideas.indexOfFirst { it.thing?.kind == Kind.Person || it.thing?.kind == Kind.Group }
        if (main.isNotEmpty() && first >= 0) PeopleFraming.plan(faces, shape, { min(it, most) }).ideas.filter { !it.good && it.zoom > 1.1f }.forEach { p ->
            val c = of(p); if (!cuts(c, main)) all += Try(ideas[first].copy(x = p.x, y = p.y, zoom = p.zoom, good = false, own = true), c, score(c.x, c.y, c.size, ideas[first].thing!!, map) - 7f * first + 3, first)
        }
        // People who already stand well are not moved for a few points.
        val view = all.first { it.target.good }.score + if (people != null && people >= ShotScore.Good) 2 else 0
        val rest = all.filter { !it.target.good }.sortedByDescending { it.score }
        /** The same subject again has to be clearly closer or wider. */
        fun differs(a: Try, b: Try) = overlap(a.crop, b.crop) < .55f && (a.of != b.of || max(a.crop.size / b.crop.size, b.crop.size / a.crop.size) > 1.45f)
        val out = ArrayList<Try>()
        rest.firstOrNull { it.score >= view + better && (!asked || it.of == 0) }.let { out += it ?: all.first { t -> t.target.good } }
        for (t in rest) {
            if (out.size == Most) break
            if (t.score >= Decent && out.all { differs(it, t) }) out += t
        }
        // The view itself stays a choice if it is a decent photo.
        if (out.size < Most && !out[0].target.good && view >= Decent && out.all { overlap(it.crop, whole) < .7f }) out += all.first { it.target.good }.let { Try(it.target.copy(good = false), it.crop, it.score, it.of) }
        // The same name twice says nothing. How it differs does.
        return out.mapIndexed { i, t ->
            val before = out.take(i).lastOrNull { it.of == t.of }
            if (before == null || t.target.subject == null) t.target else t.target.copy(subject = "${t.target.subject}, ${if (t.crop.size < before.crop.size) "closer" else "with more room"}")
        }
    }

    /** Without knowing what it looks at, the phone moves the user only for a clear gain. */
    private const val Sure = 8f
    private const val Mild = 1.6f

    /**
     * The phone's own answer, without any AI: people by the rules for people, otherwise closer to the place where most is to be
     * seen, otherwise the view as it is. Never says what is in the picture, as it does not know. Never empty.
     * @param tap what the user tapped, in shares of the view
     */
    fun alone(faces: List<Face>, shape: Float, most: Float, map: Interest?, tap: Pair<Float, Float>? = null): List<CoachTarget> {
        val asIs = CoachTarget(.5f, .5f, 1f, null, null, good = true, own = true)
        if (PeopleFraming.main(faces).isNotEmpty()) {
            val ideas = PeopleFraming.plan(faces, shape, { min(it, most) }).ideas.filter { it.good || it.zoom <= most * 1.01f }
            if (ideas.isNotEmpty()) return ideas.map { it.copy(own = true) }
        }
        val tapped = tap?.let { (x, y) -> Thing(max(0f, x - .16f), max(0f, y - .16f), min(1f, x + .16f), min(1f, y + .16f), Kind.Thing) }
        val clear = tapped ?: map?.spot()
        val spot = clear ?: map?.liveliest() ?: return listOf(asIs)
        // A part that is only livelier than the rest is a mild improvement at best, so the phone only offers a mild one: never much closer.
        return best(listOf(asIs.copy(thing = spot)), faces, shape, if (clear == null) min(most, Mild) else most, map, tapped != null, if (tapped != null || clear == null) Better else Sure).map { it.copy(own = true) }
    }

    private val Seats = floatArrayOf(1 / 3f, .5f, 2 / 3f)
    private val Rows = floatArrayOf(.4f, .5f, .6f)
}
