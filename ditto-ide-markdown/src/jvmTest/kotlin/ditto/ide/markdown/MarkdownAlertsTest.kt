package ditto.ide.markdown

import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import ditto.commonmark.node.BlockQuote
import ditto.commonmark.node.Paragraph
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeScene
import ditto.ide.code.VsCodeThemes
import org.jetbrains.skia.Image
import java.awt.event.KeyEvent.VK_BACK_SPACE
import java.awt.event.KeyEvent.VK_DOWN
import java.awt.event.KeyEvent.VK_ENTER
import java.awt.event.KeyEvent.VK_ESCAPE
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** GitHub's alerts (`> [!NOTE]`): read where GitHub reads them, drawn alike in both views, and edited in place. */
class MarkdownAlertsTest {
    private val theme by lazy { VsCodeThemes.theme(VsCodeThemes.githubDark(), name = "GitHub Dark Default", source = "test") }

    /** The kind of alert [text]'s first quote is drawn as, null for a plain quote. */
    private fun kind(text: String): AlertKind? {
        val quote = topBlocks(Markdown.parse(text)).firstNotNullOf { it as? BlockQuote }
        return (quote.firstChild as? AlertTitle)?.takeIf { it.next != null }?.kind
    }

    /** Each as GitHub's own HTML for the file has it (12-22). */
    @Test
    fun aQuoteIsAnAlertWhereGitHubMakesItOne() {
        for (kind in AlertKind.entries) assertEquals(kind, kind("> [!${kind.name}]\n> x\n"))
        val alerts = listOf(
            "> [!note]\n> x\n", "> [!NOTE]  \n> x\n", "> [!NOTE]\n>\n> x\n", ">\n> [!NOTE]\n> x\n", ">[!NOTE]\n>x\n", "> [!NOTE]\nx\n",
            "> [!NOTE]\n> - x\n", "> [!NOTE]\n> ```\n> x\n> ```\n", "> [!NOTE]\n> # x\n", "> \\[!NOTE]\n> x\n", "> [!NOTE]\\\n> x\n", "> [!NOTE]\n> [!TIP]\n> x\n",
        )
        for (text in alerts) assertEquals(AlertKind.NOTE, kind(text), text)
        val quotes = listOf(
            "> [!NOTE] same line\n> x\n", "> [!NOTE]\n", "> [!FOO]\n> x\n", "> > [!NOTE]\n> > x\n", "> **[!NOTE]**\n> x\n", "> [! NOTE]\n> x\n", "> [!NOTE ]\n> x\n",
            "> [!NOTE]\n> x\n\n[!NOTE]: http://a\n",
        )
        for (text in quotes) assertEquals(null, kind(text), text)
        val list = Markdown.parse("- > [!NOTE]\n  > x\n").firstChild!!.firstChild!!.firstChild as BlockQuote
        assertEquals(1, generateSequence(list.firstChild) { it.next }.count(), "one paragraph, in a list")
    }

    @Test
    fun theTextAfterTheMarkerIsAParagraphOfItsOwn() {
        val text = "> [!TIP]\n> one **two**\n> three\n"
        val title = topBlocks(Markdown.parse(text)).single().firstChild as AlertTitle
        assertEquals("[!TIP]", text.substring(startOf(title)!!, endOf(title)!!))
        val body = title.next as Paragraph
        assertEquals("one **two**\n> three", text.substring(startOf(body)!!, endOf(body)!!))
    }

    private fun live(text: String, caret: Int): Pair<CodeEditor, CodeScene> {
        val editor = CodeEditor(text, MarkdownLanguage)
        val scene = CodeScene(editor, theme, WIDTH, 700, 1f, content = { focus: FocusRequester -> MarkdownLive(editor, theme, Modifier, focusRequester = focus) })
        editor.selectOne(editor.buffer.placeOf(caret))
        scene.frames(3)
        return editor to scene
    }

    private fun pixels(image: Image): IntArray {
        val bitmap = org.jetbrains.skia.Bitmap.makeFromImage(image)
        return IntArray(bitmap.width * bitmap.height) { bitmap.getColor(it % bitmap.width, it / bitmap.width) }
    }

    private fun preview(text: String): IntArray {
        val read = MarkdownViewState()
        return CodeScene(CodeEditor(text, MarkdownLanguage), theme, WIDTH, 700, content = { _: FocusRequester -> MarkdownView(text, theme, Modifier, state = read) }).use { scene ->
            scene.renderUntil("the preview read") { read.readText == text }
            pixels(scene.render())
        }
    }

    /** The rows from the first to the last with [colour] in the 4 px at the left of the page. */
    private fun line(pixels: IntArray, colour: Int): IntRange? {
        val rows = (0 until pixels.size / WIDTH).filter { y -> (32 until 36).all { pixels[y * WIDTH + it] == colour } }
        return if (rows.isEmpty()) null else rows.first()..rows.last()
    }

