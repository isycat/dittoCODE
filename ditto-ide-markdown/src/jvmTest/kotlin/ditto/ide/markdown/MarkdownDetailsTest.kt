package ditto.ide.markdown

import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import ditto.commonmark.node.BlockQuote
import ditto.commonmark.node.Code
import ditto.commonmark.node.Heading
import ditto.commonmark.node.HtmlBlock
import ditto.commonmark.node.Link
import ditto.commonmark.node.Node
import ditto.commonmark.node.Paragraph
import ditto.commonmark.node.StrongEmphasis
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeScene
import ditto.ide.code.VsCodeThemes
import org.jetbrains.skia.Image
import java.awt.event.KeyEvent.VK_BACK_SPACE
import java.awt.event.KeyEvent.VK_DELETE
import java.awt.event.KeyEvent.VK_ENTER
import java.awt.event.KeyEvent.VK_ESCAPE
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Collapsible sections (`<details>`): read as GitHub reads them, opened and closed in both views, and edited in place. */
class MarkdownDetailsTest {
    private val theme by lazy { VsCodeThemes.theme(VsCodeThemes.githubDark(), name = "GitHub Dark Default", source = "test") }

    private fun top(text: String): List<Node> = kids(Markdown.parse(text))
    private fun kids(node: Node): List<Node> = generateSequence(node.firstChild) { it.next }.toList()
    private fun source(text: String, node: Node) = text.substring(startOf(node)!!, endOf(node)!!)

    @Test
    fun aSectionHoldsTheBlocksBetweenItsTags() {
        val text = "Before\n\n<details>\n<summary>More</summary>\n\nBody **bold**\n\n- item\n\n</details>\n\nAfter\n"
        val (before, details, after) = top(text)
        assertIs<Paragraph>(before)
        assertIs<Paragraph>(after)
        assertIs<HtmlDetails>(details)
        assertEquals(false, details.open)
        assertEquals("<details>\n<summary>More</summary>", source(text, details.head))
        assertEquals("More", source(text, kids(details.head).single()))
        assertEquals(listOf("Body **bold**", "- item"), details.body.map { source(text, it) })
        assertEquals("</details>", source(text, details.lastChild!!))
        assertEquals(true, assertIs<HtmlDetails>(top("<details open>\n\nx\n\n</details>\n").single()).open)
    }

    @Test
    fun aSectionOfHtmlAloneAndOneInAnother() {
        val one = assertIs<HtmlDetails>(top("<details><summary>One</summary>text &amp; more<p>two</p></details>\n").single())
        assertEquals(2, one.body.size)
        val text = "<details>\n<summary>Outer</summary>\n\n<details>\n<summary>Inner</summary>\n\nx\n\n</details>\n\ny\n\n</details>\n"
        val outer = assertIs<HtmlDetails>(top(text).single())
        val inner = assertIs<HtmlDetails>(outer.body[0])
        assertEquals("x", source(text, inner.body.single()))
        assertEquals("y", source(text, outer.body[1]))
        assertEquals(2, top("<details><summary>A</summary>a</details>\n<details><summary>B</summary>b</details>\n").count { it is HtmlDetails })
        val listed = Markdown.parse("- a\n\n  <details>\n  <summary>S</summary>\n\n  x\n\n  </details>\n").firstChild!!.firstChild!!
        assertIs<HtmlDetails>(kids(listed)[1])
    }

    @Test
    fun whatIsNoWholeSectionStaysAsItIs() {
        for (text in listOf("<details>\n<summary>S</summary>\n\nx\n", "x\n\n</details>\n", "<!-- <details> </details> -->\n", "```\n<details></details>\n```\n")) {
            assertEquals(0, top(text).count { it is HtmlDetails }, text)
        }
        assertEquals(0, kids(assertIs<HtmlDetails>(top("<details>\n\nx\n\n</details>\n").single()).head).size, "no summary")
    }

    @Test
    fun aSummarysTagsAreDrawnAndItsMarkdownIsNot() {
        val text = "<details>\n<summary><b>Bold</b> **x** <code>a&lt;b</code> <a href=\"http://a\">l</a> :tada:</summary>\n\nx\n\n</details>\n"
        val line = kids(assertIs<HtmlDetails>(top(text).single()).head).single()
        val inlines = kids(line)
        assertEquals("<b>Bold</b>", source(text, inlines.first { it is StrongEmphasis }))
        assertEquals(1, inlines.count { it is StrongEmphasis })
        assertEquals("a<b", (inlines.first { it is Code } as Code).literal)
        assertEquals("http://a", (inlines.first { it is Link } as Link).destination)
        assertEquals(1, inlines.count { it is Emoji })
        val heading = kids(assertIs<HtmlDetails>(top("<details><summary><h2>Big</h2></summary>\n\nx\n\n</details>\n").single()).head).single()
        assertEquals(2, assertIs<Heading>(heading).level)
        val apart = assertIs<HtmlDetails>(top("<details>\n<summary>\n\n## Big\n\n</summary>\n\nx\n\n</details>\n").single())
        assertEquals(2, assertIs<Heading>(kids(apart.head).single()).level)
        assertEquals(1, apart.body.size)
    }

