package io.github.zyvrae.aicam.engine.finish

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** What a scan can say a picture shows, and how it feels. The names are the Worker's. */
enum class Scene { People, Food, Nature, City, Night, Home, Animal, Thing;
    companion object { fun of(name: String?) = entries.find { it.name.equals(name, true) } } }
enum class Mood { Calm, Cheerful, Warm, Cool, Nostalgic, Dramatic;
    companion object { fun of(name: String?) = entries.find { it.name.equals(name, true) } } }

/** What this phone sees in a photo by itself, from a small copy. Shares and amounts from 0 to 1. */
class Sight(val middle: Float, val spread: Float, val vivid: Float, val green: Float, val warm: Float, val blue: Float, val night: Boolean, val people: Boolean)

/** Our 50 Looks in groups, and which of them suit a photo. Works without the internet. */
object LookBook {
    val Groups = listOf(
        "People" to listOf("Verandah", "Muslin", "Courtyard", "Window seat", "Sari"),
        "Food" to listOf("Kulfi", "Tiffin", "Basil", "Jaggery", "Lime soda"),
        "Nature" to listOf("Monsoon", "Fern", "Paddy", "Backwater", "Dry grass"),
        "Night" to listOf("Night bus", "Lantern", "Midnight", "Moth", "Petrol"),
        "City" to listOf("Tarmac", "Concrete", "Rickshaw", "Flyover", "Rooftop"),
        "Film" to listOf("Chalk", "Matinee", "Postcard", "Shoebox", "Cassette"),
        "Warm" to listOf("Brass", "Marigold", "Terracotta", "Honey", "Ember"),
        "Cool" to listOf("Glacier", "First light", "Inkwash", "Mint", "Harbour"),
        "Vivid" to listOf("Neon", "Festival", "Kite", "Parrot", "Jelly"),
        "Black and white" to listOf("Pepper", "Slate", "Charcoal", "Frostwork", "Old letter"),
    )
    /** In the order of the file. */
    val Names = Groups.flatMap { it.second }
    private val groupOf = Groups.flatMap { (g, l) -> l.map { it to g } }.toMap()

    fun sight(p: Pixels, people: Boolean): Sight {
        val n = p.width * p.height
        val all = IntArray(n).also { p.read(0, p.height, it) }
        val y = FloatArray(n) { luma(all[it]) / 255f }.apply { sort() }
        var green = 0; var warm = 0; var blue = 0; var vivid = 0f; var seen = 0
        for (c in all) {
            val r = c shr 16 and 255; val g = c shr 8 and 255; val b = c and 255
            val hi = max(r, max(g, b)); val lo = min(r, min(g, b))
            if (hi < 30) continue
            seen++; val s = (hi - lo) / hi.toFloat(); vivid += s
            if (s < .15f) continue
            if (g >= r && g > b) green++ else if (b > r && b >= g) blue++ else if (r > b * 1.25f) warm++
        }
        val k = 1f / max(1, seen)
        fun at(share: Float) = y[((n - 1) * share).toInt()]
        val dark = y.count { it < .18f } / n.toFloat()
        return Sight(at(.5f), at(.95f) - at(.05f), vivid * k, green * k, warm * k, blue * k, at(.5f) < .2f && dark > .5f, people)
    }

    /** What a Look does, read from its own table: brighter, stronger contrast, warmer, more colour, and how far it moves skin. */
    private class Character(val bright: Float, val contrast: Float, val warm: Float, val colour: Float, val skin: Float)
    private val known = HashMap<String, Character>()

    private fun character(name: String, cube: Cube): Character = synchronized(known) { known.getOrPut(name) {
        val m = cube.side - 1
        fun near(v: Float) = (v * m + .5f).toInt()
        // The table's nearest colour, and what it was before.
        fun at(r: Float, g: Float, b: Float): FloatArray {
            val o = ((near(b) * cube.side + near(g)) * cube.side + near(r)) * 3
            return floatArrayOf(cube.values[o], cube.values[o + 1], cube.values[o + 2], near(r).toFloat() / m, near(g).toFloat() / m, near(b).toFloat() / m)
        }
        fun light(c: FloatArray, from: Int) = .3f * c[from] + .59f * c[from + 1] + .11f * c[from + 2]
        val low = at(.25f, .25f, .25f); val mid = at(.5f, .5f, .5f); val high = at(.75f, .75f, .75f)
        val some = listOf(at(.75f, .3f, .25f), at(.3f, .6f, .25f), at(.25f, .4f, .75f), at(.75f, .65f, .25f))
        fun width(c: FloatArray, from: Int) = max(c[from], max(c[from + 1], c[from + 2])) - min(c[from], min(c[from + 1], c[from + 2]))
        val tones = listOf(at(.88f, .68f, .55f), at(.72f, .5f, .37f), at(.52f, .34f, .24f), at(.33f, .21f, .15f))
        // Colour only: how light skin gets is part of the photo's light.
        val skin = tones.map { c -> val a = light(c, 0); val b = light(c, 3); abs((c[0] - a) - (c[3] - b)) + abs((c[2] - a) - (c[5] - b)) }.average().toFloat()
        Character(light(mid, 0) - light(mid, 3), (light(high, 0) - light(low, 0)) / (light(high, 3) - light(low, 3)) - 1, (listOf(low, mid, high).map { it[0] - it[2] }).average().toFloat(), some.map { width(it, 0) / width(it, 3) }.average().toFloat() - 1, skin)
    } }

