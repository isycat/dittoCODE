package ditto.ide.markdown

import ditto.ide.CodeDocuments
import ditto.commonmark.node.Node
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertNotSame

class MarkdownReadAheadTest {
    @TempDir
    lateinit var directory: Path

    private val source = "# Read ahead\r\n\r\nSome *text* with a [link][a] and a footnote.[^1]\r\n\r\n- [ ] a task\r\n\r\n| a | b |\r\n|---|---|\r\n| 1 | 2 |\r\n\r\n[a]: https://example.com\r\n[^1]: The note.\r\n"

    @Test
    fun aFileReadAheadIsTheDocumentAParseOfItsTextGives() {
        val file = directory.resolve("notes.md").also { Files.writeString(it, source) }
        Markdown.readAhead(file).join()
        val text = CodeDocuments.lines(source)
        val taken = Markdown.parse(text)
        val again = Markdown.parse(text)
        assertNotSame(taken, again, "the reading ahead is taken once")
        assertEquals(dump(again), dump(taken))
    }

    @Test
    fun otherTextIsReadAsEver() {
        val file = directory.resolve("other.md").also { Files.writeString(it, source) }
        Markdown.readAhead(file).join()
        assertEquals(dump(Markdown.parse(CodeDocuments.lines(source))), dump(Markdown.parse(CodeDocuments.lines(source))))
        val other = "Just *this*.\n"
        assertEquals("Document[] Paragraph[0:0-12] Text[0:0-5] Emphasis[0:5-11] Text[0:6-10] Text[0:11-12]", dump(Markdown.parse(other)))
    }

    @Test
    fun aFileThatIsNotMarkdownIsNotReadAhead() {
        val file = directory.resolve("Main.kt").also { Files.writeString(it, "# not a heading\n") }
        Markdown.readAhead(file).join()
        assertEquals("Document[] Heading[0:0-15] Text[0:2-15]", dump(Markdown.parse("# not a heading\n")))
    }

    /** Each node's kind and source span, depth first. */
    private fun dump(node: Node): String = buildString {
        fun visit(n: Node) {
            if (isNotEmpty()) append(' ')
            append(n::class.simpleName).append(n.sourceSpans.joinToString(",", "[", "]") { "${it.lineIndex}:${it.columnIndex}-${it.columnIndex + it.length}" })
            var child = n.firstChild
            while (child != null) { visit(child); child = child.next }
        }
        visit(node)
    }
}
