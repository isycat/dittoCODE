package ditto.ide.code.languages

import ditto.ide.code.DefaultKeys
import ditto.ide.code.FoldingProvider
import ditto.ide.code.HighlightKey
import ditto.ide.code.Language
import ditto.ide.code.Lexer
import ditto.ide.code.LineTokens
import ditto.ide.toml.TomlLines

/**
 * TOML (1.1), as Cargo, Gradle's version catalogs and Python's projects write it. Under a VS Code theme it is coloured
 * through Taplo's TextMate grammar, as Even Better TOML colours it; under a JetBrains scheme as IntelliJ IDEA's TOML
 * plugin colours it (`TomlHighlighter`, `TomlHighlightingAnnotator`): bare keys (numbers and dates written as keys
 * too), strings with their escapes, quoted keys as strings, numbers, booleans, dates and comments; brackets and `=`
 * are plain.
 */
object TomlLanguage : Language("toml", "TOML", "toml") {
    override val folding: FoldingProvider get() = ditto.ide.toml.TomlFolding

    val KEY = HighlightKey.of("org.toml.KEY", DefaultKeys.KEYWORD)
    val COMMENT = HighlightKey.of("org.toml.COMMENT", DefaultKeys.LINE_COMMENT)
    val BOOLEAN = HighlightKey.of("org.toml.BOOLEAN", DefaultKeys.PREDEFINED_SYMBOL)
    val NUMBER = HighlightKey.of("org.toml.NUMBER", DefaultKeys.NUMBER)
    val DATE = HighlightKey.of("org.toml.DATE", DefaultKeys.PREDEFINED_SYMBOL)
    val STRING = HighlightKey.of("org.toml.STRING", DefaultKeys.STRING)
    val VALID_ESCAPE = HighlightKey.of("org.toml.VALID_STRING_ESCAPE", DefaultKeys.VALID_STRING_ESCAPE)
    val INVALID_ESCAPE = HighlightKey.of("org.toml.INVALID_STRING_ESCAPE", DefaultKeys.INVALID_STRING_ESCAPE)

    override fun lexer(): Lexer = TomlLexer
    override val lineComment: String = "#"
    override val blockComment: Pair<String, String>? = null
    override val brackets: String = "[]{}"

    // Taplo's formatter's indent.
    override val indent: String = "  "
    override fun indentsAfter(before: String): Boolean = before.trimEnd().lastOrNull().let { it == '[' || it == '{' }

    /**
     * TOML line by line. A state says which multi-line string is open (`"""` or `'''`), which arrays and inline tables
     * are open, innermost last (`[` or `{`, as TOML 1.1 lets either run over lines), and whether a key comes next.
     */
    internal object TomlLexer : Lexer {
        data class State(val string: String?, val nesting: String, val expectsKey: Boolean)

        private val TOP_KEY = State(null, "", true)
        private val TOP_VAL = State(null, "", false)

        override val start: Any = TOP_KEY
        // Keeps nothing but its locals: a long line may be read on a thread of its own.
        override val concurrent: Boolean get() = true

        override fun line(line: String, state: Any, out: LineTokens): Any {
            val prev = state as State
            var string = prev.string
            var nesting: StringBuilder? = if (prev.nesting.isEmpty()) null else StringBuilder(prev.nesting)
            var expectsKey = prev.expectsKey
            var i = 0
            val n = line.length
            if (string != null) {
                val end = multiline(line, 0, string, out)
                if (end < 0) return state
                i = end
                string = null
            } else if (nesting == null) expectsKey = true
            else {
                // A line that can only start a statement is outside any array or inline table left open as it is typed.
                val first = line.indexOfFirst { it != ' ' && it != '\t' }
                if (first >= 0 && (TomlLines.isHeader(line.substring(first)) || nesting.last() == '[' && TomlLines.isPair(line.substring(first)))) {
                    nesting.setLength(0)
                    expectsKey = true
                }
            }
            // A header's brackets, with keys between them.
            var header = false
            while (i < n) {
                val c = line[i]
                when {
                    c == ' ' || c == '\t' || c == '\r' -> i++
                    c == '#' -> { out.add(i, n, COMMENT); i = n }
                    expectsKey && (nesting == null || nesting.isEmpty()) && !header && c == '[' -> { header = true; i += if (i + 1 < n && line[i + 1] == '[') 2 else 1 }
                    header && c == ']' -> { header = false; expectsKey = false; i++ }
                    c == '.' && expectsKey -> i++
                    c == '=' -> { expectsKey = false; i++ }
                    c == '"' || c == '\'' -> {
                        if (!expectsKey && line.startsWith(if (c == '"') "\"\"\"" else "'''", i)) {
                            val quotes = if (c == '"') "\"\"\"" else "'''"
                            val end = multiline(line, i + 3, quotes, out, from = i)
                            if (end < 0) return State(quotes, if (nesting == null || nesting.isEmpty()) "" else nesting.toString(), false)
                            i = end
                        } else i = quoted(line, i, c, out)
                    }
                    expectsKey && isBare(c) -> {
                        var j = i + 1
                        while (j < n && isBare(line[j])) j++
                        out.add(i, j, KEY)
                        i = j
                    }
                    c == '[' -> { (nesting ?: StringBuilder().also { nesting = it }).append('['); expectsKey = false; i++ }
                    c == '{' -> { (nesting ?: StringBuilder().also { nesting = it }).append('{'); expectsKey = true; i++ }
                    c == ']' || c == '}' -> { if (nesting != null && nesting.isNotEmpty()) nesting.deleteAt(nesting.length - 1); expectsKey = false; i++ }
                    c == ',' -> { expectsKey = nesting?.lastOrNull() == '{'; i++ }
                    isScalar(c) -> {
                        var j = i + 1
                        while (j < n && isScalar(line[j])) j++
                        // A date and a time apart by a space are one value.
                        if (j - i == 10 && DAY.matches(line.substring(i, j)) && j + 3 < n && line[j] == ' ' && line[j + 1].isDigit() && line[j + 2].isDigit() && line[j + 3] == ':') {
                            j++
                            while (j < n && isScalar(line[j])) j++
                        }
                        out.add(i, j, scalar(line.substring(i, j)))
                        i = j
                    }
                    else -> { out.add(i, i + 1, DefaultKeys.BAD_CHARACTER); i++ }
                }
            }
            if (nesting == null || nesting.isEmpty()) {
                return if (expectsKey) TOP_KEY else TOP_VAL
            }
            val nextNesting = nesting.toString()
            return if (prev.string == null && nextNesting == prev.nesting && expectsKey == prev.expectsKey) {
                prev
            } else {
                State(null, nextNesting, expectsKey)
            }
        }

