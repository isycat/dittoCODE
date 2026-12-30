package ditto.ide.markdown

import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toArgb
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeScene
import ditto.ide.code.CodeTheme
import ditto.ide.code.Place
import ditto.ide.code.ScrollLane
import ditto.ide.code.VsCodeThemes
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Image
import org.junit.jupiter.api.Test
import kotlin.io.path.readText
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** Markdown's live view and preview: the scrollbar over their right edge, drawn and worked as the code view's. */
class MarkdownScrollbarTest {
    private val green: CodeTheme by lazy { VsCodeThemes.fromSettings(Fixtures.editor.resolve("themes/green.vscode-settings.jsonc").readText(), "green", "test", install = null) }

    // A long document of headings, paragraphs and code blocks, as a project's notes are.
    private val text = (1..60).joinToString("\n\n") { section ->
        "## Section $section\n\nA paragraph of plain words about section $section, long enough to wrap once or twice in a narrow view, as notes do.\n\n```kotlin\nval section = $section\nprintln(section)\n```"
    }

    private val width = 900
    private val height = 500

    /** The top of the thumb in [image], found down the lane's middle: the first pixel there not the background's. */
    private fun thumbTop(image: Image): Int {
        val x = width - (ScrollLane.WIDTH / 2).toInt()
        val background = MarkdownLook.of(green).background.toArgb()
        // The picture's pixels are copied once and given back at once: a copy for each pixel read took this process 4 GB.
        return Bitmap.makeFromImage(image).use { drawn -> (0 until height).firstOrNull { drawn.getColor(x, it) != background } ?: -1 }
    }

    @Test
    fun theLiveViewShowsAThumbThatDragsToTheEndAndSelectsNothing() {
        val editor = CodeEditor(text, MarkdownLanguage)
        CodeScene(editor, green, width, height, content = { focus: FocusRequester -> MarkdownLive(editor, green, Modifier, focusRequester = focus) }).use { scene ->
            repeat(3) { scene.render() }
            val top = thumbTop(scene.render())
            assertEquals(0, top, "the thumb at the top, over the view's right edge")
            CodeScene.captures?.let { scene.save(scene.render(), it.resolve("markdown-live-scrollbar.png")) }
            val caret = editor.primary.caret
            val x = width - ScrollLane.WIDTH / 2
            scene.drag(Offset(x, 5f), listOf(Offset(x, height / 2f), Offset(x, height - 1f)))
            repeat(3) { scene.render() }
            val end = scene.render()
            CodeScene.captures?.let { scene.save(end, it.resolve("markdown-live-scrollbar-end.png")) }
            assertTrue(thumbTop(end) > height / 2, "the thumb at the end, at ${thumbTop(end)}")
            assertEquals(caret, editor.primary.caret, "the caret stays")
            assertTrue(editor.selections.all { it.empty }, "nothing selected")
        }
    }

    @Test
    fun thePreviewShowsAThumbAndAClickOnTheTrackScrollsThere() {
        val read = MarkdownViewState()
        CodeScene(CodeEditor(text, MarkdownLanguage), green, width, height, content = { _: FocusRequester -> MarkdownView(text, green, Modifier, state = read) }).use { scene ->
            scene.renderUntil("the preview parsed its document") { read.readText == text }
            scene.render().close() // Lay out the parsed blocks before checking the scrollbar.
            val first = scene.render()
            assertEquals(0, thumbTop(first), "the thumb at the top")
            CodeScene.captures?.let { scene.save(first, it.resolve("markdown-preview-scrollbar.png")) }
            scene.click(width - ScrollLane.WIDTH / 2, height * 0.75f)
            repeat(3) { scene.render() }
            val after = scene.render()
            CodeScene.captures?.let { scene.save(after, it.resolve("markdown-preview-scrollbar-clicked.png")) }
            assertTrue(thumbTop(after) > height / 3, "the view scrolled down there, the thumb at ${thumbTop(after)}")
            // The wheel over the lane still scrolls the preview.
            val before = thumbTop(after)
            scene.wheel(-3f, x = width - ScrollLane.WIDTH / 2, y = height / 2f)
            repeat(3) { scene.render() }
            assertNotEquals(before, thumbTop(scene.render()), "the wheel over the lane scrolls")
        }
    }

    @Test
    fun aShortDocumentShowsNoThumb() {
        val short = "# One\n\nA line."
        val editor = CodeEditor(short, MarkdownLanguage)
        CodeScene(editor, green, width, height, content = { focus: FocusRequester -> MarkdownLive(editor, green, Modifier, focusRequester = focus) }).use { scene ->
            repeat(3) { scene.render() }
            assertEquals(-1, thumbTop(scene.render()), "no thumb where everything shows")
        }
    }

    @Test
    fun laneBlocksPrefixSumsAndLineLookupMatchAcrossThousandsOfBlocks() {
        val spans = IntArray(20_000) { (it % 5) + 1 }
        val firsts = IntArray(spans.size)
        var line = 0
        for (i in spans.indices) {
            firsts[i] = line
            line += spans[i] + 1 // blank separator line between blocks
        }
        val blocks = LaneBlocks(List(spans.size) { it.toLong() }, spans) { firsts }
        assertEquals(spans.sum(), blocks.totalLines)
        assertEquals(0, blocks.linesBefore(0))
        assertEquals(spans.take(500).sum(), blocks.linesBefore(500))
        assertEquals(blocks.totalLines, blocks.linesBefore(spans.size))
        for (i in listOf(0, 1, 500, 10_000, 19_999)) {
            assertEquals(i, blocks.indexOfLine(firsts[i]), "start of block $i")
            assertEquals(i, blocks.indexOfLine(blocks.last(i)), "end of block $i")
        }
        assertEquals(spans.size, blocks.indexOfLine(blocks.last(spans.size - 1) + 5))
    }

    @Test
    fun blocksUpdatePreservesMeasuredBlocksOnSameIndexShiftAndDeletion() {
        val editor = CodeEditor(text, MarkdownLanguage)
        CodeScene(editor, green, width, height, content = { focus: FocusRequester -> MarkdownLive(editor, green, Modifier, focusRequester = focus) }).use { scene ->
            repeat(3) { scene.render() }
            val x = width - ScrollLane.WIDTH / 2
            scene.drag(Offset(x, 5f), listOf(Offset(x, height / 2f)))
            repeat(3) { scene.render() }
            val midBefore = thumbTop(scene.render())
            assertTrue(midBefore > 0, "scrolled down before edit, thumb at $midBefore")
            // Typing inside a paragraph keeps block count and ids; entering/leaving a blank line shifts by +/-1.
            editor.selectOne(Place(0, 3))
            scene.type("a")
            repeat(2) { scene.render() }
            editor.selectOne(Place(1, 0)) // blank line between heading and paragraph (Gap inserted)
            repeat(2) { scene.render() }
            editor.selectOne(Place(2, 0)) // leave blank line (Gap removed)
            repeat(2) { scene.render() }
            // Thumb still responds cleanly after in-place, delta-shifted, and fallback block updates.
            scene.drag(Offset(x, 5f), listOf(Offset(x, height - 1f)))
            repeat(3) { scene.render() }
            assertTrue(thumbTop(scene.render()) > height / 2, "thumb drags to end after edits and gap moves")
        }
    }
}
