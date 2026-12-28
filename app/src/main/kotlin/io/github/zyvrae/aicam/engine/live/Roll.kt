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
import io.github.zyvrae.aicam.engine.Times
import io.github.zyvrae.aicam.engine.finish.Area
import io.github.zyvrae.aicam.engine.finish.Grade
import io.github.zyvrae.aicam.engine.finish.Done
import io.github.zyvrae.aicam.engine.finish.Edit
import io.github.zyvrae.aicam.engine.finish.Finish
import io.github.zyvrae.aicam.engine.finish.Lab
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
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Originals in the app's own storage, one folder each: `original.jpg` as the camera gave it, `more-1.jpg` and so on of the same
 * moment until it is saved, `screen.jpg` with all of them laid over each other in the size of a screen, `clean.jpg` with the same in full, and `about.json`. No other app can read them, and they are not part of any backup.
 */
class Roll(private val folder: File, private val table: (String?) -> Cube?, private val faces: (suspend (Bitmap) -> List<Float>)? = null, private val small: () -> Boolean = { false }) {
    var times: Times? = null
    /** Deleted ones. What is being done to them ends at the next chance. */
    private val gone: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    /** A photo being looked at. [made] is finished up to the Look, with [auto]; [small] is a quick copy of that. */
    class Desk(val id: String, val side: Int, val source: Bitmap, val recipe: Recipe, val auto: Float, val made: Bitmap, /** Made from the photo as it came, from its finished copy for the screen, or from the whole finished photo. */ val level: Int) {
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
        making = "new-$id"
        val draft = at("new-$id").apply { if (!mkdirs()) throw IOException("no folder") }
        try {
            File(draft, "original.jpg").writeBytes(film.jpeg)
            val frame = Frame(id, edit, note, raw = !note.sparks)
            File(draft, About).writeText(JSONObject().put("turn", film.turn).put("mirror", film.mirror).put("aspect", aspect.toDouble()).put("stretch", film.stretch.toDouble()).put("raw", frame.raw).put("frame", write(frame)).toString())
            if (!draft.renameTo(at(id))) throw IOException("not moved")
            return frame
        } catch (e: Exception) { draft.deleteRecursively(); throw e }
    }

    @Volatile private var making: String? = null

    private fun about(id: String) = JSONObject(File(at(id), About).readText())

