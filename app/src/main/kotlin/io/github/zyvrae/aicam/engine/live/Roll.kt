package io.github.zyvrae.aicam.engine.live

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.net.Uri
import android.util.Size
import io.github.zyvrae.aicam.engine.Film
import io.github.zyvrae.aicam.engine.Finished
import io.github.zyvrae.aicam.engine.Frame
import io.github.zyvrae.aicam.engine.KeptOriginals
import io.github.zyvrae.aicam.engine.More
import io.github.zyvrae.aicam.engine.Note
import io.github.zyvrae.aicam.engine.Shape
import io.github.zyvrae.aicam.engine.finish.Done
import io.github.zyvrae.aicam.engine.finish.Edit
import io.github.zyvrae.aicam.engine.finish.Finish
import io.github.zyvrae.aicam.engine.finish.Cube
import io.github.zyvrae.aicam.engine.finish.LookBook
import io.github.zyvrae.aicam.engine.finish.Mood
import io.github.zyvrae.aicam.engine.finish.Scene
import io.github.zyvrae.aicam.engine.finish.Recipe
import io.github.zyvrae.aicam.engine.finish.Sight
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

/**
 * Originals in the app's own storage, one folder each: `original.jpg` as the camera gave it, `more-1.jpg` and so on of the same
 * moment until they are laid over each other, `clean.jpg` with the result, and `about.json`. No other app can read them, and they are not part of any backup.
 */
class Roll(private val folder: File, private val table: (String?) -> Cube?, private val faces: (suspend (Bitmap) -> List<Float>)? = null, private val small: () -> Boolean = { false }) {
    /** A photo being looked at. [made] is finished up to the Look, with [auto]; [small] is a quick copy of that. */
    class Desk(val id: String, val side: Int, val source: Bitmap, val recipe: Recipe, val auto: Float, val made: Bitmap, /** From the merged and cleaned photo. */ val clean: Boolean) {
        val small: Bitmap by lazy { smaller(made, QuickSide) }
    }
    /** So that a new Look does not read and finish the photo again. The newest last. */
    private val desks = ArrayDeque<Desk>()
    /** What was decided for the last few photos. The saved photo gets the very same light and colours as the one on screen. */
    private val judged = object : LinkedHashMap<String, Recipe>(16, .75f, true) { override fun removeEldestEntry(eldest: Map.Entry<String, Recipe>) = size > 12 }

    private fun at(id: String) = File(folder, id)

    @Synchronized private fun name(): String {
        var n = System.currentTimeMillis()
        while (at("$n").exists()) n++
        return "$n"
    }

    fun put(film: Film, aspect: Float, edit: Edit, note: Note): Frame {
        val id = name()
        // Under another name until everything is there, so a crash leaves no half photo.
        val draft = at("new-$id").apply { if (!mkdirs()) throw IOException("no folder") }
        try {
            File(draft, "original.jpg").writeBytes(film.jpeg)
            val frame = Frame(id, edit, note, raw = true)
            File(draft, About).writeText(JSONObject().put("turn", film.turn).put("mirror", film.mirror).put("aspect", aspect.toDouble()).put("stretch", film.stretch.toDouble()).put("raw", true).put("frame", write(frame)).toString())
            if (!draft.renameTo(at(id))) throw IOException("not moved")
            return frame
        } catch (e: Exception) { draft.deleteRecursively(); throw e }
    }

    private fun about(id: String) = JSONObject(File(at(id), About).readText())

    fun all(): List<Frame> {
        val names = folder.list().orEmpty()
        names.filter { it.startsWith("new-") }.forEach { at(it).deleteRecursively() }
        return names.filter { n -> n.all(Char::isDigit) }.sortedByDescending { it.toLong() }.mapNotNull { id -> runCatching { read(id, about(id)) }.getOrNull() }
    }

    /** Changes what is written down, all of it or nothing. Two threads may do so. */
    @Synchronized private fun write(id: String, change: (JSONObject) -> Unit) {
        val o = about(id).also(change)
        val next = File(at(id), "$About.new").apply { writeText(o.toString()) }
        if (!next.renameTo(File(at(id), About))) throw IOException("not written")
    }

    fun change(frame: Frame) = write(frame.id) { it.put("frame", write(frame)) }

    /** Written down while the photo is on its way to the gallery, so a closed app knows what was left undone. */
    fun saving(id: String, on: Boolean) = write(id) { if (on) it.put("saving", true) else it.remove("saving") }

    fun forget(id: String) { clear { it.id == id }; synchronized(judged) { judged.remove(id) }; at(id).deleteRecursively() }

    /** Only the newest originals of saved photos stay. */
    fun tidy() = all().filter { it.saved != null }.drop(KeptOriginals).forEach { forget(it.id) }

