package io.github.zyvrae.aicam

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import io.github.zyvrae.aicam.coach.CoachTarget
import io.github.zyvrae.aicam.coach.Framings
import io.github.zyvrae.aicam.coach.Interest
import io.github.zyvrae.aicam.coach.Kind
import io.github.zyvrae.aicam.coach.SameView
import io.github.zyvrae.aicam.coach.Thing
import io.github.zyvrae.aicam.engine.live.BitmapPixels
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class FramingsTest {
    private fun idea(l: Float, t: Float, r: Float, b: Float, kind: Kind, name: String = "It", facing: Int = 0) = CoachTarget(.5f, .5f, 1f, name, null, good = true, thing = Thing(l, t, r, b, kind, facing))
    private fun CoachTarget.box() = listOf(x - .5f / zoom, y - .5f / zoom, x + .5f / zoom, y + .5f / zoom)

    @Test fun `a small subject at the side is framed closer, whole, and away from the edge`() {
        for (kind in listOf(Kind.Thing, Kind.Animal, Kind.Food, Kind.Person)) {
            val best = Framings.best(listOf(idea(.7f, .6f, .9f, .8f, kind)), emptyList(), .75f, 4f, null)
            val (l, t, r, b) = best[0].box()
            assertTrue("$kind ${best[0]}", best[0].own && !best[0].good && best[0].zoom > 1.8f && l < .69f && t < .59f && r > .91f && b > .81f && l >= 0 && t >= 0 && r <= 1.001f && b <= 1.001f)
        }
        // The camera cannot go closer without spoiling the photo.
        assertTrue(Framings.best(listOf(idea(.7f, .6f, .9f, .8f, Kind.Thing)), emptyList(), .75f, 2f, null).all { it.zoom <= 2.001f })
        assertTrue(Framings.best(listOf(idea(.7f, .6f, .9f, .8f, Kind.Thing)), emptyList(), .75f, 1f, null).single().good)
    }

    @Test fun `a view that is best already stays, and says so`() {
        val best = Framings.best(listOf(idea(.2f, .15f, .8f, .85f, Kind.Person)), emptyList(), .75f, 4f, null)
        assertTrue(best[0].good); assertEquals(1f, best[0].zoom)
    }

    @Test fun `the phone alone always has an answer, also where nothing stands out`() {
        /** Texture everywhere, more of it in one part. */
        fun map(strong: Float, x: Float = .7f, y: Float = .6f): Interest {
            val r = java.util.Random(4); val b = Bitmap.createBitmap(192, 256, Bitmap.Config.ARGB_8888)
            for (v in 0 until 256) for (u in 0 until 192) { val near = kotlin.math.abs(u / 192f - x) < .28f && kotlin.math.abs(v / 256f - y) < .28f; val c = (120 + r.nextGaussian() * if (near) 10 * strong else 10f).toInt().coerceIn(0, 255); b.setPixel(u, v, android.graphics.Color.rgb(c, c, c)) }
            return Interest.of(BitmapPixels(b))
        }
        val busy = Framings.alone(emptyList(), .75f, 4f, map(2.5f))
        assertTrue("$busy", busy[0].let { !it.good && it.zoom > 1.1f && it.x > .5f && it.y > .5f && it.own && it.subject == null })
        for (m in listOf(map(1f), null)) assertTrue(Framings.alone(emptyList(), .75f, 4f, m).single().good)
        assertTrue("without zoom", Framings.alone(emptyList(), .75f, 1f, map(2.5f)).isNotEmpty())
        if (PictureSet.folder == null) return
        // How often it only says "stay" on real pictures without people.
        val all = PictureSet.entries.filterIndexed { i, _ -> i % 5 == 0 }.map { BitmapFactory.decodeFile(it.file.path) }
        val own = all.map { b -> val k = 256f / maxOf(b.width, b.height); Framings.alone(emptyList(), b.width / b.height.toFloat(), 3f, Interest.of(BitmapPixels(Bitmap.createScaledBitmap(b, (b.width * k).toInt(), (b.height * k).toInt(), true)))) }
        println("report own framing: ${own.count { !it[0].good }} of ${own.size} a framing, the others say stay")
        assertTrue(own.none { it.isEmpty() })
    }

    @Test fun `room lies where the subject looks`() {
        fun middle(facing: Int) = Framings.best(listOf(idea(.45f, .4f, .55f, .6f, Kind.Animal, facing = facing)), emptyList(), .75f, 4f, null)[0].let { (.5f - it.box()[0]) * it.zoom }
        assertTrue("${middle(-1)} ${middle(1)}", middle(-1) > .43f && middle(1) < .57f)
    }

    @Test fun `no head is cut, and ideas differ clearly`() {
        val faces = listOf(face(.3f, .3f, .12f), face(.6f, .32f, .12f, id = 2))
        val all = Framings.best(listOf(idea(.15f, .2f, .75f, .8f, Kind.Group, "Two friends"), idea(.62f, .3f, .8f, .5f, Kind.Thing, "A cup")), faces, .75f, 3f, null)
        all.filter { !it.good }.forEach { i -> val (l, t, r, b) = i.box(); faces.forEach { f -> val out = f.right < l || f.left > r || f.bottom < t || f.top > b; assertTrue("$i", out || f.left >= l && f.right <= r && f.top >= t && f.bottom <= b) } }
        assertEquals("no name twice", all.size, all.map { it.subject }.toSet().size)
    }

    @Test fun `what was tapped stays first, and ideas without a place stay as they came`() {
        val tapped = idea(.1f, .1f, .2f, .2f, Kind.Thing, "Tapped"); val other = idea(.5f, .5f, .8f, .8f, Kind.Animal, "Cat")
        assertEquals("Tapped", Framings.best(listOf(tapped, other), emptyList(), .75f, 4f, null, asked = true)[0].subject)
        val old = listOf(CoachTarget(.4f, .4f, 1.5f, "Old", null)); assertEquals(old, Framings.best(old, emptyList(), .75f, 4f, null))
    }

    @Test fun `the same view is known again, another one is not`() {
        val folder = PictureSet.folder; assumeTrue(folder != null)
        fun view(b: Bitmap, dx: Float = 0f, dy: Float = 0f, light: Float = 1f): SameView {
            val w = (b.width * .85f).toInt(); val h = (b.height * .85f).toInt()
            val c = Bitmap.createScaledBitmap(Bitmap.createBitmap(b, (b.width * (.07f + dx)).toInt(), (b.height * (.07f + dy)).toInt(), w, h), w * 256 / maxOf(w, h), h * 256 / maxOf(w, h), true).copy(Bitmap.Config.ARGB_8888, true)
            if (light != 1f) for (y in 0 until c.height) for (x in 0 until c.width) { val (r, g, q) = listOf(16, 8, 0).map { s -> ((c.getPixel(x, y) shr s and 255) * light).toInt().coerceIn(0, 255) }; c.setPixel(x, y, android.graphics.Color.rgb(r, g, q)) }
            return SameView.of(BitmapPixels(c))
        }
        val some = PictureSet.entries.filterIndexed { i, _ -> i % 6 == 0 }.map { BitmapFactory.decodeFile(it.file.path) }
        val still = some.count { view(it) like view(it, .008f, -.008f, .93f) }; val turned = some.count { view(it) like view(it, .07f, .07f) }
        val others = some.zipWithNext().count { (a, b) -> view(a) like view(b) }
        println("report same view: held still ${still} of ${some.size}, turned by a twelfth taken for the same $turned, other scenes taken for the same $others")
        assertTrue(still >= some.size * .85 && turned <= some.size * .15); assertEquals(0, others)
    }

    /** Real answers kept with the private pictures: one reply of the Worker on each line, with "id" and "faces". Shows what the phone makes of each. */
    @Test fun `report on real answers`() {
        val folder = File(System.getProperty("aicam.pictures").orEmpty())
        val answers = File(folder, "answers.txt"); assumeTrue(answers.exists())
        val out = JSONObject()
        for (line in answers.readLines()) {
            val a = JSONObject(line); val id = a.getString("id")
            val b = File(folder, "$id.jpg").takeIf { it.isFile }?.let { BitmapFactory.decodeFile(it.path) } ?: continue
            val faces = a.getJSONArray("faces").let { l -> List(l.length()) { i -> l.getJSONArray(i).let { f -> face((f.getDouble(0) + f.getDouble(2)).toFloat() / 2, (f.getDouble(1) + f.getDouble(3)).toFloat() / 2, (f.getDouble(3) - f.getDouble(1)).toFloat(), id = i).copy(left = f.getDouble(0).toFloat(), right = f.getDouble(2).toFloat()) } } }
            val said = a.getJSONArray("ideas"); val more = a.getJSONObject("test").getJSONArray("ideas")
            val ideas = List(said.length()) { i ->
                val c = said.getJSONObject(i).getJSONObject("crop"); val z = said.getJSONObject(i).getDouble("zoom").toFloat(); val t = more.getJSONObject(i); val box = t.getJSONArray("box")
                fun at(n: Int) = (box.getDouble(n) / 1000).toFloat()
                CoachTarget((c.getDouble("x") + c.getDouble("width") / 2).toFloat(), (c.getDouble("y") + c.getDouble("height") / 2).toFloat(), z, said.getJSONObject(i).getString("subject"), null, said.getJSONObject(i).getBoolean("already_good"),
                    thing = Thing(at(0), at(1), at(2), at(3), Kind.of(t.getString("kind"))!!, when (t.getString("facing")) { "left" -> -1; "right" -> 1; else -> 0 }))
            }
            val map = Interest.of(BitmapPixels(b))
            val best = Framings.best(ideas, faces, b.width.toFloat() / b.height, 2f, map)
            out.put(id, JSONArray(best.map { JSONObject().put("name", it.subject).put("x", it.x - .5 / it.zoom).put("y", it.y - .5 / it.zoom).put("size", 1.0 / it.zoom).put("good", it.good).put("own", it.own) }))
            println("report ${id.take(6)} " + best.joinToString(" | ") { "${it.subject} ${if (it.good) "view" else "%.1fx".format(it.zoom)}${if (it.own) " own" else ""}" } + " || view ${ideas[0].thing!!.let { t -> Framings.score(0f, 0f, 1f, t, map).toInt() }}")
        }
        File("build/framings.json").writeText(out.toString())
    }
}
