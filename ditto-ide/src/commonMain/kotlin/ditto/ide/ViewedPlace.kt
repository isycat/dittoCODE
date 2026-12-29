package ditto.ide

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntSize
import toolkit.ui.wheelNotches
import kotlin.math.pow

/** Where a picture being looked at stands in its view: how far zoomed about the view's middle, and how far moved. */
class ViewedPlace {
    var zoom by mutableFloatStateOf(1f)
        private set
    var moved by mutableStateOf(Offset.Zero)
        private set
    var size by mutableStateOf(IntSize.Zero)

    val untouched: Boolean get() = zoom == 1f && moved == Offset.Zero

    /** Zoomed to [to], the point [about] of the view staying where it is (GitHub's buttons zoom about the middle of what is shown unmoved). */
    fun zoomTo(to: Float, about: Offset? = null) {
        val next = to.coerceIn(LEAST_ZOOM, MOST_ZOOM)
        if (about != null) {
            val middle = Offset(size.width / 2f, size.height / 2f)
            moved = about - middle - (about - middle - moved) * (next / zoom)
        }
        zoom = next
    }

    fun move(by: Offset) {
        moved += by
    }

    fun reset() {
        zoom = 1f
        moved = Offset.Zero
    }

    companion object {
        const val LEAST_ZOOM = 0.5f
        const val MOST_ZOOM = 8f
    }
}

/** How much a notch of the wheel zooms. */
const val WHEEL_ZOOM = 1.15f

/**
 * A view of one picture: the wheel zooms it where the pointer is and a drag with the middle button moves it, as [place]
 * holds. What is drawn inside stands about the view's middle, and draws itself as [place] has it.
 */
fun Modifier.looksAround(place: ViewedPlace): Modifier = clipToBounds().pointerInput(place) {
    awaitPointerEventScope {
        var last: Offset? = null
        while (true) {
            val event = awaitPointerEvent()
            val change = event.changes.first()
            place.size = size
            when (event.type) {
                PointerEventType.Press -> if (!change.isConsumed && event.buttons.isTertiaryPressed) {
                    last = change.position
                    change.consume()
                }
                PointerEventType.Move -> last?.let {
                    if (event.buttons.isTertiaryPressed) {
                        place.move(change.position - it)
                        last = change.position
                        change.consume()
                    } else {
                        last = null
                    }
                }
                PointerEventType.Release -> if (!event.buttons.isTertiaryPressed) last = null
                PointerEventType.Scroll -> if (!change.isConsumed) {
                    place.zoomTo(place.zoom * WHEEL_ZOOM.pow(-event.wheelNotches().y), change.position)
                    change.consume()
                }
            }
        }
    }
}