    fun original(id: String): ByteArray = File(at(id), "original.jpg").readBytes()

    private fun more(id: String) = at(id).listFiles { f -> f.name.startsWith("more-") && f.name.endsWith(".jpg") }.orEmpty().sortedBy { it.name }

    /** More photos of the same moment. [best] is the one to build on, or -1 for the first. */
    fun add(id: String, more: List<More>, best: Int) {
        more.forEachIndexed { i, m ->
            val part = File(at(id), "part.jpg").apply { writeBytes(m.jpeg) }
            if (!part.renameTo(File(at(id), "more-${i + 1}.jpg"))) throw IOException("not moved")
        }
        write(id) { o -> o.put("stops", JSONArray(listOf(0.0) + more.map { it.stops.toDouble() })); if (best >= 0) o.put("best", best + 1) }
    }

    /** Lays the photos of one moment over each other and cleans the result, once. */
    fun develop(frame: Frame): Finished {
        val id = frame.id
        val o = about(id)
        if (!o.optBoolean("raw")) { more(id).forEach { it.delete() }; return Finished(frame.known(o)) }
        // If this ended the app twice, the phone cannot do it, and the photo stays as the camera gave it.
        val tries = o.optInt("tries")
        write(id) { it.put("tries", tries + 1) }
        val stops = o.optJSONArray("stops"); val first = File(at(id), "original.jpg")
        val same = listOf(first) + more(id)
        fun File.number() = name.removePrefix("more-").removeSuffix(".jpg").toIntOrNull() ?: 0
        fun File.stops() = stops?.optDouble(number(), 0.0)?.toFloat() ?: 0f
        var base = same.firstOrNull { it.number() == o.optInt("best") } ?: first
        var result: Pair<ByteArray, Pair<Done, Size>>? = null
        var seen: Float? = null
        if (tries < 2) {
            // The moment the user chose, unless the phone shook in it and not in another.
            if (base === first && same.size > 1) {
                val crisp = same.associateWith { if (it.stops() == 0f) crispness(it.readBytes()) else 0f }
                val top = crisp.maxBy { it.value }
                if (top.value > crisp.getValue(first) * 1.35f) base = top.key
            }
            val jpeg = base.readBytes()
            result = developed(Film(jpeg, o.getInt("turn"), o.getBoolean("mirror")).apply { stretch = o.optDouble("stretch", 1.0).toFloat() }, o.getDouble("aspect").toFloat(), (same - base).map { More(it.readBytes(), it.stops()) }, small())
            if (result != null) {
                File(at(id), "clean.part").apply { writeBytes(result.first) }.let { if (!it.renameTo(File(at(id), "clean.jpg"))) throw IOException("not moved") }
                if (result.second.first.merged > 1) seen = seen(jpeg, result.second.first.single)
            }
        }
        // The photo it is built on is the original from now on.
        if (result != null && base !== first) base.renameTo(first)
        write(id) { n ->
            listOf("raw", "tries", "stops", "best").forEach(n::remove)
            result?.second?.let { (d, size) -> n.put("made", JSONObject().put("merged", d.merged).put("left", d.left).put("before", d.before.toDouble()).put("after", d.after.toDouble()).put("width", size.width).put("height", size.height)) }
        }
        more(id).forEach { it.delete() }
        synchronized(judged) { judged.remove(id) }; synchronized(sights) { sights.remove(id) }
        return Finished(frame.known(about(id)), seen)
    }

