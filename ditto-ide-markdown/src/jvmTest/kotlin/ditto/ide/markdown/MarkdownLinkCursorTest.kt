package ditto.ide.markdown

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.PointerKeyboardModifiers
import androidx.compose.ui.platform.FrameRecomposer
import androidx.compose.ui.platform.PlatformContext
import androidx.compose.ui.scene.CanvasLayersComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import ditto.ide.code.SceneDispatcher
import ditto.ide.code.Themes
import ditto.ide.code.onUi
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Surface
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Pointer icon and click target across links in Markdown Preview (inline-code links, heading code links, and plain links). */
class MarkdownLinkCursorTest {
    @OptIn(InternalComposeUiApi::class)
    @Test
    fun hoveringAndClickingInlineCodeLinkWorksAcrossFullTextHeight() {
        val text = "next is [`docs/implementation-plan.md`](docs/implementation-plan.md); what\n\n## [`heading-code`](heading-code)\n\nnext is [plain link text](https://example.com); what\n"
        val state = MarkdownViewState()
        val clicked = ArrayList<String>()
        var currentIcon: PointerIcon = PointerIcon.Default
        val context = object : PlatformContext.Empty() {
            override fun setPointerIcon(pointerIcon: PointerIcon) {
                currentIcon = pointerIcon
            }
        }
        val width = 700
        val height = 240
        val surface = Surface.makeRasterN32Premul(width, height)
        val dispatcher = onUi { SceneDispatcher() }
        val recomposer = onUi { FrameRecomposer(dispatcher) }
        val scene = onUi {
            CanvasLayersComposeScene(
                frameRecomposer = recomposer,
                density = Density(1f),
                size = IntSize(width, height),
                platformContext = context,
            ).also {
                it.setContent {
                    MarkdownView(text, Themes.DITTO_DARK, Modifier, onLink = { clicked += it }, state = state)
                }
            }
        }
        try {
            var time = 0L
            fun render() = onUi {
                dispatcher.runQueued()
                recomposer.performFrame(++time * 16_666_667L)
                scene.measureAndLayout()
                scene.draw(surface.canvas.asComposeCanvas())
                dispatcher.runQueued()
            }
            var tries = 0
            while (state.readText != text && tries++ < 500) {
                render()
                Thread.sleep(5)
            }
            repeat(5) { render() }

            val bmp = Bitmap.makeFromImage(surface.makeImageSnapshot())
            // Find the glyph rows of `docs/implementation-plan.md` on the first paragraph line (x=140..220, y=30..60).
            val glyphRows = (30..60).filter { y ->
                (140..220).any { x ->
                    val c = bmp.getColor(x, y)
                    val r = (c ushr 16) and 0xFF
                    val g = (c ushr 8) and 0xFF
                    val b = c and 0xFF
                    r > 120 && g > 100 && b < 120
                }
            }
            assertTrue(glyphRows.size >= 8, "expected rendered inline-code link glyphs, got rows $glyphRows")

            // Every single rendered glyph row (top, middle, bottom) must show the hand pointer.
            for (y in glyphRows) {
                onUi { scene.sendPointerEvent(PointerEventType.Move, Offset(180f, y.toFloat())) }
                render()
                assertEquals(PointerIcon.Hand, currentIcon, "expected Hand pointer over inline-code link text at y=$y (glyph rows $glyphRows)")
            }

            // Clicking the lower half of the inline-code link text must activate the link.
            val lower = Offset(180f, glyphRows.last().toFloat())
            onUi { scene.sendPointerEvent(PointerEventType.Press, lower, button = PointerButton.Primary) }
            render()
            onUi { scene.sendPointerEvent(PointerEventType.Release, lower, button = PointerButton.Primary) }
            render()
            assertEquals(listOf("docs/implementation-plan.md"), clicked)

            // Ctrl+clicking a link in Markdown Preview must also activate the link.
            val ctrl = PointerKeyboardModifiers(isCtrlPressed = true)
            onUi { scene.sendPointerEvent(PointerEventType.Press, lower, button = PointerButton.Primary, keyboardModifiers = ctrl) }
            render()
            onUi { scene.sendPointerEvent(PointerEventType.Release, lower, button = PointerButton.Primary, keyboardModifiers = ctrl) }
            render()
            assertEquals(listOf("docs/implementation-plan.md", "docs/implementation-plan.md"), clicked)
        } finally {
            onUi {
                scene.close()
                recomposer.close()
            }
            surface.close()
        }
    }
}
