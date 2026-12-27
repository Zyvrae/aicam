package io.github.zyvrae.aicam.coach

/** Something the phone does itself, without any AI. */
sealed interface Command {
    /** Seconds, 0 for off. */
    data class Timer(val seconds: Int) : Command
    data class Light(val on: Boolean) : Command
    data class ZoomTo(val times: Float) : Command
    /** A step closer or wider. */
    data class ZoomBy(val factor: Float) : Command
    /** [front] is null for "the other one". */
    data class Flip(val front: Boolean?) : Command
    data class BlackWhite(val on: Boolean) : Command
    data class Auto(val on: Boolean) : Command
    data object Take : Command
}

private val Polite = setOf("please", "can", "could", "you", "the", "a", "an", "to", "set", "turn", "switch", "make", "it", "put", "my", "in", "now", "go", "use", "with", "mode", "camera's")
private val Numbers = mapOf("half" to .5f, "one" to 1f, "two" to 2f, "three" to 3f, "four" to 4f, "five" to 5f, "six" to 6f, "eight" to 8f, "ten" to 10f)

/**
 * A command, only if the words are nothing else. "Zoom in" is one, "zoom in on the red boat" is a wish: a wrong guess
 * would throw away what the user said.
 */
fun understand(said: String): Command? {
    val words = said.lowercase().replace(Regex("(\\d)[.,](\\d)"), "$1.$2").replace(Regex("(?<=\\d)(x|s|sec)\\b"), " times").replace(Regex("[^a-z0-9. ']|\\.(?!\\d)"), " ").trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (words.isEmpty() || words.size > 9) return null
    val all = words.joinToString(" ")
    if (Regex("(please )?(take|shoot|snap)( it| now| a photo| the photo| a picture| the picture| a shot| the shot| photo| picture)?( now)?( please)?|cheese").matches(all)) return Command.Take
    val rest = words.filter { it !in Polite }.toMutableList()
    val number = rest.firstNotNullOfOrNull { it.toFloatOrNull() ?: Numbers[it] }
    rest.removeAll { it.toFloatOrNull() != null || it in Numbers }
    val on = "on" in words; val off = "off" in words || "no" in words || "stop" in words
    rest.removeAll(setOf("on", "off", "no", "stop"))
    fun only(vararg any: String) = rest.isNotEmpty() && rest.all { it in any }
    return when {
        "timer" in rest && only("timer", "seconds", "second", "times", "for") -> if (off) Command.Timer(0) else Command.Timer(number?.let { n -> listOf(3, 5, 10).minBy { kotlin.math.abs(it - n) } } ?: 3)
        only("flash", "light", "torch", "lamp") && number == null && on != off -> Command.Light(on)
        "zoom" in rest && only("zoom", "times", "out", "closer", "wider") -> when {
            number != null && number in .3f..20f && "out" !in rest -> Command.ZoomTo(number)
            number != null -> null
            "out" in rest || "wider" in rest -> Command.ZoomBy(1 / 1.5f)
            "in" in words || "closer" in rest -> Command.ZoomBy(1.5f)
            else -> null
        }
        only("flip") || only("flip", "camera") || only("camera", "other") || all.startsWith("switch") && only("camera", "cameras") -> Command.Flip(null)
        only("selfie") || only("selfie", "camera") || only("front", "camera") -> Command.Flip(true)
        "back" in rest && only("back", "camera") && rest.size == 2 -> Command.Flip(false)
        only("black", "and", "white") && rest.containsAll(listOf("black", "white")) -> Command.BlackWhite(!off)
        only("colour", "color") || only("colour", "color", "back") -> Command.BlackWhite(false)
        "auto" in rest && only("auto", "shutter", "automatic") && on != off -> Command.Auto(on)
        else -> null
    }
}

/** What fits into a wish. */
const val LongestWish = 200

/** One line, not too long, without cutting a letter in half. */
fun wishOf(text: String): String = text.replace(Regex("\\s+"), " ").trim().let { t -> if (t.codePointCount(0, t.length) <= LongestWish) t else t.substring(0, t.offsetByCodePoints(0, LongestWish)).trim() }
