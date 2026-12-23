package io.github.zyvrae.aicam.design

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/** Corner exponent. 2 is a circle; higher is squarer with a softer join to the sides. */
const val SquircleN = 2.7f

private const val Steps = 14
private val unit = Array(Steps + 1) { i ->
    val a = i / Steps.toFloat() * (PI / 2).toFloat()
    cos(a).coerceAtLeast(0f).pow(2 / SquircleN) to sin(a).pow(2 / SquircleN)
}

fun Path.addSquircle(rect: Rect, radius: Float) {
    val r = radius.coerceAtMost(minOf(rect.width, rect.height) / 2)
    fun corner(cx: Float, cy: Float, sx: Int, sy: Int, reversed: Boolean, first: Boolean = false) {
        for (i in 0..Steps) {
            val (ux, uy) = unit[if (reversed) Steps - i else i]
            val x = cx + sx * r * ux
            val y = cy + sy * r * uy
            if (first && i == 0) moveTo(x, y) else lineTo(x, y)
        }
    }
    corner(rect.right - r, rect.top + r, 1, -1, reversed = true, first = true)
    corner(rect.right - r, rect.bottom - r, 1, 1, reversed = false)
    corner(rect.left + r, rect.bottom - r, -1, 1, reversed = true)
    corner(rect.left + r, rect.top + r, -1, -1, reversed = false)
    close()
}

data class Squircle(val radius: Dp) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Generic(Path().apply { addSquircle(Rect(0f, 0f, size.width, size.height), with(density) { radius.toPx() }) })
}