    /** Whether a Look changes little enough to be put on a photo unasked: light, contrast, colour and skin stay near what they were. */
    fun gentle(cube: Cube): Boolean {
        val m = cube.side - 1; var s = 0f; var n = 0
        for (b in 1..3) for (g in 1..3) for (r in 1..3) {
            val i = r * m / 4; val j = g * m / 4; val k = b * m / 4; val o = ((k * cube.side + j) * cube.side + i) * 3
            s += abs(cube.values[o] - i.toFloat() / m) + abs(cube.values[o + 1] - j.toFloat() / m) + abs(cube.values[o + 2] - k.toFloat() / m); n += 3
        }
        return s / n < Gentle
    }
    private const val Gentle = .045f
    /** How much of a Look the setting "Auto Look" uses. */
    const val AutoStrength = .35f

    /** Best first, each different from the others. [scene] and [mood] are a scan's words, if there was one. */
    fun forPhoto(s: Sight, scene: Scene?, mood: Mood?, table: (String) -> Cube?, count: Int = 5): List<String> {
        val place = scene ?: when { s.night -> Scene.Night; s.people -> Scene.People; s.green > .28f || s.green + s.blue > .5f -> Scene.Nature; s.warm > .55f && s.vivid > .35f -> Scene.Food; s.vivid < .22f -> Scene.City; else -> Scene.Thing }
        val feel = mood ?: when { s.night -> Mood.Dramatic; s.warm > .5f -> Mood.Warm; s.vivid > .42f -> Mood.Cheerful; s.blue > .35f -> Mood.Cool; s.spread < .6f -> Mood.Calm; else -> Mood.Nostalgic }
        val people = s.people || place == Scene.People
        val home = when (place) { Scene.People, Scene.Animal, Scene.Home -> "People"; Scene.Food -> "Food"; Scene.Nature -> "Nature"; Scene.City -> "City"; Scene.Night -> "Night"; Scene.Thing -> "Film" }
        val moods = when (feel) { Mood.Calm -> listOf("Film", "Cool"); Mood.Cheerful -> listOf("Vivid", "Food"); Mood.Warm -> listOf("Warm", "Film"); Mood.Cool -> listOf("Cool", "City"); Mood.Nostalgic -> listOf("Film", "Black and white"); Mood.Dramatic -> listOf("Black and white", "Night") }
        fun score(name: String): Float {
            val c = character(name, table(name) ?: return -99f)
            val g = groupOf[name]
            var v = if (g == home) 1f else 0f
            v += when (g) { moods[0] -> .8f; moods[1] -> .4f; else -> 0f }
            // Dark photos are not made darker, flat ones gain contrast, colourful ones need no more colour, warm light stays warm.
            v += c.bright * (.45f - s.middle) * 16 + c.contrast * (.78f - s.spread) * 2 - c.colour * (s.vivid - .35f) * 2 + c.warm * ((s.warm - s.blue - s.green * .3f).coerceIn(-.6f, .6f)) * 7
            if (people) v -= c.skin * 14 * (if (g == "Black and white") .15f else 1f)
            return v
        }
        val taken = HashMap<String?, Int>()
        return Names.map { it to score(it) }.sortedByDescending { it.second }.filter { (n, _) -> val g = groupOf[n]; (taken[g] ?: 0) < 2 && run { taken[g] = (taken[g] ?: 0) + 1; true } }.take(count).map { it.first }
    }

    /** Skin stays real: with people a Look starts gentler. */
    fun strength(people: Boolean) = if (people) .5f else .6f
}