    @Test
    fun anAlertStandsAsTallAsGitHubsAndTheLiveViewIsThePreviewToThePixel() {
        val text = AlertKind.entries.joinToString("\n") { "> [!${it.name}]\n> One **two**.\n" } + "\nAfter.\n"
        val rendered = preview(text)
        val look = MarkdownLook.of(theme)
        for ((index, kind) in AlertKind.entries.withIndex()) {
            // 8 px, the title's 16, its margin's 16, the text's 24, 8 px; 16 px to the next.
            val top = 32 + index * (72 + 16)
            assertEquals(top until top + 72, line(rendered, look.alert(kind).line.value.shr(32).toInt()), kind.name)
        }
        val (_, scene) = live(text, text.indexOf("After"))
        scene.use {
            scene.key(VK_ESCAPE)
            val away = pixels(scene.render())
            assertEquals(0, rendered.indices.count { rendered[it] != away[it] }, "pixels that differ from the preview")
        }
    }

    @Test
    fun theMarkerShowsInTheTitlesPlaceWithTheCaretInItAndNothingMoves() {
        val text = "> [!NOTE]\n> body\n\nAfter\n"
        val (editor, scene) = live(text, text.indexOf("body"))
        scene.use {
            val body = scene.render().let { pixels(it) }
            val after = editor.buffer.placeOf(text.indexOf("After"))
            // Backspace at the text's start goes into the marker and takes nothing.
            scene.key(VK_BACK_SPACE)
            scene.render()
            assertEquals(text, editor.text)
            assertEquals(text.indexOf("]") + 1, editor.buffer.offsetOf(editor.primary.caret))
            val marker = pixels(scene.render())
            val changed = body.indices.filter { body[it] != marker[it] }.map { it / WIDTH }
            assertTrue(changed.min() >= 32 + 8 - 4 && changed.max() < 32 + 8 + 16 + 16 + 24, "only the title and the caret: ${changed.min()}..${changed.max()}")
            scene.key(VK_DOWN)
            scene.render()
            assertEquals(1, editor.primary.caret.line, "down goes to the text")
            scene.key(VK_DOWN)
            scene.render()
            assertEquals(after.line, editor.primary.caret.line, "down leaves the alert")
        }
    }

    @Test
    fun anAlertIsTypedFromItsMarkerOn() {
        val (editor, scene) = live("> [!NOTE]", 9)
        scene.use {
            val note = MarkdownLook.of(theme).alert(AlertKind.NOTE).line.value.shr(32).toInt()
            assertEquals(null, line(pixels(scene.render()), note), "a marker alone is a quote")
            scene.key(VK_ENTER, char = '\n')
            scene.render()
            assertEquals("> [!NOTE]\n> ", editor.text)
            assertEquals(32 until 32 + 72, assertNotNull(line(pixels(scene.render()), note)), "an alert, its text's empty line in it")
            scene.type("x")
            scene.render()
            assertEquals("> [!NOTE]\n> x", editor.text)
            assertEquals(32 until 32 + 72, line(pixels(scene.render()), note), "as tall with its text")
            scene.key(VK_BACK_SPACE)
            scene.render()
            scene.key(VK_BACK_SPACE)
            scene.render()
            assertEquals("> [!NOTE]", editor.text, "the empty line goes at once")
            assertEquals(9, editor.buffer.offsetOf(editor.primary.caret))
        }
    }

    /** The rows the caret's bar takes in [colour] (the theme's caret, no text's). */
    private fun caretRows(scene: CodeScene): IntRange? {
        val caret = theme.palette.caret.value.shr(32).toInt()
        val shown = pixels(scene.render())
        val rows = shown.indices.filter { shown[it] == caret }.map { it / WIDTH }
        return if (rows.isEmpty()) null else rows.min()..rows.max()
    }

    @Test
    fun theCaretStandsOnAQuotesEmptyLine() {
        // One line each 24 px, 16 px between the paragraphs.
        val cases = listOf(
            "> " to (32 until 56),
            "> body\n>\n> " to (72 until 96),
            "> > body\n> >\n> > " to (72 until 96),
            "- > body\n  >\n  > " to (72 until 96),
        )
        for ((text, rows) in cases) {
            val (editor, scene) = live(text, text.length)
            scene.use {
                assertEquals(rows, caretRows(scene), text)
                scene.type("x")
                scene.render()
                assertEquals(text + "x", editor.text)
                editor.selectOne(editor.buffer.placeOf(text.length))
                scene.frames(2)
                assertEquals(rows, caretRows(scene), "the letter takes the caret's line: $text")
            }
        }
        val (editor, scene) = live("> body", 6)
        scene.use {
            scene.key(VK_ENTER, char = '\n')
            scene.render()
            assertEquals("> body\n>\n> ", editor.text)
            assertEquals(72 until 96, caretRows(scene), "after Enter")
        }
    }

    private companion object {
        const val WIDTH = 900
    }
}
