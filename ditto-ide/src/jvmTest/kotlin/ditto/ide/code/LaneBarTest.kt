package ditto.ide.code

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.v2.ScrollbarAdapter
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerEventType
import org.jetbrains.skia.Bitmap
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

/** What Compose scrolls in a document has the code view's scroll bar. */
class LaneBarTest {
    private val adapter = object : ScrollbarAdapter {
        var at by mutableStateOf(0.0)
        override val scrollOffset get() = at
        override val contentSize get() = 400.0
        override val viewportSize get() = 200.0
        override suspend fun scrollTo(scrollOffset: Double) { at = scrollOffset }
    }

    /** How many of the lane's pixels, across it at the thumb's middle, are in the thumb's colour lit as [lit]. */
    private fun across(scene: OffScreenScene, lit: Int): Int = scene.render(System.nanoTime()).use { image ->
        val bitmap = Bitmap.makeFromImage(image)
        val colour = ScrollLane.thumbColour(Themes.DITTO_DARK.palette, lit).toArgb()
        (100 - ScrollLane.WIDTH.toInt() until 100).count { bitmap.getColor(50, it) == colour }
    }

    @Test
    fun theThumbIsThinAtRestAndWiderUnderThePointer() {
        val palette = Themes.DITTO_DARK.palette
        OffScreenScene(200, 100) {
            Box(Modifier.fillMaxSize().background(palette.background)) {
                LaneBar(adapter, Orientation.Horizontal, palette, Modifier.align(Alignment.BottomStart).fillMaxWidth())
            }
        }.use { scene ->
            repeat(3) { scene.render(System.nanoTime()).close() }
            assertEquals(ScrollLane.THUMB.toInt(), across(scene, ScrollLane.REST))
            scene.sendPointerEvent(PointerEventType.Move, Offset(50f, 94f))
            repeat(3) { scene.render(System.nanoTime()).close() }
            assertEquals(ScrollLane.THUMB_LIT.toInt(), across(scene, ScrollLane.HOVER))
        }
    }
}
