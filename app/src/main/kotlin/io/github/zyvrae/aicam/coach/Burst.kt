package io.github.zyvrae.aicam.coach

/** How many photos are laid over each other for one. More light helps most where there is little of it, or where the photo is seen enlarged. */
data class Burst(val photos: Int) {
    companion object {
        /**
         * [enlarged] is how much larger than a whole 4:3 photo it will be seen, by its shape or by zoom. [lit] is how long one photo
         * is lit, in seconds. [strong] is false on a hot phone or one with little memory. [most] is what it can finish in time.
         */
        fun plan(dim: Boolean, night: Boolean, enlarged: Float, lit: Float?, strong: Boolean, most: Int = 6): Burst {
            var n = if (night) 6 else if (dim) 5 else if (enlarged > 1.25f) 4 else 3
            // Nobody holds still for seconds.
            if (lit != null && lit > .2f) n = minOf(n, 3)
            if (!strong) n = minOf(n, 3)
            return Burst(minOf(n, most).coerceAtLeast(1))
        }

        /** A shorter photo for what is white, a longer one for what is dark, in stops, from the brightness of the live picture. */
        fun brackets(cells: ByteArray, lit: Float?): List<Float> {
            if (cells.isEmpty()) return emptyList()
            var white = 0; var dark = 0
            for (c in cells) { val v = c.toInt() and 255; if (v >= 248) white++ else if (v < 42) dark++ }
            return buildList {
                if (white > cells.size * .01f) add(-2f)
                // Longer only while a hand can still hold it.
                if (dark > cells.size * .22f && lit != null && lit < 1 / 55f) add(1f)
            }
        }
    }
}
