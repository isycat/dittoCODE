package ditto.ide.table

import ditto.ide.code.CodeEditor
import ditto.ide.code.Language
import ditto.ide.code.LineTokens
import ditto.ide.code.languages.DelimitedLanguage
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

/** The source of a CSV or TSV file shows each column in a colour of its own, quoted values over several lines too. */
class ColumnColoursTest {
    private fun spans(language: DelimitedLanguage, vararg lines: String): List<List<Triple<Int, Int, String>>> {
        val lexer = language.lexer()
        var state = lexer.start
        return lines.map { line ->
            val out = LineTokens()
            state = lexer.line(line, state, out)
            (0 until out.size / 3).map { i -> Triple(out.data[i * 3], out.data[i * 3 + 1], ditto.ide.code.HighlightKey.byId(out.data[i * 3 + 2]).name) }
        }
    }

    @Test
    fun eachColumnHasItsColourQuotedLineBreaksKeepIt() {
        val c = DelimitedLanguage.COLUMNS.map { it.name }
        assertEquals(
            listOf(
                listOf(Triple(0, 1, c[0]), Triple(2, 10, c[1])),
                listOf(Triple(0, 2, c[1]), Triple(3, 4, c[2])),
                listOf(Triple(0, 1, c[0]), Triple(3, 4, c[2])),
            ),
            spans(DelimitedLanguage.CSV, "a,\"x,\"\"y,z", "w\",b", "1,,2"),
        )
        assertEquals(listOf(listOf(Triple(0, 3, c[0]), Triple(4, 5, c[1]))), spans(DelimitedLanguage.TSV, "a,b\tc"))
    }

    @Test
    fun theTableSetsTheSourcesColoursByItsSeparator() {
        assertSame(DelimitedLanguage.TSV, Language.forFile("x.tsv"))
        val state = TableState(CodeEditor("a;b;c\n1;2;3\n", Language.forFile("x.csv")), "x.csv")
        assertEquals(';', (state.editor.language as DelimitedLanguage).separator)
        state.chooseFormat(DelimitedFormat.CSV)
        assertSame(DelimitedLanguage.CSV, state.editor.language)
    }
}
