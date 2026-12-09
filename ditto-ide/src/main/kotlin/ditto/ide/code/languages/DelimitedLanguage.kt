package ditto.ide.code.languages

import ditto.ide.code.DefaultKeys
import ditto.ide.code.HighlightKey
import ditto.ide.code.Language
import ditto.ide.code.Lexer
import ditto.ide.code.LineTokens

/**
 * Delimiter-separated values (CSV, TSV) as their source shows: each column in a colour of its own, as VS Code's
 * Rainbow CSV and IntelliJ's CSV editor colour them, so a value's column reads at a glance. Ten colours, then again
 * from the first; a quoted value keeps its column's colour over the lines it runs on.
 */
class DelimitedLanguage private constructor(id: String, name: String, val separator: Char, vararg extensions: String) : Language(id, name, *extensions) {
    override fun lexer(): Lexer = lexer
    override val lineComment: String? = null
    override val blockComment: Pair<String, String>? = null
    override val brackets: String = ""
    // Typed as plain text was before it had colours: a quote typed is one quote.
    override val quotes: String = ""

    private val lexer = ColumnLexer(separator)

    /**
     * Each line read from the column and quoting the line before left it in: the state is the column, times two, plus
     * one while a quoted value is open. Quotes count only where they open a value, as the table reads them.
     */
    private class ColumnLexer(private val separator: Char) : Lexer {
        override val start: Any = 0
        // Keeps nothing but its locals: a long line may be read on a thread of its own.
        override val concurrent: Boolean get() = true

        override fun line(line: String, state: Any, out: LineTokens): Any {
            val begun = state as Int
            var column = if (begun and 1 == 1) begun shr 1 else 0
            var quoted = begun and 1 == 1
            var fieldStart = 0
            var i = 0
            val n = line.length
            while (i < n) {
                val c = line[i]
                if (quoted) {
                    if (c == '"') {
                        // A doubled quote is a quote in the value; one alone closes it.
                        if (i + 1 < n && line[i + 1] == '"') i++ else quoted = false
                    }
                } else if (c == separator) {
                    if (i > fieldStart) out.add(fieldStart, i, COLUMNS[column % COLUMNS.size])
                    column++
                    fieldStart = i + 1
                } else if (c == '"' && i == fieldStart) {
                    quoted = true
                }
                i++
            }
            if (n > fieldStart) out.add(fieldStart, n, COLUMNS[column % COLUMNS.size])
            return if (quoted) (column shl 1) or 1 else 0
        }
    }

    companion object {
        /** Each column's colour, as Rainbow CSV picks them from the theme: plain text first, then kinds of code. */
        val COLUMNS: List<HighlightKey> = listOf(
            DefaultKeys.TEXT, DefaultKeys.KEYWORD, DefaultKeys.FUNCTION_DECLARATION, DefaultKeys.LINE_COMMENT, DefaultKeys.STRING,
            DefaultKeys.PARAMETER, DefaultKeys.NUMBER, DefaultKeys.CLASS_NAME, DefaultKeys.DOC_COMMENT_TAG, DefaultKeys.INSTANCE_FIELD,
        ).mapIndexed { i, fallback -> HighlightKey.of("CSV_COLUMN_${i + 1}", fallback) }

        val CSV = DelimitedLanguage("csv", "CSV", ',', "csv")
        val TSV = DelimitedLanguage("tsv", "TSV", '\t', "tsv", "tab")
        private val SEMICOLONS = DelimitedLanguage("csv-semicolon", "CSV (semicolons)", ';')
        private val PIPES = DelimitedLanguage("csv-pipe", "CSV (pipes)", '|')

        /** The language that colours values separated by [separator]. */
        fun of(separator: Char): DelimitedLanguage = when (separator) {
            ',' -> CSV
            '\t' -> TSV
            ';' -> SEMICOLONS
            '|' -> PIPES
            else -> others.getOrPut(separator) { DelimitedLanguage("csv-${separator.code}", "Separated by $separator", separator) }
        }

        private val others = java.util.concurrent.ConcurrentHashMap<Char, DelimitedLanguage>()
    }
}
