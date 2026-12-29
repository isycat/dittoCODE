package ditto.ide.code.languages

import ditto.ide.code.DefaultKeys
import ditto.ide.code.HighlightKey
import ditto.ide.code.Language
import ditto.ide.code.Lexer
import ditto.ide.code.LineTokens

/**
 * JSON, with comments as the IDE's own files and VS Code's settings write it, coloured as IntelliJ IDEA's JSON plugin
 * colours it (`JsonSyntaxHighlighterFactory`): braces, brackets, commas and colons each by their kind, strings with their
 * escapes, numbers, `true`, `false` and `null`, comments, and a property's name over its string (`JSON.PROPERTY_KEY`, as
 * IntelliJ's annotator lays it).
 */
object JsonLanguage : Language("json", "JSON", "json", "jsonc", "code-workspace") {
    override val folding: ditto.ide.code.FoldingProvider get() = JsonFolding

    val BRACKETS = HighlightKey.of("JSON.BRACKETS", DefaultKeys.BRACKETS)
    val BRACES = HighlightKey.of("JSON.BRACES", DefaultKeys.BRACES)
    val COMMA = HighlightKey.of("JSON.COMMA", DefaultKeys.COMMA)
    val COLON = HighlightKey.of("JSON.COLON", DefaultKeys.SEMICOLON)
    val NUMBER = HighlightKey.of("JSON.NUMBER", DefaultKeys.NUMBER)
    val STRING = HighlightKey.of("JSON.STRING", DefaultKeys.STRING)
    val KEYWORD = HighlightKey.of("JSON.KEYWORD", DefaultKeys.KEYWORD)
    val LINE_COMMENT = HighlightKey.of("JSON.LINE_COMMENT", DefaultKeys.LINE_COMMENT)
    val BLOCK_COMMENT = HighlightKey.of("JSON.BLOCK_COMMENT", DefaultKeys.BLOCK_COMMENT)
    val IDENTIFIER = HighlightKey.of("JSON.IDENTIFIER", DefaultKeys.IDENTIFIER)
    val PROPERTY_KEY = HighlightKey.of("JSON.PROPERTY_KEY", DefaultKeys.INSTANCE_FIELD)
    val VALID_ESCAPE = HighlightKey.of("JSON.VALID_ESCAPE", DefaultKeys.VALID_STRING_ESCAPE)
    val INVALID_ESCAPE = HighlightKey.of("JSON.INVALID_ESCAPE", DefaultKeys.INVALID_STRING_ESCAPE)

    private val KEY_STRING = HighlightKey.layered(STRING, PROPERTY_KEY)
    private val KEY_ESCAPE = HighlightKey.layered(VALID_ESCAPE, PROPERTY_KEY)
    private val KEY_INVALID = HighlightKey.layered(INVALID_ESCAPE, PROPERTY_KEY)
    private val URL_STRING = HighlightKey.layered(STRING, Links.INACTIVE_HYPERLINK)

    override fun lexer(): Lexer = JsonLexer
    override fun indentsAfter(before: String): Boolean = before.trimEnd().lastOrNull().let { it == '{' || it == '[' }

    /**
     * JSON line by line. A state says which brackets are open, innermost last (`{` or `[`), whether an object waits for a
     * property's name, and whether a block comment is open.
     */
    private object JsonLexer : Lexer {
        data class State(val nesting: String, val expectsKey: Boolean, val inComment: Boolean)

        override val start: Any = State("", false, false)
        // Keeps nothing but its locals: a long line may be read on a thread of its own.
        override val concurrent: Boolean get() = true