    fun all(): List<Frame> {
        val names = folder.list().orEmpty()
        names.filter { it.startsWith("new-") && it != making || it.startsWith("gone-") }.forEach { at(it).deleteRecursively() }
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

    /** Gone at once, under another name. The files themselves are cleaned up after that, or at the next start. */
    fun forget(id: String) {
        gone += id
        val left = at("gone-$id")
        val moved = at(id).renameTo(left)
        clear { it.id == id }; synchronized(judged) { judged.remove(id) }
        (if (moved) left else at(id)).deleteRecursively()
    }

    /**
     * Its true shape became known only after it was put away. A photo that shows as much in either shape stays finished as it is. Another
     * one is finished again, from all photos of its moment as long as it is not saved.
     */
    fun reshape(frame: Frame, shape: Shape): Frame {
        val id = frame.id; var changed = false; var again = false
        write(id) { o ->
            val was = o.optDouble("stretch", 1.0).toFloat()
            changed = abs(was - shape.stretch) > .001f
            again = changed && !sameCut(id, o, was, shape.stretch)
            o.put("stretch", shape.stretch.toDouble())
            val made = o.optJSONObject("made")
            if (again) { if (made != null) o.put("raw", true); o.remove("made") }
            else if (changed && made != null) {
                // One side as the camera sent it, then as it should be.
                var w = made.getInt("width").toFloat(); var h = made.getInt("height").toFloat()
                if (was > 1) w *= was else h /= was
                if (shape.stretch > 1) w /= shape.stretch else h *= shape.stretch
                made.put("width", w.roundToInt()).put("height", h.roundToInt())
            }
            o.put("frame", write(frame.copy(note = frame.note.copy(shape = shape), savedEdit = frame.savedEdit.takeIf { !changed }, width = if (changed) 0 else frame.width, height = if (changed) 0 else frame.height)))
        }
        if (changed) {
            if (again) { File(at(id), "clean.jpg").delete(); File(at(id), Screen).delete() }
            clear { it.id == id }; synchronized(judged) { judged.remove(id) }; synchronized(sights) { sights.remove(id) }
        }
        return read(id, about(id))
    }

    /** Whether the photo takes the same part of the original in both shapes. */
    private fun sameCut(id: String, o: JSONObject, a: Float, b: Float): Boolean {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(File(at(id), "original.jpg").path, size)
        fun cut(s: Float) = region(size.outWidth, size.outHeight, Film(ByteArray(0), o.getInt("turn"), o.getBoolean("mirror")).apply { stretch = s }, o.getDouble("aspect").toFloat())
        return size.outWidth > 0 && cut(a) == cut(b)
    }

    /** Only the newest originals of saved photos stay. */
    fun tidy() = all().filter { it.saved != null }.drop(KeptOriginals).forEach { forget(it.id) }

    /** The first photo, or the one of the same moment that took its place. */
    private fun lead(id: String, o: JSONObject = about(id)) = o.optString("lead").takeIf { it.isNotEmpty() }?.let { File(at(id), it) }?.takeIf { it.exists() } ?: File(at(id), "original.jpg")
    fun original(id: String): ByteArray = lead(id).readBytes()

    /** Saved: only the original is still needed beside the finished photo. */
    fun slim(id: String) {
        if (about(id).optBoolean("raw")) return
        val lead = lead(id); val first = File(at(id), "original.jpg")
        if (lead.name != first.name) lead.renameTo(first)
        write(id) { it.remove("lead"); it.remove("stops") }
        more(id).forEach { it.delete() }
    }

    private fun more(id: String) = at(id).listFiles { f -> f.name.startsWith("more-") && f.name.endsWith(".jpg") }.orEmpty().sortedBy { it.name }

    /** More photos of the same moment. */
    fun add(id: String, more: List<More>) {
        more.forEachIndexed { i, m ->
            val part = File(at(id), "part.jpg").apply { writeBytes(m.jpeg) }
            if (!part.renameTo(File(at(id), "more-${i + 1}.jpg"))) throw IOException("not moved")
        }
        write(id) { o -> o.put("stops", JSONArray(listOf(0.0) + more.map { it.stops.toDouble() })) }
    }

    // What one more photo costs on this phone, and everything else, in milliseconds.
    @Volatile private var each = 0f
    @Volatile private var rest = 0f
    /** As many photos as this phone can make one of in good time. Never fewer than three, as that is what takes the grain out: the screen has its copy long before. */
    fun most(dim: Boolean): Int = (if (dim) 8 else 6).let { top -> if (each <= 0f) top else (1 + (((if (dim) Times.DimWorkMs else Times.WorkMs) - rest) / each).toInt()).coerceIn(3, top) }

    /** The photos of one moment, the one to build on first. */
    private fun moment(id: String, o: JSONObject): List<Pair<File, Float>> {
        val stops = o.optJSONArray("stops")
        fun File.number() = name.removePrefix("more-").removeSuffix(".jpg").toIntOrNull() ?: 0
        val all = (listOf(File(at(id), "original.jpg")) + more(id)).map { it to (stops?.optDouble(it.number(), 0.0)?.toFloat() ?: 0f) }
        val light = all.filter { it.second == 0f }
        val base = o.optString("lead").takeIf { it.isNotEmpty() }?.let { n -> light.find { it.first.name == n } } ?: light[steadier(light.map { it.first.readBytes() })]
        // All that were taken: how many this phone can manage was asked before. Those with other light come last.
        return listOf(base) + (light - base) + (all - light.toSet())
    }

    private fun work(id: String, o: JSONObject, photos: List<Pair<File, Float>>, screen: Boolean, spent: (String, Long) -> Unit) = developed(
        Film(photos[0].first.readBytes(), o.getInt("turn"), o.getBoolean("mirror")).apply { stretch = o.optDouble("stretch", 1.0).toFloat() }, o.getDouble("aspect").toFloat(),
        photos.drop(1).map { More(it.first.readBytes(), it.second) }, small(), if (screen) ReviewSide else null, { id !in gone }, spent, dark(o), natural(),
    )

    /** The same as [develop], but only as large as it is shown right after the press, which takes a tenth of the time. False if there is nothing to win. */
    fun preview(frame: Frame): Boolean {
        val id = frame.id; val o = about(id); val tries = o.optInt("tries")
        if (!o.optBoolean("raw") || level(id) > 0 || tries > 0) return false
        // Should this end the app, it counts as a try.
        write(id) { it.put("tries", 1) }
        val photos = moment(id, o)
        val noise = grainOf(photos[0].first.readBytes())
        val made = work(id, o, photos, true) { _, _ -> }
        if (id in gone) return false
        if (made != null) File(at(id), "screen.part").apply { writeBytes(made.first) }.let { if (!it.renameTo(File(at(id), Screen))) throw IOException("not moved") }
        write(id) { n -> n.put("tries", 0); if (photos[0].first.name != "original.jpg") n.put("lead", photos[0].first.name); made?.second?.first?.let { d -> n.put("near", d.after.toDouble()); noise?.let { g -> n.put("noise", g.toDouble()).put("many", d.merged) } } }
        clear { it.id == id }; synchronized(judged) { judged.remove(id) }; synchronized(sights) { sights.remove(id) }
        return made != null
    }

    /** Lays the photos of one moment over each other and cleans the result, once. */
    fun develop(frame: Frame): Finished {
        val id = frame.id
        val o = about(id)
        if (!o.optBoolean("raw")) return Finished(frame.known(o))
        // If this ended the app twice, the phone cannot do it, and the photo stays as the camera gave it.
        val tries = o.optInt("tries")
        write(id) { it.put("tries", tries + 1) }
        var base: File? = null
        var result: Pair<ByteArray, Pair<Done, Size>>? = null
        if (tries < 2) {
            val start = System.nanoTime()
            val photos = moment(id, o); base = photos[0].first
            var merging = 0L
            result = work(id, o, photos, false) { step, ms -> times?.note(step, ms); if (step == "merge") merging += ms }
            if (id in gone) return Finished(frame)
            if (result != null) {
                val all = (System.nanoTime() - start) / 1_000_000f
                if (photos.size > 1 && merging > 0) each = (merging.toFloat() / (photos.size - 1)).let { if (each == 0f) it else each * .6f + it * .4f }
                rest = (all - merging).let { if (rest == 0f) it else rest * .6f + it * .4f }
                times?.note(Times.Work, all.toLong())
                File(at(id), "clean.part").apply { writeBytes(result.first) }.let { if (!it.renameTo(File(at(id), "clean.jpg"))) throw IOException("not moved") }
            }
        }
        // What the screen shows already stays as it is: the same light and colours.
        val shown = File(at(id), Screen).exists() && result != null
        write(id) { n ->
            listOf("raw", "tries", "near").forEach(n::remove)
            // The photo it is built on is the original from now on.
            if (result != null && base != null && base.name != "original.jpg") n.put("lead", base.name)
            result?.second?.let { (d, size) -> if (!n.has("many")) grainOf(File(at(id), "original.jpg").readBytes())?.let { g -> n.put("noise", g.toDouble()).put("many", d.merged) }; n.put("made", JSONObject().put("merged", d.merged).put("left", d.left).put("steps", d.told).put("before", d.before.toDouble()).put("after", d.after.toDouble()).put("width", size.width).put("height", size.height)) }
        }
        if (result != null) File(at(id), Screen).delete()
        if (!shown) { synchronized(judged) { judged.remove(id) }; synchronized(sights) { sights.remove(id) } }
        return Finished(frame.known(about(id)))
    }

    /** Taken in little light. */
    private fun dark(o: JSONObject) = o.optJSONObject("frame")?.optJSONObject("note")?.optBoolean("dark") == true
    /** The user's choice for "Clean": a trace of grain stays. */
    var natural: () -> Boolean = { false }

    private fun level(id: String) = if (File(at(id), "clean.jpg").exists()) 2 else if (File(at(id), Screen).exists()) 1 else 0
    /** How much the grain of one photo, by how many were merged, asks for care with brightening in little light. The same for every copy, so nothing changes its light when the finished one arrives. */
    private fun strain(id: String): Float {
        val o = about(id); if (!o.has("noise") || o.optJSONObject("frame")?.optJSONObject("note")?.optBoolean("dark") != true) return 0f
        return o.getDouble("noise").toFloat() / kotlin.math.sqrt(o.optInt("many", 1).coerceAtLeast(1).toFloat())
    }

    /** What was left of the grain in the copy [picture] takes. */
    private fun left(id: String): Float? = about(id).let { o -> (o.optJSONObject("made")?.optDouble("after") ?: o.optDouble("near").takeIf { !it.isNaN() && level(id) == 1 })?.toFloat() }

    /** Cut and turned. [side] is about how long the short side gets; null is every pixel. */
    fun picture(id: String, side: Int?, untouched: Boolean = false): Bitmap? {
        val o = about(id)
        val jpeg = when (if (untouched) 0 else level(id)) {
            2 -> File(at(id), "clean.jpg").readBytes()
            1 -> if (side != null && side <= ScreenSide) File(at(id), Screen).readBytes() else original(id)
            else -> original(id)
        }
        return develop(Film(jpeg, o.getInt("turn"), o.getBoolean("mirror")).apply { stretch = o.optDouble("stretch", 1.0).toFloat() }, o.getDouble("aspect").toFloat(), side)
    }

    /** Always decided on the same small copy, whatever size is shown or saved. */
    private suspend fun judge(id: String): Recipe {
        synchronized(judged) { judged[id] }?.let { return it }
        val left = left(id)
        val picture = picture(id, 600) ?: throw IOException("not readable")
        val people = faces?.invoke(smaller(picture, 600)).orEmpty()
        val k = 400f / maxOf(picture.width, picture.height)
        val small = Bitmap.createScaledBitmap(picture, (picture.width * k).toInt().coerceAtLeast(8), (picture.height * k).toInt().coerceAtLeast(8), true)
        val sight = LookBook.sight(BitmapPixels(small), people.isNotEmpty())
        val sparks = about(id).optJSONObject("frame")?.optJSONObject("note")?.optString("party") == "Fireworks"
        return (if (sparks) Finish.sparks(BitmapPixels(small)) else Finish.study(BitmapPixels(small), 0f, 0f, people, left ?: 0f, strain(id))).also { synchronized(judged) { judged[id] = it }; synchronized(sights) { sights[id] = sight } }
    }
    private val sights = object : LinkedHashMap<String, Sight>(16, .75f, true) { override fun removeEldestEntry(eldest: Map.Entry<String, Sight>) = size > 12 }

    suspend fun sight(frame: Frame): Sight? = synchronized(sights) { sights[frame.id] } ?: run { synchronized(judged) { judged.remove(frame.id) }; judge(frame.id); synchronized(sights) { sights[frame.id] } }

    /** Looks that suit a photo, best first. */
    suspend fun suits(frame: Frame): List<String> {
        val sight = sight(frame) ?: return emptyList()
        return LookBook.forPhoto(sight, Scene.of(frame.note.scene), Mood.of(frame.note.mood), table)
    }

    /** [every] pixel of it, or a smaller copy. What has been cleaned is not cleaned again. */
    private suspend fun study(id: String, picture: Bitmap, every: Boolean): Recipe = Finish.texture(BitmapPixels(picture)).let { (grain, crisp) ->
        val left = left(id)
        if (left == null) judge(id).with(grain, crisp) else judge(id).with(if (every) left else minOf(left, grain), crisp, clean = true, strain = strain(id))
    }

    private fun clear(which: (Desk) -> Boolean) = synchronized(desks) { desks.removeAll { which(it) }; Unit }
    fun clear() = clear { true }

    /** The photo as it lies ready, in this size, or in the nearest other one if [any]. Null if it has to be [lay]ed out first. */
    fun ready(frame: Frame, side: Int, any: Boolean = false): Desk? = synchronized(desks) {
        val level = level(frame.id)
        val mine = desks.filter { it.id == frame.id && it.level == level && (it.auto == frame.edit.auto || !frame.edit.on) }
        mine.find { it.side == side } ?: if (any) mine.maxByOrNull { it.side } else null
    }

    /** Reads the photo and finishes it up to the Look. [quick] gets a small one first if only the strength of Auto changed. Null if it cannot be read, or if nobody waits for it any more. */
    suspend fun lay(frame: Frame, side: Int, alive: () -> Boolean = { true }, quick: (suspend (Desk) -> Unit)? = null): Desk? {
        ready(frame, side)?.let { return it }
        val old = synchronized(desks) { desks.find { it.id == frame.id && it.side == side && it.level == level(frame.id) } }
        val level = level(frame.id)
        val source = old?.source ?: picture(frame.id, side)?.let { b ->
            // Not merged yet, and grainy: even the quick picture is cleaned, by itself.
            val o = about(frame.id)
            if (level > 0 || side <= QuickSide || !o.optBoolean("raw") || !dark(o)) b
            else (if (b.isMutable && b.config == Bitmap.Config.ARGB_8888) b else b.copy(Bitmap.Config.ARGB_8888, true)).also { Lab.develop(BitmapPixels(it), emptyList(), 1f, alive, strong = true, natural = natural()) }
        } ?: return null
        val recipe = old?.recipe ?: study(frame.id, source, false)
        fun desk(from: Bitmap): Desk {
            val made = Bitmap.createBitmap(from.width, from.height, Bitmap.Config.ARGB_8888)
            Finish.before(BitmapPixels(from, made), recipe, frame.edit, alive)
            return Desk(frame.id, side, from, recipe, frame.edit.auto, made, level)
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
        private const val Screen = "screen.jpg"
        private const val QuickSide = 360
        /** Short side of `screen.jpg`: as large as the photo is shown right after it was taken. */
        internal const val ReviewSide = 720
        private const val ScreenSide = 1080

        fun smaller(b: Bitmap, side: Int): Bitmap {
            val k = side.toFloat() / minOf(b.width, b.height)
            return if (k >= 1) b else Bitmap.createScaledBitmap(b, (b.width * k).toInt().coerceAtLeast(1), (b.height * k).toInt().coerceAtLeast(1), true)
        }

        private fun write(e: Edit) = JSONObject().put("on", e.on).put("auto", e.auto.toDouble()).put("strength", e.strength.toDouble()).putOpt("look", e.look).putOpt("grade", e.grade?.toString())
            .putOpt("areas", e.areas.takeIf { it.isNotEmpty() }?.let { all -> org.json.JSONArray(all.map { a -> JSONObject().put("kind", a.kind.name).put("grade", a.grade.toString()).put("size", a.size.toDouble()).put("strokes", org.json.JSONArray(a.strokes.map { it.joinToString(" ") })) }) })
        private fun edit(o: JSONObject) = Edit(o.getBoolean("on"), o.getDouble("auto").toFloat(), o.text("look"), o.getDouble("strength").toFloat(), o.optString("grade").takeIf { it.isNotEmpty() }?.let(Grade::of),
            o.optJSONArray("areas")?.let { l -> (0 until l.length()).mapNotNull { i -> l.optJSONObject(i)?.let { a -> val s = a.optJSONArray("strokes"); Area.Kind.entries.find { it.name == a.optString("kind") }?.let { k -> Area(k, Grade.of(a.optString("grade")) ?: Grade(), (0 until (s?.length() ?: 0)).map { n -> s!!.optString(n).split(' ').mapNotNull(String::toFloatOrNull) }, a.optDouble("size", .12).toFloat()) } } } }.orEmpty())
        private fun JSONObject.text(name: String) = if (isNull(name)) null else getString(name)
        private fun pairs(l: List<Pair<String, Any>>) = JSONArray().apply { l.forEach { (a, b) -> put(JSONArray().put(a).put(b)) } }
        private fun JSONObject.pairs(name: String) = optJSONArray(name)?.let { a -> (0 until a.length()).map { a.getJSONArray(it) } }.orEmpty()

        private fun write(f: Frame): JSONObject {
            val n = f.note
            val note = JSONObject().put("byItself", n.byItself).putOpt("service", n.service).put("phone", n.phone).putOpt("idea", n.idea).putOpt("reason", n.reason)
                .putOpt("score", n.score).put("parts", pairs(n.parts)).putOpt("wish", n.wish).putOpt("scene", n.scene).put("upright", n.upright).put("dark", n.dark).putOpt("party", n.party).putOpt("mood", n.mood).put("zoom", n.zoom.toDouble()).putOpt("lens", n.lens).putOpt("way", n.way).put("outOf", n.outOf).put("merged", n.merged)
                .putOpt("shape", n.shape?.let { s -> JSONObject().put("stretch", s.stretch.toDouble()).putOpt("measured", s.measured?.toDouble()).put("remembered", s.remembered).putOpt("sizes", s.sizes).putOpt("from", s.from).put("waits", s.waits).put("chosen", s.chosen) })
            return JSONObject().put("edit", write(f.edit)).put("note", note).putOpt("saved", f.saved?.toString()).putOpt("savedEdit", f.savedEdit?.let(::write))
                .put("width", f.width).put("height", f.height).put("steps", pairs(f.steps))
        }

        /** What came out of merging and cleaning is written down apart, so that a change of the photo's Look never overwrites it. */
        private fun Frame.known(o: JSONObject): Frame {
            val made = o.optJSONObject("made")
            val base = copy(raw = o.optBoolean("raw"), interrupted = o.optBoolean("saving"))
            return if (made == null) base else base.copy(
                note = note.copy(merged = made.getInt("merged"), left = made.getInt("left"), grain = made.getDouble("before").toFloat() to made.getDouble("after").toFloat(), work = made.optString("steps").ifEmpty { null }),
                width = if (width > 0 && saved != null) width else made.getInt("width"), height = if (height > 0 && saved != null) height else made.getInt("height"),
            )
        }

        /** What builds before 10 wrote down may blame the wrong picture, so only the shape the photo has now is taken from it. */
        private fun shape(s: JSONObject): Shape {
            val now = s.getDouble("stretch").toFloat()
            if (!s.has("chosen")) return s.text("waits").let { w -> Shape(now, sizes = s.text("sizes"), from = w?.removeSuffix("|u"), waits = w != null) }
            return Shape(now, if (s.isNull("measured")) null else s.getDouble("measured").toFloat(), s.getBoolean("remembered"), s.text("sizes"), s.text("from"), s.getBoolean("waits"), s.getBoolean("chosen"))
        }

        private fun read(id: String, about: JSONObject): Frame {
            val o = about.getJSONObject("frame"); val n = o.getJSONObject("note")
            return Frame(
                id, edit(o.getJSONObject("edit")),
                Note(
                    n.getBoolean("byItself"), n.text("service"), n.getBoolean("phone"), n.text("idea"), n.text("reason"), if (n.isNull("score")) null else n.getInt("score"),
                    n.pairs("parts").map { it.getString(0) to it.getInt(1) }, n.text("wish"), n.getDouble("zoom").toFloat(), n.text("lens"), n.text("way"), n.getInt("outOf"), n.getInt("merged"), 0, null,
                    n.optJSONObject("shape")?.let(::shape),
                    n.text("scene"), n.text("mood"), n.optBoolean("upright", true), dark = n.optBoolean("dark"), party = n.text("party"),
                ),
                o.text("saved")?.let(Uri::parse), o.optJSONObject("savedEdit")?.let(::edit), o.optInt("width"), o.optInt("height"),
                o.pairs("steps").map { it.getString(0) to it.getString(1) },
            ).known(about)
        }
    }
}
