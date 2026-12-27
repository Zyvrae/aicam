package io.github.zyvrae.aicam.engine

/**
 * Which photo size gives the cleanest picture, by camera. The largest one often only has more grain in it. Each size is measured on
 * ordinary photos of this phone, seen at the same size and for the same light. Nothing depends on a maker or model.
 */
class Sizes(kept: () -> String = { "" }, private val keep: (String) -> Unit = {}) {
    /** Grain, and how many photos told it. */
    private val known = LinkedHashMap<String, Pair<Float, Int>>().apply {
        kept().lineSequence().forEach { l ->
            val (v, n) = l.substringAfterLast('=').split(',').takeIf { it.size == 2 } ?: return@forEach
            put(l.substringBeforeLast('='), (v.toFloatOrNull() ?: return@forEach) to (n.toIntOrNull() ?: return@forEach))
        }
    }

    @Synchronized fun learn(camera: String, setup: String, grain: Float) {
        if (!grain.isFinite() || grain <= 0) return
        val (v, n) = known["$camera|$setup"] ?: (0f to 0)
        val m = minOf(n, 11)
        known["$camera|$setup"] = (v * m + grain) / (m + 1) to m + 1
        keep(known.entries.joinToString("\n") { "${it.key}=${it.value.first},${it.value.second}" })
    }

    /** One of [setups], which come largest first. Each gets [Tries] photos before it is judged. A smaller one must be clearly cleaner. */
    @Synchronized fun choose(camera: String, setups: List<String>): String {
        setups.firstOrNull { (known["$camera|$it"]?.second ?: 0) < Tries }?.let { return it }
        val first = known.getValue("$camera|${setups[0]}").first
        val best = setups.minBy { known.getValue("$camera|$it").first }
        return if (known.getValue("$camera|$best").first < first * .88f) best else setups[0]
    }

    /** For the phone report. */
    @Synchronized fun lines() = known.map { (k, v) -> "Grain, ${k.replace("|", ", ")}: ${"%.3f".format(java.util.Locale.ROOT, v.first)} from ${v.second} photos" }

    private companion object { const val Tries = 2 }
}