        override fun line(line: String, state: Any, out: LineTokens): Any {
            val prev = state as State
            var nesting: StringBuilder? = null
            var expectsKey = prev.expectsKey
            var inComment = prev.inComment
            var i = 0
            val n = line.length
            while (i < n) {
                if (inComment) {
                    val close = line.indexOf("*/", i)
                    val end = if (close < 0) n else close + 2
                    out.add(i, end, BLOCK_COMMENT)
                    i = end
                    if (close >= 0) inComment = false
                    continue
                }
                val c = line[i]
                when {
                    c.isWhitespace() -> i++
                    line.startsWith("//", i) -> {
                        out.add(i, n, LINE_COMMENT)
                        i = n
                    }
                    line.startsWith("/*", i) -> {
                        inComment = true
                        out.add(i, i + 2, BLOCK_COMMENT)
                        i += 2
                    }
                    c == '{' -> {
                        out.add(i, i + 1, BRACES)
                        (nesting ?: StringBuilder(prev.nesting).also { nesting = it }).append('{')
                        expectsKey = true
                        i++
                    }
                    c == '[' -> {
                        out.add(i, i + 1, BRACKETS)
                        (nesting ?: StringBuilder(prev.nesting).also { nesting = it }).append('[')
                        expectsKey = false
                        i++
                    }
                    c == '}' || c == ']' -> {
                        out.add(i, i + 1, if (c == '}') BRACES else BRACKETS)
                        val open = nesting
                        if (open != null) {
                            if (open.isNotEmpty()) open.deleteAt(open.length - 1)
                        } else if (prev.nesting.isNotEmpty()) {
                            nesting = StringBuilder(prev.nesting.length - 1).append(prev.nesting, 0, prev.nesting.length - 1)
                        }
                        expectsKey = false
                        i++
                    }
                    c == ',' -> {
                        out.add(i, i + 1, COMMA)
                        val top = if (nesting != null) nesting.lastOrNull() else prev.nesting.lastOrNull()
                        expectsKey = top == '{'
                        i++
                    }
                    c == ':' -> {
                        out.add(i, i + 1, COLON)
                        expectsKey = false
                        i++
                    }
                    c == '"' || c == '\'' -> {
                        val top = if (nesting != null) nesting.lastOrNull() else prev.nesting.lastOrNull()
                        i = string(line, i, c, expectsKey && top == '{', out)
                        expectsKey = false
                    }
                    c == '-' || c.isDigit() -> {
                        var j = i + 1
                        while (j < n && (line[j].isLetterOrDigit() || line[j] in ".+-")) j++
                        out.add(i, j, NUMBER)
                        i = j
                        expectsKey = false
                    }
                    c.isLetter() || c == '_' || c == '$' -> {
                        var j = i + 1
                        while (j < n && (line[j].isLetterOrDigit() || line[j] == '_' || line[j] == '$')) j++
                        val len = j - i
                        val keyword = (len == 4 && (line.regionMatches(i, "true", 0, 4) || line.regionMatches(i, "null", 0, 4))) ||
                            (len == 5 && line.regionMatches(i, "false", 0, 5))
                        out.add(i, j, if (keyword) KEYWORD else IDENTIFIER)
                        i = j
                        expectsKey = false
                    }
                    else -> {
                        out.add(i, i + 1, DefaultKeys.BAD_CHARACTER)
                        i++
                    }
                }
            }
            val open = nesting
            val nextNesting = when {
                open == null -> prev.nesting
                open.isEmpty() -> ""
                else -> open.toString()
            }
            return when {
                nextNesting == prev.nesting && expectsKey == prev.expectsKey && inComment == prev.inComment -> prev
                nextNesting.isEmpty() && !expectsKey && !inComment -> start
                else -> State(nextNesting, expectsKey, inComment)
            }
        }

        /** A string from its opening [quote], its escapes coloured as theirs; a property's name over all of it. */
        private fun string(line: String, from: Int, quote: Char, key: Boolean, out: LineTokens): Int {
            val plain = if (key) KEY_STRING else STRING
            var i = from + 1
            var run = from
            val n = line.length
            while (i < n && line[i] != quote) {
                if (line[i] == '\\') {
                    out.add(run, i, plain)
                    val end = escapeEnd(line, i)
                    val valid = end - i == 2 && line[i + 1] in "\"\\/bfnrt'" || end - i == 6 && line.substring(i + 2, end).all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }
                    out.add(i, end, if (valid) (if (key) KEY_ESCAPE else VALID_ESCAPE) else (if (key) KEY_INVALID else INVALID_ESCAPE))
                    i = end
                    run = i
                } else {
                    i++
                }
            }
            val end = if (i < n) i + 1 else n
            // A value's web address is underlined, as IntelliJ's web references underline it; a property's name is not.
            if (!key) {
                // Only the string's own text is searched (its neighbours seen by the pattern's word edges): searching the
                // line from its start for every string made a long line of many strings read in time in its square.
                val string = Prefix(line, minOf(i, n))
                var url = Links.find(string, run)
                while (url != null) {
                    out.add(run, url.first, plain)
                    out.add(url.first, url.last + 1, URL_STRING)
                    run = url.last + 1
                    url = Links.find(string, run)
                }
            }
            out.add(run, end, plain)
            return end
        }

        private fun escapeEnd(line: String, at: Int): Int {
            if (at + 1 >= line.length) return line.length
            if (line[at + 1] == 'u') return minOf(line.length, at + 6)
            return at + 2
        }
    }

    /**
     * The first [length] characters of [text], not copied: a pattern searched in it sees the text before where it starts
     * (its word edges) but nothing past [length].
     */
    private class Prefix(private val text: CharSequence, override val length: Int) : CharSequence {
        override fun get(index: Int): Char = text[index]

        override fun subSequence(startIndex: Int, endIndex: Int): CharSequence = text.subSequence(startIndex, endIndex)

        override fun toString(): String = text.substring(0, length)
    }
}
