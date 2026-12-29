package ditto.ide.markdown

import ditto.commonmark.node.FencedCodeBlock
import ditto.commonmark.node.HtmlBlock
import ditto.commonmark.node.Paragraph
import ditto.commonmark.node.Text
import java.nio.file.Path
import kotlin.io.path.readText
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

/** HTML tables whose cells hold Markdown read as GitHub reads them: one table of rows and cells, the Markdown in its cells. */
class HtmlTablesTest {
    private val text = Path.of(System.getProperty("user.dir")).resolve("src/jvmTest/resources/markdown/html-tables.md").readText()

    @Test
    fun theBlocksBetweenATablesOpeningAndClosingAreItsCells() {
        val blocks = topBlocks(Markdown.parse(text))
        val tables = blocks.filterIsInstance<HtmlTable>()
        assertEquals(1, tables.size, "one HTML table among ${blocks.map { it::class.simpleName }}")
        val table = tables.single()
        assertEquals(listOf(2, 2, 2), table.rows.map { it.cells.size })
        val head = table.rows[0].cells
        assertTrue(head.all { it.head })
        assertEquals(listOf("Kotlin · before", "Rust · after"), head.map { cell -> ((cell.blocks.single() as Paragraph).firstChild as Text).literal })
        for (row in table.rows.drop(1)) for (cell in row.cells) {
            assertTrue(!cell.head)
            assertTrue(cell.blocks.single() is FencedCodeBlock)
        }
        assertEquals(listOf("kotlin", "rust", "kotlin", "rust"), table.rows.drop(1).flatMap { it.cells }.map { (it.blocks.single() as FencedCodeBlock).info })
        assertTrue(table.before.isEmpty())
        // The paragraph after the table stands after it, not in it.
        assertTrue(blocks[blocks.indexOf(table) + 1] is Paragraph)
    }

    @Test
    fun anHtmlBlockOutsideATableStaysOne() {
        val blocks = topBlocks(Markdown.parse("<div>\n\nText\n\n</div>\n"))
        assertTrue(blocks.none { it is HtmlTable })
    }

    @Test
    fun aHugeTextIsNotCutInsideATable() {
        val filler = (1..300).joinToString("\n\n") { "Paragraph $it." }
        val lines = "$filler\n\n$text\n\n$filler".lines()
        val opening = lines.indexOf("<table>")
        val closing = lines.indexOf("</table>")
        val starts = MarkdownSections.starts(lines, least = 1)
        assertTrue(starts.none { it in opening + 1..closing }, "a part starts inside the table: ${starts.filter { it in opening + 1..closing }}")
    }

    @Test
    fun aTableWrittenWithoutABlankLineIsDrawnToo() {
        for (table in listOf("<table><tr><td>one line</td></tr></table>", "<table>\n<tr><td>one line</td></tr>\n</table>")) {
            val read = HtmlTables.single(html(table))!!
            val cell = read.rows.single().cells.single()
            assertEquals("one line", ((cell.blocks.single() as Paragraph).firstChild as Text).literal)
            assertEquals(table.indexOf("one line"), cell.at)
        }
    }

    @Test
    fun htmlThatCannotBeDrawnShowsItsSource() {
        for (table in listOf(
            "<table><tr><td colspan=\"2\">a</td></tr></table>",
            "<table><tr><td><ul><li>a</li></ul></td></tr></table>",
            "<table><tr><td>a</td></tr></table> and more",
            "<table><tr><td><table><tr><td>a</td></tr></table></td></tr></table>",
        )) assertTrue(HtmlTables.single(html(table)) == null, table)
        for (shown in listOf("<div>words</div>", "<p><img src=\"a.png\"></p>", "<hr>")) assertTrue(HtmlTables.shows(shown), shown)
        for (hidden in listOf("<!-- words -->", "<div align=\"center\">", "</div>", "<br/>")) assertTrue(!HtmlTables.shows(hidden), hidden)
        // Find reads what shows: a table's words, other HTML's source.
        val found = ShownText("<table><tr><td>one</td></tr></table>\n\n<div>two</div>\n\n<!-- three -->\n").text
        assertEquals("one\n<div>two</div>", found)
    }

    private fun html(text: String) = topBlocks(Markdown.parse(text)).first() as HtmlBlock
}