    /** The grain of one photo at the size of a screen, about 2000 pixels, for the same amount of light. So photo sizes can be compared. */
    private fun seen(jpeg: ByteArray, single: FloatArray): Float? {
        val exif = ExifInterface(jpeg.inputStream())
        val iso = @Suppress("DEPRECATION") exif.getAttributeInt(ExifInterface.TAG_ISO_SPEED_RATINGS, 0); if (iso <= 0) return null
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, size)
        val from = (kotlin.math.ln(maxOf(size.outWidth, size.outHeight) / 2000f) / kotlin.math.ln(2f)).coerceIn(0f, single.size - 1f)
        var s = 0f
        for (i in single.indices) s += single[i] * single[i] * (i + 1 - from).coerceIn(0f, 1f)
        return kotlin.math.sqrt(s / iso)
    }

    /** Cut and turned. [side] is about how long the short side gets; null is every pixel. */
    fun picture(id: String, side: Int?, untouched: Boolean = false): Bitmap? {
        val o = about(id)
        val clean = File(at(id), "clean.jpg")
        val jpeg = if (untouched || !clean.exists()) original(id) else clean.readBytes()
        return develop(Film(jpeg, o.getInt("turn"), o.getBoolean("mirror")).apply { stretch = o.optDouble("stretch", 1.0).toFloat() }, o.getDouble("aspect").toFloat(), side)
    }

    /** Always decided on the same small copy, whatever size is shown or saved. */
    private suspend fun judge(id: String): Recipe {
        synchronized(judged) { judged[id] }?.let { return it }
        val left = about(id).optJSONObject("made")?.optDouble("after")?.toFloat()
        val picture = picture(id, 600) ?: throw IOException("not readable")
        val people = faces?.invoke(smaller(picture, 600)).orEmpty()
        val k = 400f / maxOf(picture.width, picture.height)
        val small = Bitmap.createScaledBitmap(picture, (picture.width * k).toInt().coerceAtLeast(8), (picture.height * k).toInt().coerceAtLeast(8), true)
        val sight = LookBook.sight(BitmapPixels(small), people.isNotEmpty())
        return Finish.study(BitmapPixels(small), 0f, 0f, people, left ?: 0f).also { synchronized(judged) { judged[id] = it }; synchronized(sights) { sights[id] = sight } }
    }
    private val sights = object : LinkedHashMap<String, Sight>(16, .75f, true) { override fun removeEldestEntry(eldest: Map.Entry<String, Sight>) = size > 12 }

    /** Looks that suit a photo, best first. */
    suspend fun suits(frame: Frame): List<String> {
        val sight = synchronized(sights) { sights[frame.id] } ?: run { synchronized(judged) { judged.remove(frame.id) }; judge(frame.id); synchronized(sights) { sights[frame.id] } } ?: return emptyList()
        return LookBook.forPhoto(sight, Scene.of(frame.note.scene), Mood.of(frame.note.mood), table)
    }

    private fun cleaned(id: String) = File(at(id), "clean.jpg").exists()

    /** [every] pixel of it, or a smaller copy. What has been cleaned is not cleaned again. */
    private suspend fun study(id: String, picture: Bitmap, every: Boolean): Recipe = Finish.texture(BitmapPixels(picture)).let { (grain, crisp) ->
        val left = about(id).optJSONObject("made")?.optDouble("after")?.toFloat()
        if (left == null) judge(id).with(grain, crisp) else judge(id).with(if (every) left else minOf(left, grain), crisp, clean = true)
    }

    private fun clear(which: (Desk) -> Boolean) = synchronized(desks) { desks.removeAll { which(it) }; Unit }
    fun clear() = clear { true }

    /** The photo as it lies ready, in this size, or in the nearest other one if [any]. Null if it has to be [lay]ed out first. */
    fun ready(frame: Frame, side: Int, any: Boolean = false): Desk? = synchronized(desks) {
        val clean = cleaned(frame.id)
        val mine = desks.filter { it.id == frame.id && it.clean == clean && (it.auto == frame.edit.auto || !frame.edit.on) }
        mine.find { it.side == side } ?: if (any) mine.maxByOrNull { it.side } else null
    }

    /** Reads the photo and finishes it up to the Look. [quick] gets a small one first if only the strength of Auto changed. Null if it cannot be read, or if nobody waits for it any more. */
    suspend fun lay(frame: Frame, side: Int, alive: () -> Boolean = { true }, quick: (suspend (Desk) -> Unit)? = null): Desk? {
        ready(frame, side)?.let { return it }
        val old = synchronized(desks) { desks.find { it.id == frame.id && it.side == side && it.clean == cleaned(frame.id) } }
        val clean = cleaned(frame.id)
        val source = old?.source ?: picture(frame.id, side) ?: return null
        val recipe = old?.recipe ?: study(frame.id, source, false)
        fun desk(from: Bitmap): Desk {
            val made = Bitmap.createBitmap(from.width, from.height, Bitmap.Config.ARGB_8888)
            Finish.before(BitmapPixels(from, made), recipe, frame.edit, alive)
            return Desk(frame.id, side, from, recipe, frame.edit.auto, made, clean)
        }
        if (old != null && quick != null) quick(desk(smaller(source, QuickSide)))
        if (!alive()) return null
        val new = desk(source)
        if (!alive()) return null
        // Thumbnails are not kept. Of the sharpest size there is only one, as it takes a lot of memory.
        if (side > QuickSide) synchronized(desks) {
            desks.removeAll { it.id == frame.id && it.side == side || side > ScreenSide && it.side > ScreenSide }
            desks.addLast(new)
            while (desks.size > 3) desks.removeFirst()
        }
        return new
    }

    /** Every pixel, finished, and what was done. */
    suspend fun full(frame: Frame): Pair<Bitmap, List<Pair<String, String>>>? {
        clear { it.side > ScreenSide }
        val raw = picture(frame.id, null) ?: return null
        if (!frame.edit.on) return raw to emptyList()
        val recipe = study(frame.id, raw, true)
        val own = if (raw.isMutable && raw.config == Bitmap.Config.ARGB_8888) raw else raw.copy(Bitmap.Config.ARGB_8888, true).also { raw.recycle() }
        Finish.apply(BitmapPixels(own), recipe, frame.edit, table(frame.edit.look))
        return own to recipe.told(frame.edit)
    }

    companion object {
        private const val About = "about.json"
        private const val QuickSide = 360
        private const val ScreenSide = 1080

        fun smaller(b: Bitmap, side: Int): Bitmap {
            val k = side.toFloat() / minOf(b.width, b.height)
            return if (k >= 1) b else Bitmap.createScaledBitmap(b, (b.width * k).toInt().coerceAtLeast(1), (b.height * k).toInt().coerceAtLeast(1), true)
        }

        private fun write(e: Edit) = JSONObject().put("on", e.on).put("auto", e.auto.toDouble()).put("strength", e.strength.toDouble()).putOpt("look", e.look)
        private fun edit(o: JSONObject) = Edit(o.getBoolean("on"), o.getDouble("auto").toFloat(), o.text("look"), o.getDouble("strength").toFloat())
        private fun JSONObject.text(name: String) = if (isNull(name)) null else getString(name)
        private fun pairs(l: List<Pair<String, Any>>) = JSONArray().apply { l.forEach { (a, b) -> put(JSONArray().put(a).put(b)) } }
        private fun JSONObject.pairs(name: String) = optJSONArray(name)?.let { a -> (0 until a.length()).map { a.getJSONArray(it) } }.orEmpty()

        private fun write(f: Frame): JSONObject {
            val n = f.note
            val note = JSONObject().put("byItself", n.byItself).putOpt("service", n.service).put("phone", n.phone).putOpt("idea", n.idea).putOpt("reason", n.reason)
                .putOpt("score", n.score).put("parts", pairs(n.parts)).putOpt("wish", n.wish).putOpt("scene", n.scene).putOpt("mood", n.mood).put("zoom", n.zoom.toDouble()).putOpt("lens", n.lens).putOpt("way", n.way).put("outOf", n.outOf).put("merged", n.merged)
                .putOpt("shape", n.shape?.let { s -> JSONObject().put("stretch", s.stretch.toDouble()).putOpt("measured", s.measured?.toDouble()).put("remembered", s.remembered).putOpt("sizes", s.sizes) })
            return JSONObject().put("edit", write(f.edit)).put("note", note).putOpt("saved", f.saved?.toString()).putOpt("savedEdit", f.savedEdit?.let(::write))
                .put("width", f.width).put("height", f.height).put("steps", pairs(f.steps))
        }

        /** What came out of merging and cleaning is written down apart, so that a change of the photo's Look never overwrites it. */
        private fun Frame.known(o: JSONObject): Frame {
            val made = o.optJSONObject("made")
            val base = copy(raw = o.optBoolean("raw"), interrupted = o.optBoolean("saving"))
            return if (made == null) base else base.copy(
                note = note.copy(merged = made.getInt("merged"), left = made.getInt("left"), grain = made.getDouble("before").toFloat() to made.getDouble("after").toFloat()),
                width = if (width > 0 && saved != null) width else made.getInt("width"), height = if (height > 0 && saved != null) height else made.getInt("height"),
            )
        }

        private fun read(id: String, about: JSONObject): Frame {
            val o = about.getJSONObject("frame"); val n = o.getJSONObject("note")
            return Frame(
                id, edit(o.getJSONObject("edit")),
                Note(
                    n.getBoolean("byItself"), n.text("service"), n.getBoolean("phone"), n.text("idea"), n.text("reason"), if (n.isNull("score")) null else n.getInt("score"),
                    n.pairs("parts").map { it.getString(0) to it.getInt(1) }, n.text("wish"), n.getDouble("zoom").toFloat(), n.text("lens"), n.text("way"), n.getInt("outOf"), n.getInt("merged"), 0, null,
                    n.optJSONObject("shape")?.let { s -> Shape(s.getDouble("stretch").toFloat(), if (s.isNull("measured")) null else s.getDouble("measured").toFloat(), s.getBoolean("remembered"), s.text("sizes")) },
                    n.text("scene"), n.text("mood"),
                ),
                o.text("saved")?.let(Uri::parse), o.optJSONObject("savedEdit")?.let(::edit), o.optInt("width"), o.optInt("height"),
                o.pairs("steps").map { it.getString(0) to it.getString(1) },
            ).known(about)
        }
    }
}
