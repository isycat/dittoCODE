package ditto.ide.mermaid

import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeScene
import ditto.ide.code.Themes
import ditto.ide.markdown.MarkdownLanguage
import ditto.ide.markdown.MarkdownLive
import ditto.ide.markdown.MarkdownView
import ditto.ide.markdown.MarkdownViewState
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Image
import org.junit.jupiter.api.Test
import java.awt.event.KeyEvent.VK_DOWN
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A ```mermaid block of Markdown: its diagram in both views, where GitHub's page has it, its text while a caret is in it. */
class MermaidInMarkdownTest {
    private val theme = Themes.DITTO_DARK
    private val diagram = "flowchart LR\nA[Hard] -->|Text| B(Round)\nB --> C{Decision}\nC -->|One| D[Result 1]\nC -->|Two| E[Result 2]\n"
    private val text = "Before.\n\n```mermaid\n$diagram```\n\nAfter.\n"

    private fun save(scene: CodeScene, image: Image, name: String) {
        System.getProperty("ditto.ide.captures")?.let { scene.save(image, Path.of(it).createDirectories().resolve("$name.png")) }
    }

    private fun live(text: String, caret: Int, width: Int = 900): Pair<CodeEditor, CodeScene> {
        Diagrams.ahead(listOf(diagram), DiagramLook.of(theme), 5000)
        val editor = CodeEditor(text, MarkdownLanguage)
        val scene = CodeScene(editor, theme, width, 700, content = { focus -> MarkdownLive(editor, theme, Modifier, focusRequester = focus) })
        editor.selectOne(editor.buffer.placeOf(caret))
        scene.frames(3)
        return editor to scene
    }

    private fun pixels(image: Image): Array<IntArray> {
        val bitmap = Bitmap.makeFromImage(image)
        return Array(bitmap.height) { y -> IntArray(bitmap.width) { x -> bitmap.getColor(x, y) } }
    }

    /** The rows with anything drawn in the columns [across]. */
    private fun inked(pixels: Array<IntArray>, across: IntRange): IntRange {
        val page = pixels[2][2]
        val rows = pixels.indices.filter { y -> across.any { pixels[y][it] != page } }
        return rows.first()..rows.last()
    }

    private fun bright(colour: Int) = (colour shr 8) and 0xFF

    @Test
    fun theDiagramStandsInTheMiddleScaledToTheWidth() {
        val picture = (Diagrams.also { it.ahead(listOf(diagram), DiagramLook.of(theme), 5000) }.ready(diagram, DiagramLook.of(theme)) as Diagram.Drawn).picture
        val editor = CodeEditor(text, MarkdownLanguage)
        val read = MarkdownViewState()
        CodeScene(editor, theme, 900, 700, content = { MarkdownView(text, theme, Modifier, state = read) }).use { scene ->
            scene.renderUntil("the text read") { read.readText == text }
            val image = scene.render()
            save(scene, image, "markdown-preview")
            // 32 px of the page, a line of 24 and its margin of 16; then the diagram, scaled to the page's 836 px.
            val scale = 836f / picture.width
            assertTrue(scale < 1f, "wider than the page")
            val pixels = pixels(image)
            val page = pixels[2][2]
            val middle = 72 + (picture.height * scale / 2).toInt()
            // The first box's left side, at x 48 of the picture.
            val left = pixels[middle].indexOfFirst { bright(it) - bright(page) > 40 }
            assertEquals(32 + 48 * scale, left.toFloat(), 1.5f)
            // "After." stands below its margin.
            val after = 72 + picture.height * scale + 16
            assertTrue(inked(pixels, 33..60).last.toFloat() in after..after + 24, "after at $after, ${inked(pixels, 33..60)}")
        }
    }

    @Test
    fun aCaretInItShowsItsTextAndAClickPutsOneThere() {
        val (editor, scene) = live(text, 0)
        scene.use {
            val drawn = scene.render()
            save(scene, drawn, "markdown-live")
            val before = pixels(drawn)
            editor.selectOne(editor.buffer.placeOf(text.indexOf("Hard")))
            scene.frames(3)
            val source = scene.render()
            save(scene, source, "markdown-live-source")
            assertTrue(!before.contentDeepEquals(pixels(source)), "its text shows")
            editor.selectOne(editor.buffer.placeOf(0))
            scene.frames(3)
            val again = pixels(scene.render())
            assertTrue(again.contentDeepEquals(before) , "and the diagram once the caret has left")
            scene.click(300f, 150f)
            scene.frames(2)
            val offset = editor.buffer.offsetOf(editor.primary.caret)
            assertTrue(offset in text.indexOf("flowchart")..text.indexOf("```\n\nAfter"), "the caret is at $offset")
        }
    }

    @Test
    fun theArrowsGoThroughItsText() {
        val (editor, scene) = live(text, 0)
        scene.use {
            scene.key(VK_DOWN)
            scene.frames(3)
            val line = editor.primary.caret.line
            assertTrue(line in 1..3, "into it, at line $line")
            repeat(9) {
                scene.key(VK_DOWN)
                scene.frames(2)
            }
            assertEquals("After.", editor.buffer.line(editor.primary.caret.line).ifEmpty { "After." })
            assertTrue(editor.primary.caret.line >= 10, "and out of it, at line ${editor.primary.caret.line}")
        }
    }

    @Test
    fun aTextThatIsNoDiagramShowsWhatIsWrongOverIt() {
        val wrong = "```mermaid\nflowchart LR\n  A --> -->\n```\n"
        val read = MarkdownViewState()
        Diagrams.ahead(listOf("flowchart LR\n  A --> -->\n"), DiagramLook.of(theme), 5000)
        CodeScene(CodeEditor(wrong, MarkdownLanguage), theme, 700, 300, content = { MarkdownView(wrong, theme, Modifier, state = read) }).use { scene ->
            scene.renderUntil("the text read") { read.readText == wrong }
            val image = scene.render()
            save(scene, image, "markdown-wrong")
            assertTrue(inked(pixels(image), 40..600).last > 120, "the message, then the text")
        }
    }

    /** The middle of a button of a diagram in the page: 0 zoom out, 1 how large it is, which puts it back, 2 zoom in, on their bar 12 px from its corner. */
    private fun button(index: Int): Offset {
        val picture = (Diagrams.ready(diagram, DiagramLook.of(theme)) as Diagram.Drawn).picture
        val bottom = 72 + picture.height * 836f / picture.width
        return Offset(868f - 12 - 6 - floatArrayOf(98f, 58f, 17f)[index], bottom - 12 - 23)
    }

    private fun CodeScene.press(button: Offset) {
        move(button.x, button.y)
        frames(2)
        click(button.x, button.y)
        frames(2)
    }

    /** What stands below the first line, where the caret blinks. */
    private fun below(image: Image): Array<IntArray> = pixels(image).let { it.copyOfRange(72, it.size) }

    @Test
    fun theButtonsShowOnlyUnderThePointerAndZoomIt() {
        val (editor, scene) = live(text, 0)
        scene.use {
            val before = below(scene.render())
            scene.move(300f, 150f)
            scene.frames(2)
            val pointed = scene.render()
            save(scene, pointed, "markdown-buttons")
            assertTrue(!before.contentDeepEquals(below(pointed)), "the buttons show")
            scene.move(5f, 5f)
            scene.frames(2)
            assertTrue(before.contentDeepEquals(below(scene.render())), "and go with the pointer")
            repeat(3) { scene.press(button(2)) }
            scene.move(5f, 5f)
            scene.frames(2)
            val zoomed = scene.render()
            save(scene, zoomed, "markdown-zoomed")
            assertTrue(!before.contentDeepEquals(below(zoomed)), "zoomed in")
            // Their presses are theirs: the caret has not moved into the diagram's text, which would show.
            assertEquals(0, editor.buffer.offsetOf(editor.primary.caret))
            scene.press(button(1))
            scene.move(5f, 5f)
            scene.frames(3)
            assertTrue(before.contentDeepEquals(below(scene.render())), "back as it was")
        }
    }

    @Test
    fun aDragMovesAZoomedOneAndAClickStillPutsACaretInIt() {
        val (editor, scene) = live(text, 0)
        scene.use {
            repeat(3) { scene.press(button(2)) }
            scene.move(300f, 150f)
            scene.frames(2)
            val zoomed = pixels(scene.render())
            scene.drag(Offset(300f, 150f), listOf(Offset(320f, 155f), Offset(360f, 170f), Offset(360f, 150f)))
            scene.frames(2)
            val moved = pixels(scene.render())
            assertTrue(!zoomed.contentDeepEquals(moved), "a drag moves it")
            // 60 px to the right, clear of the buttons and the page's edges.
            for (y in 90..140) for (x in 200..500) assertEquals(zoomed[y][x], moved[y][x + 60], "at $x, $y")
            assertEquals(0, editor.buffer.offsetOf(editor.primary.caret), "and leaves the caret")
            assertTrue(editor.primary.empty, "and selects nothing")
            scene.click(300f, 150f)
            scene.frames(2)
            assertEquals(text.indexOf("flowchart"), editor.buffer.offsetOf(editor.primary.caret), "a click edits its text")
        }
    }
}