        private fun scalar(token: String): HighlightKey = when {
            token == "true" || token == "false" -> BOOLEAN
            token.length >= 5 && (token[2] == ':' || token[4] == '-') && token.first().isDigit() -> DATE
            NUMBER_START.matches(token) -> NUMBER
            else -> DefaultKeys.BAD_CHARACTER
        }

        /** A one-line string from its opening [quote], a basic one's escapes coloured as theirs; its end. */
        private fun quoted(line: String, from: Int, quote: Char, out: LineTokens): Int {
            val n = line.length
            var i = from + 1
            var run = from
            while (i < n && line[i] != quote) {
                if (quote == '"' && line[i] == '\\') {
                    out.add(run, i, STRING)
                    i = escape(line, i, out, multiline = false)
                    run = i
                } else i++
            }
            val end = if (i < n) i + 1 else n
            out.add(run, end, STRING)
            return end
        }

        /**
         * A multi-line string's text on this line, from [at] (its opening at [from], on the line it opens on), to its
         * closing [quotes] and up to two more of them, which are its own; its end, or -1 where it runs on.
         */
        private fun multiline(line: String, at: Int, quotes: String, out: LineTokens, from: Int = at): Int {
            val n = line.length
            var i = at
            var run = from
            while (i < n) {
                if (line.startsWith(quotes, i)) {
                    var end = i + 3
                    while (end < n && end < i + 5 && line[end] == quotes[0]) end++
                    out.add(run, end, STRING)
                    return end
                }
                if (quotes[0] == '"' && line[i] == '\\') {
                    out.add(run, i, STRING)
                    i = escape(line, i, out, multiline = true)
                    run = i
                } else i++
            }
            out.add(run, n, STRING)
            return -1
        }

        /** An escape at [at]: coloured valid or invalid as TOML 1.1 reads it; its end. */
        private fun escape(line: String, at: Int, out: LineTokens, multiline: Boolean): Int {
            val n = line.length
            if (at + 1 >= n) {
                // A multi-line string's line-ending backslash trims the newline after it.
                out.add(at, n, if (multiline) VALID_ESCAPE else INVALID_ESCAPE)
                return n
            }
            val c = line[at + 1]
            val digits = when (c) { 'x' -> 2; 'u' -> 4; 'U' -> 8; else -> 0 }
            if (digits > 0) {
                val end = minOf(n, at + 2 + digits)
                val valid = end == at + 2 + digits && (at + 2 until end).all { isHex(line[it]) }
                out.add(at, end, if (valid) VALID_ESCAPE else INVALID_ESCAPE)
                return end
            }
            if (multiline && (c == ' ' || c == '\t') && line.substring(at + 1).isBlank()) {
                out.add(at, n, VALID_ESCAPE)
                return n
            }
            out.add(at, at + 2, if (c in "btnfre\"\\") VALID_ESCAPE else INVALID_ESCAPE)
            return at + 2
        }

        private fun isBare(c: Char): Boolean = c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c == '_' || c == '-'
        private fun isScalar(c: Char): Boolean = isBare(c) || c == '+' || c == '.' || c == ':'
        private fun isHex(c: Char): Boolean = c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F'
        private val DAY = Regex("""\d{4}-\d{2}-\d{2}""")
        private val NUMBER_START = Regex("""[+-]?(\d[\d_]*(\.[\d_]+)?([eE][+-]?[\d_]+)?|0x[\da-fA-F_]+|0o[0-7_]+|0b[01_]+|inf|nan)""")
    }
}
