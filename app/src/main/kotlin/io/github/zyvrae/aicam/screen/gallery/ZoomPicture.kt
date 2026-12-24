package io.github.zyvrae.aicam.screen.gallery

import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.toSize

/** How close the user looks at one photo. 1 shows all of it. */
@Stable
class Closer {
    var scale by mutableFloatStateOf(1f); private set
    var move by mutableStateOf(Offset.Zero); private set
    var view = Size.Zero
    val near get() = scale > 1.01f

    /** Zooms so that the place under the fingers stays under them. [at] counts from the middle of the view. */
    fun by(zoom: Float, pan: Offset, at: Offset) {
        val next = (scale * zoom).coerceIn(1f, 8f)
        move = keep((move - at) * (next / scale) + at + pan, next)
        scale = next
    }

    fun toggle(at: Offset) { if (near) reset() else by(3f, Offset.Zero, at) }
    fun reset() { scale = 1f; move = Offset.Zero }

    private fun keep(o: Offset, s: Float): Offset {
        val x = view.width * (s - 1) / 2
        val y = view.height * (s - 1) / 2
        return Offset(o.x.coerceIn(-x, x), o.y.coerceIn(-y, y))
    }
}

/** A photo that can be looked at closely: pinch, or tap twice. One finger still swipes to the next photo while all of it is shown. */
@Composable
fun ZoomPicture(picture: ImageBitmap, name: String, closer: Closer, active: Boolean, modifier: Modifier = Modifier, onHold: ((Boolean) -> Unit)? = null) {
    LaunchedEffect(active) { if (!active) closer.reset() }
    Image(
        picture, name,
        modifier.fillMaxSize().clipToBounds().onSizeChanged { closer.view = it.toSize() }
            .pointerInput(closer, onHold) {
                fun middle(o: Offset) = o - Offset(size.width / 2f, size.height / 2f)
                detectTapGestures(
                    onDoubleTap = { closer.toggle(middle(it)) },
                    onLongPress = onHold?.let { hold -> { hold(true) } },
                    onPress = { tryAwaitRelease(); onHold?.invoke(false) },
                )
            }
            .pointerInput(closer) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val e = awaitPointerEvent()
                        val fingers = e.changes.count { it.pressed }
                        if (fingers > 1 || closer.near && fingers == 1) {
                            val zoom = e.calculateZoom()
                            val pan = e.calculatePan()
                            if (zoom != 1f || pan != Offset.Zero) closer.by(zoom, pan, e.calculateCentroid() - Offset(size.width / 2f, size.height / 2f))
                            e.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (e.changes.any { it.pressed })
                }
            }
            .graphicsLayer { scaleX = closer.scale; scaleY = closer.scale; translationX = closer.move.x; translationY = closer.move.y },
        contentScale = ContentScale.Fit,
    )
}
