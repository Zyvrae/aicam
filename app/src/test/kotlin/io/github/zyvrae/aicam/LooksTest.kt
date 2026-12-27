package io.github.zyvrae.aicam

import io.github.zyvrae.aicam.engine.finish.ArrayPixels
import io.github.zyvrae.aicam.engine.finish.CubeFile
import io.github.zyvrae.aicam.engine.finish.CubeRead
import io.github.zyvrae.aicam.engine.finish.LookBook
import io.github.zyvrae.aicam.engine.finish.Looks
import io.github.zyvrae.aicam.engine.finish.Mood
import io.github.zyvrae.aicam.engine.finish.Scene
import io.github.zyvrae.aicam.engine.finish.Sight
import io.github.zyvrae.aicam.engine.live.OwnLooks
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class LooksTest {
    private val looks = Looks(File(PictureSet.root, "app/src/main/assets/looks.bin").readBytes())
    private fun file(side: Int, head: String = "TITLE \"Beach day\"\n# made by me\n", points: Int = side * side * side, size: String = "LUT_3D_SIZE $side\n") = buildString {
        append(head); append(size)
        for (i in 0 until points) append("${i % side / (side - 1f)} ${i / side % side / (side - 1f)} ${i / side / side / (side - 1f)}\n")
    }
    private fun read(text: String) = CubeFile.read(text.byteInputStream())
    private fun why(text: String) = (read(text) as CubeRead.Broken).why

    @Test fun `fifty looks in ten groups, named as the script writes them`() {
        assertEquals(50, LookBook.Names.toSet().size); assertEquals(10, LookBook.Groups.size)
        assertTrue(LookBook.Names.containsAll(listOf("Chalk", "Monsoon", "Kulfi", "Brass", "Night bus", "Pepper", "Tarmac", "Verandah", "Neon", "Slate")))
        val script = File(PictureSet.root, "scripts/looks.py").readText()
        assertEquals("the file has the script's order", LookBook.Names, Regex("\n        \"([^\"]+)\": dict").findAll(script).map { it.groupValues[1] }.toList())
        assertEquals(LookBook.Groups.map { it.first }, Regex("\n    \"([^\"]+)\": \\{").findAll(script).map { it.groupValues[1] }.toList())
        LookBook.Names.forEach { assertNotNull(it, looks.table(it)) }
        assertNull(looks.table("Beach day"))
    }

    @Test fun `five that suit, and skin stays skin`() {
        fun best(s: Sight, scene: Scene? = null, mood: Mood? = null) = LookBook.forPhoto(s, scene, mood, looks::table)
        val day = Sight(.5f, .7f, .35f, .1f, .3f, .2f, night = false, people = false)
        val night = Sight(.08f, .6f, .4f, .05f, .5f, .1f, night = true, people = false)
        val friends = Sight(.45f, .75f, .3f, .1f, .5f, .1f, night = false, people = true)
        val woods = Sight(.4f, .6f, .4f, .6f, .1f, .1f, night = false, people = false)
        fun group(name: String) = LookBook.Groups.first { name in it.second }.first
        for (s in listOf(day, night, friends, woods)) best(s).let { l -> println("report looks $l"); assertEquals(5, l.toSet().size); assertTrue(l.groupBy(::group).values.all { it.size <= 2 }) }
        assertEquals("Night", group(best(night).first())); assertEquals("Nature", group(best(woods).first()))
        assertTrue("Neon" !in best(friends) && best(friends).none { group(it) == "Vivid" })
        assertEquals("a scan's word counts more than the colours", "Food", group(best(woods, Scene.Food, Mood.Warm).first()))
        assertTrue(best(day, Scene.Thing, Mood.Dramatic).any { group(it) == "Black and white" })
        val grass = ArrayPixels(40, 30).also { p -> p.all.fill(-0x1000000 or (70 shl 16) or (140 shl 8) or 50) }
        assertTrue(LookBook.sight(grass, false).let { it.green == 1f && !it.night })
    }

    @Test fun `a cube file is read, whatever its size`() {
        for (side in listOf(17, 33, 65)) {
            val r = read(file(side)) as CubeRead.Fine
            assertEquals("Beach day", r.title); assertEquals(side, r.cube.side)
            assertArrayEquals(floatArrayOf(1 / (side - 1f), 0f, 0f), r.cube.values.copyOfRange(3, 6), 1e-6f)
        }
        // Windows line ends, tabs, a byte order mark, a range that says nothing new, words of other programs.
        val odd = "\uFEFF" + file(17, "DOMAIN_MIN 0.0 0.0 0.0\nDOMAIN_MAX 1 1 1\nSOMETHING else\n").replace(" 0.0\n", "\t0.0\n").replace("\n", "\r\n")
        assertTrue(read(odd) is CubeRead.Fine)
    }

    @Test fun `a broken cube file says what is wrong`() {
        assertEquals("This file stops too early. 100 of 4913 colours are there.", why(file(17, points = 100)))
        assertEquals("This file has more colours than it says.", why(file(17, points = 4914)))
        assertEquals("This table has 9 points on each side. It needs 17 to 65.", why(file(9)))
        assertEquals("This table has 128 points on each side. It needs 17 to 65.", why("LUT_3D_SIZE 128\n"))
        assertEquals("Line 5 of this file is broken.", why("LUT_3D_SIZE 17\n0 0 0\n0 0 0\n0 0 0\n0 zero 0\n"))
        assertEquals("Line 2 of this file is broken.", why("LUT_3D_SIZE 17\n0 NaN 0\n"))
        assertTrue("brightness curves" in why("LUT_1D_SIZE 1024\n0 0 0\n"))
        assertTrue("another range" in why(file(17, "DOMAIN_MAX 100 100 100\n")))
        for (t in listOf("", "hello", "0 0 0\n", "\u0000\u0001PNG".repeat(900))) assertEquals("This is not a .cube file.", why(t))
        assertEquals("This table turns everything into one colour.", why("LUT_3D_SIZE 17\n" + ".5 .5 .5\n".repeat(4913)))
    }

    @Test fun `own looks stay, get names of their own, and photos keep theirs`() {
        val folder = Files.createTempDirectory("looks").toFile()
        val own = OwnLooks(folder)
        assertEquals("Beach day" to null, own.add(file(17).byteInputStream(), "x.cube"))
        assertEquals("Beach day 2" to null, own.add(file(33).byteInputStream(), "x.cube"))
        assertEquals("Neon 2" to null, own.add(file(17, "").byteInputStream(), "neon.cube").let { it.first!!.replaceFirstChar(Char::uppercase) to it.second })
        assertEquals("nothing is kept of a broken one", null, own.add("LUT_3D_SIZE 17".byteInputStream(), "x.cube").first)
        val again = OwnLooks(folder)
        assertEquals(setOf("Beach day", "Beach day 2", "neon 2"), again.names().toSet())
        assertEquals(33, again.table("Beach day 2")!!.side)
        assertArrayEquals((read(file(17)) as CubeRead.Fine).cube.values, again.table("Beach day")!!.values, 1e-4f)
        again.remove("Beach day")
        assertEquals(setOf("Beach day 2", "neon 2"), OwnLooks(folder).names().toSet())
        assertNotNull("a photo may still use it", OwnLooks(folder).table("Beach day"))
    }
}