    /** As on GitHub, where only a quote of the document's own is an alert. */
    @Test
    fun aNoteInASectionIsAQuote() {
        val quote = assertIs<HtmlDetails>(top("<details>\n\n> [!NOTE]\n> x\n\n</details>\n\n> [!TIP]\n> y\n").first()).body.single()
        assertIs<BlockQuote>(quote)
        assertIs<Paragraph>(quote.firstChild)
        assertIs<AlertTitle>(top("<details>\n\nz\n\n</details>\n\n> [!TIP]\n> y\n")[1].firstChild)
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

    private fun previewed(text: String): CodeScene {
        val read = MarkdownViewState()
        val scene = CodeScene(CodeEditor(text, MarkdownLanguage), theme, WIDTH, 700, content = { _: FocusRequester -> MarkdownView(text, theme, Modifier, state = read) })
        scene.renderUntil("the preview read") { read.readText == text }
        return scene
    }

    /** The first row of each run of rows with ink in it. */
    private fun rows(pixels: IntArray): List<Int> {
        val ground = pixels[0]
        val inked = (0 until pixels.size / WIDTH).filter { y -> (32 until WIDTH - 40).any { pixels[y * WIDTH + it] != ground } }
        return inked.filter { it - 1 !in inked }
    }

    @Test
    fun aClickOpensAndClosesASectionInThePreview() {
        val text = "<details>\n<summary>More</summary>\n\nHxH\n\n</details>\n\nHxH\n"
        previewed(text).use { scene ->
            val closed = rows(pixels(scene.render()))
            assertEquals(2, closed.size, "the summary and the text after: $closed")
            scene.click(60f, 44f)
            scene.frames(3)
            val open = rows(pixels(scene.render()))
            assertEquals(3, open.size, "$open")
            // The body's line comes straight under the summary's 24 px, then 24 and the 16 between blocks.
            assertEquals(closed[1] - 16, open[1])
            assertEquals(closed[1] + 24, open[2])
            // Beside its text, too far from the first to be a double click, which selects a word.
            scene.click(400f, 44f)
            scene.frames(3)
            assertEquals(closed, rows(pixels(scene.render())))
        }
    }

    private val sample = "<details open>\n<summary><b>One</b> <code>two</code></summary>\n\nBody\n\n- a\n- b\n\n</details>\n\n<details>\n<summary>Shut</summary>\n\nHidden\n\n</details>\n\n<details>\n\nx\n\n</details>\n\nAfter\n"

    @Test
    fun theLiveViewIsThePreviewToThePixel() {
        val rendered = previewed(sample).use { pixels(it.render()) }
        val (_, scene) = live(sample, sample.indexOf("After"))
        scene.use {
            scene.key(VK_ESCAPE)
            val away = pixels(scene.render())
            assertEquals(0, rendered.indices.count { rendered[it] != away[it] }, "pixels that differ from the preview")
        }
    }

    @Test
    fun theTriangleOpensASectionInTheLiveViewAndItStaysSoThroughEdits() {
        val text = "Top\n\n<details>\n<summary>More</summary>\n\nHxH\n\n</details>\n\nHxH\n"
        val (editor, scene) = live(text, 0)
        scene.use {
            val closed = rows(pixels(scene.render())).size
            scene.click(37f, 32f + 40 + 12)
            scene.frames(3)
            assertEquals(closed + 1, rows(pixels(scene.render())).size, "opened")
            assertEquals(text, editor.text)
            editor.selectOne(editor.buffer.placeOf(0))
            scene.type("x")
            scene.frames(3)
            assertEquals(closed + 1, rows(pixels(scene.render())).size, "open after an edit above")
            scene.click(37f, 32f + 40 + 12)
            scene.frames(3)
            assertEquals(closed, rows(pixels(scene.render())).size, "closed")
        }
    }

    @Test
    fun aSummaryIsEditedInPlace() {
        val text = "<details>\n<summary>More</summary>\n\nBody\n\n</details>\n"
        val end = text.indexOf("</summary>")
        val (editor, scene) = live(text, end)
        fun at() = editor.buffer.offsetOf(editor.primary.caret)
        scene.use {
            scene.type("x")
            scene.render()
            assertEquals(text.replace("More", "Morex"), editor.text)
            scene.key(VK_DELETE)
            scene.render()
            assertEquals(text.replace("More", "Morex"), editor.text, "Delete leaves the closing tag")
            scene.key(VK_ENTER, char = '\n')
            scene.render()
            assertEquals(text.replace("More</summary>", "Morex</summary>\n\n"), editor.text)
            scene.type("y")
            scene.render()
            assertEquals(listOf("y", "Body"), assertIs<HtmlDetails>(top(editor.text).single()).body.map { source(editor.text, it) })
            scene.key(VK_BACK_SPACE)
            scene.render()
            scene.key(VK_BACK_SPACE)
            scene.render()
            assertEquals(text.replace("More", "Morex"), editor.text, "the empty paragraph goes at once")
            editor.selectOne(editor.buffer.placeOf(editor.text.indexOf("Body")))
            scene.frames(2)
            scene.key(VK_BACK_SPACE)
            scene.render()
            assertEquals(editor.text.indexOf("</summary>"), at(), "to the summary's end")
            editor.selectOne(editor.buffer.placeOf(editor.text.indexOf("More")))
            scene.frames(2)
            scene.key(VK_BACK_SPACE)
            scene.render()
            assertEquals(text.replace("More", "Morex"), editor.text, "Backspace leaves the opening tag")
            assertTrue(at() < editor.text.indexOf("More"))
        }
    }

    @Test
    fun aSectionsParagraphsAreEditedAsTheDocumentsAre() {
        val text = "Top\n\n<details>\n<summary>S</summary>\n\none\n\ntwo\n\n</details>\n\nEnd\n"
        val (editor, scene) = live(text, text.indexOf("two"))
        scene.use {
            scene.key(VK_BACK_SPACE)
            scene.render()
            assertEquals(text.replace("one\n\ntwo", "onetwo"), editor.text, "joined with the one before")
            scene.key(VK_ENTER, char = '\n')
            scene.render()
            assertEquals(text, editor.text)
            editor.selectOne(editor.buffer.placeOf(text.indexOf("two") + 3))
            scene.frames(2)
            scene.key(VK_DELETE)
            scene.render()
            assertEquals(text, editor.text, "Delete leaves the closing tag")
            editor.selectOne(editor.buffer.placeOf(text.indexOf("one") + 3))
            scene.frames(2)
            scene.key(VK_DELETE)
            scene.render()
            assertEquals(text.replace("one\n\ntwo", "onetwo"), editor.text, "joined with the one after")
        }
    }

    @Test
    fun closingASectionTakesTheCaretInItToItsSummary() {
        val text = "<details open>\n<summary>More</summary>\n\nHxH\n\n</details>\n\nHxH\n"
        val (editor, scene) = live(text, text.indexOf("HxH") + 1)
        scene.use {
            scene.click(37f, 44f)
            scene.frames(3)
            assertEquals(text.indexOf("</summary>"), editor.buffer.offsetOf(editor.primary.caret))
            assertEquals(2, rows(pixels(scene.render())).size, "closed")
            assertEquals(text, editor.text)
            // A caret put past its summary, by search or the arrows, opens it.
            editor.selectOne(editor.buffer.placeOf(text.indexOf("HxH")))
            scene.frames(3)
            assertEquals(3, rows(pixels(scene.render())).size, "open with the caret in it")
        }
    }

    @Test
    fun aSectionIsTypedFromItsTagOn() {
        val (editor, scene) = live("a\n\n", 3)
        scene.use {
            for (line in listOf("<details>", "<summary>S</summary>", "", "x", "", "</details>")) {
                for (char in line) scene.type(char.toString())
                editor.change(ditto.ide.code.EditKind.NEW_LINE, listOf(CodeEditor.Replacement(editor.primary.caret, editor.primary.caret, "\n")), listOf(ditto.ide.code.Selection(ditto.ide.code.Place(editor.primary.caret.line + 1, 0))))
                scene.frames(2)
            }
            editor.selectOne(editor.buffer.placeOf(0))
            scene.frames(2)
            val shown = rows(pixels(scene.render()))
            assertEquals(2, shown.size, "the paragraph and the closed section: $shown in ${editor.text}")
        }
    }

    private companion object {
        const val WIDTH = 900
    }
}
