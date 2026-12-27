package io.github.zyvrae.aicam.engine.finish

import java.io.InputStream

/** What came of reading a colour table from a file. */
sealed interface CubeRead {
    data class Fine(val title: String?, val cube: Cube) : CubeRead
    /** Why not, in words for the user. */
    data class Broken(val why: String) : CubeRead
}

/** Reads `.cube` files: plain text with the size of a table and its colours, red changing fastest. The file is only read as numbers. */
object CubeFile {
    val Sides = 17..65
    /** The largest table with long numbers fits twice. */
    private const val Most = 20_000_000

    fun read(from: InputStream): CubeRead {
        var title: String? = null; var side = 0; var values: FloatArray? = null; var n = 0; var line = 0; var letters = 0
        fun broken(why: String) = CubeRead.Broken(why)
        val reader = from.bufferedReader()
        while (true) {
            val text = limited(reader) ?: break
            line++; letters += text.length + 1
            if (letters > Most) return broken("This file is too large for a Look.")
            val t = text.trim().trimStart('\uFEFF')
            if (t.isEmpty() || t[0] == '#') continue
            val first = t[0]
            if (first.isDigit() || first == '-' || first == '+' || first == '.') {
                val into = values ?: return broken(if (line < 3) "This is not a .cube file." else "This file does not say how large its table is.")
                val parts = t.split(' ', '\t').filter { it.isNotEmpty() }
                if (parts.size != 3) return broken("Line $line of this file is broken.")
                if (n + 3 > into.size) return broken("This file has more colours than it says.")
                for (p in parts) { val v = p.toFloatOrNull(); if (v == null || !v.isFinite()) return broken("Line $line of this file is broken."); into[n++] = v.coerceIn(0f, 1f) }
                continue
            }
            val parts = t.split(' ', '\t').filter { it.isNotEmpty() }
            when (parts[0].uppercase()) {
                "TITLE" -> title = t.drop(5).trim().trim('"').trim().ifEmpty { null }
                "LUT_3D_SIZE" -> {
                    side = parts.getOrNull(1)?.toIntOrNull() ?: return broken("Line $line of this file is broken.")
                    if (side !in Sides) return broken("This table has $side points on each side. It needs ${Sides.first} to ${Sides.last}.")
                    if (values != null) return broken("Line $line of this file is broken.")
                    values = FloatArray(side * side * side * 3)
                }
                "LUT_1D_SIZE" -> return broken("This file only changes brightness curves. A Look needs a 3D table.")
                "DOMAIN_MIN", "DOMAIN_MAX", "LUT_3D_INPUT_RANGE" -> {
                    val want = when (parts[0].uppercase()) { "DOMAIN_MIN" -> listOf(0f, 0f, 0f); "DOMAIN_MAX" -> listOf(1f, 1f, 1f); else -> listOf(0f, 1f) }
                    if (parts.drop(1).map { it.toFloatOrNull() } != want) return broken("This table is made for video with another range of colours, not for photos.")
                }
                // Other programs add words of their own. What looks like no .cube file at all is refused.
                else -> if (values == null && line == 1 && t.any { it.code < 9 || it.code in 0xFFFD..0xFFFF }) return broken("This is not a .cube file.")
            }
        }
        val all = values ?: return broken("This is not a .cube file.")
        if (n < all.size) return broken("This file stops too early. ${n / 3} of ${all.size / 3} colours are there.")
        if (all.max() - all.min() < .05f) return broken("This table turns everything into one colour.")
        return CubeRead.Fine(title, Cube(side, all))
    }

    /** One line, but never an endless one. */
    private fun limited(reader: java.io.BufferedReader): String? {
        val b = StringBuilder(); var c = reader.read()
        if (c < 0) return null
        while (c >= 0 && c != '\n'.code) { if (b.length < 400) b.append(c.toChar()) else return b.append('\u0000').toString(); c = reader.read() }
        return b.toString()
    }
}
