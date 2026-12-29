package ditto.ide.code.languages

import ditto.ide.code.DefaultKeys
import ditto.ide.code.HighlightKey
import ditto.ide.code.Language
import ditto.ide.code.Lexer
import ditto.ide.code.LineTokens

/**
 * YAML, as plants, input maps and configuration are written, coloured as IntelliJ IDEA's YAML plugin colours it
 * (`YAMLHighlighter`): keys, plain values, single- and double-quoted strings, block scalars (`|`, `>`), comments, the
 * signs (`-`, `:`, `?`, `,`, brackets, document markers) and anchors, aliases and tags.
 */
object YamlLanguage : Language("yaml", "YAML", "yaml", "yml") {
    /** As IntelliJ IDEA folds it, over its own YAML parser. */
    override val folding: ditto.ide.code.FoldingProvider? get() = LanguageParsers.yamlFolding

    val SCALAR_KEY = HighlightKey.of("YAML_SCALAR_KEY", DefaultKeys.KEYWORD)
    val SCALAR_TEXT = HighlightKey.of("YAML_SCALAR_VALUE", DefaultKeys.TEXT)
    val SCALAR_STRING = HighlightKey.of("YAML_SCALAR_STRING", DefaultKeys.STRING)
    val SCALAR_DSTRING = HighlightKey.of("YAML_SCALAR_DSTRING", DefaultKeys.STRING)
    val SCALAR_LIST = HighlightKey.of("YAML_SCALAR_LIST", DefaultKeys.TEXT)
    val COMMENT = HighlightKey.of("YAML_COMMENT", DefaultKeys.DOC_COMMENT)
    val TEXT = HighlightKey.of("YAML_TEXT", DefaultKeys.TEXT)
    val SIGN = HighlightKey.of("YAML_SIGN", DefaultKeys.OPERATION_SIGN)
    val ANCHOR = HighlightKey.of("YAML_ANCHOR", DefaultKeys.IDENTIFIER)

    override fun lexer(): Lexer = YamlLexer
    override val lineComment: String = "#"
    override val blockComment: Pair<String, String>? = null
    override val indent: String = "  "
    override fun indentsAfter(before: String): Boolean = before.trimEnd().let { it.endsWith(':') || it.endsWith('[') || it.endsWith('{') || it.endsWith('|') || it.endsWith('>') }

    /**
     * YAML line by line. A state says whether a block scalar is open, and the indent its lines must pass to belong to it
     * (`|` or `>`, and the key's indent), and how deep flow brackets are open.
     */
    private object YamlLexer : Lexer {
        data class State(val block: Char?, val blockIndent: Int, val flow: Int)

        private val PLAIN_STATES = Array(17) { State(null, -1, it) }

        override val start: Any = PLAIN_STATES[0]
        // Keeps nothing but its locals: a long line may be read on a thread of its own.
        override val concurrent: Boolean get() = true

        override fun line(line: String, state: Any, out: LineTokens): Any {
            val current = state as State
            val n = line.length
            val indent = line.indexOfFirst { it != ' ' }.let { if (it < 0) n else it }
            // A block scalar's lines: those indented past its key, and blank ones.
            if (current.block != null) {
                if (indent == n || indent > current.blockIndent) {
                    if (indent < n) out.add(indent, n, if (current.block == '|') SCALAR_LIST else SCALAR_TEXT)
                    return current
                }
            }
            var flow = current.flow
            var i = indent
            var lineIndent = indent
            var expectingValue = false
            if (flow == 0 && (line.startsWith("---") || line.startsWith("...")) && (n == 3 || line[3] == ' ')) {
                out.add(0, 3, SIGN)
                i = 3
            }
            while (i < n) {
                val c = line[i]
                when {
                    c == ' ' || c == '\t' -> i++
                    c == '#' && (i == 0 || line[i - 1] == ' ' || line[i - 1] == '\t') -> {
                        out.add(i, n, COMMENT)
                        i = n
                    }
                    c == '-' && flow == 0 && !expectingValue && (i + 1 == n || line[i + 1] == ' ') -> {
                        out.add(i, i + 1, SIGN)
                        i++
                        var spaces = i
                        while (spaces < n && line[spaces] == ' ') spaces++
                        lineIndent = spaces
                    }
                    c == '?' && (i + 1 == n || line[i + 1] == ' ') -> {
                        out.add(i, i + 1, SIGN)
                        i++
                    }
                    c in "[{" -> {
                        flow++
                        out.add(i, i + 1, SIGN)
                        i++
                    }
                    c in "]}" -> {
                        flow = maxOf(0, flow - 1)
                        out.add(i, i + 1, SIGN)
                        i++
                    }
                    c == ',' && flow > 0 -> {
                        out.add(i, i + 1, SIGN)
                        i++
                    }
                    c == ':' && (i + 1 == n || line[i + 1] == ' ' || flow > 0) -> {
                        out.add(i, i + 1, SIGN)
                        expectingValue = true
                        i++
                    }
                    c == '&' || c == '*' || c == '!' -> {
                        var j = i + 1
                        while (j < n && line[j] != ' ' && (flow == 0 || line[j] !in ",[]{}")) j++
                        out.add(i, j, ANCHOR)
                        i = j
                    }
                    (c == '|' || c == '>') && expectingValue -> {
                        // A block scalar: its header, then the lines indented past the key's.
                        var j = i + 1
                        while (j < n && (line[j] in "+-" || line[j].isDigit())) j++
                        out.add(i, j, if (c == '|') SCALAR_LIST else SCALAR_TEXT)
                        i = j
                        var k = i
                        while (k < n && line[k].isWhitespace()) k++
                        if (k == n || line[k] == '#') {
                            if (k < n) out.add(k, n, COMMENT)
                            return if (current.block == c && current.blockIndent == lineIndent && current.flow == flow) {
                                current
                            } else {
                                State(c, lineIndent, flow)
                            }
                        }
                    }
                    c == '\'' -> {
                        var j = i + 1
                        while (j < n && !(line[j] == '\'' && (j + 1 >= n || line[j + 1] != '\''))) j += if (line[j] == '\'' ) 2 else 1
                        val end = minOf(n, j + 1)
                        out.add(i, end, if (isKey(line, end, flow)) SCALAR_KEY else SCALAR_STRING)
                        i = end
                    }
                    c == '"' -> {
                        var j = i + 1
                        while (j < n && line[j] != '"') j += if (line[j] == '\\') 2 else 1
                        val end = minOf(n, j + 1)
                        out.add(i, end, if (isKey(line, end, flow)) SCALAR_KEY else SCALAR_DSTRING)
                        i = end
                    }
                    else -> {
                        // A plain scalar: a key where a `: ` follows it, else text, to a comment or the line's end.
                        var j = i
                        while (j < n) {
                            val d = line[j]
                            if (d == ':' && (j + 1 == n || line[j + 1] == ' ' || (flow > 0 && line[j + 1] in ",]}"))) break
                            if (d == '#' && j > i && line[j - 1] == ' ') break
                            if (flow > 0 && d in ",[]{}") break
                            j++
                        }
                        var end = j
                        while (end > i && line[end - 1] == ' ') end--
                        val key = j < n && line[j] == ':' && !expectingValue
                        out.add(i, end, if (key) SCALAR_KEY else TEXT)
                        i = j
                    }
                }
            }
            return when {
                flow in PLAIN_STATES.indices -> PLAIN_STATES[flow]
                current.block == null && current.blockIndent == -1 && current.flow == flow -> current
                else -> State(null, -1, flow)
            }
        }

        /** Whether a quoted scalar ending at [end] is a key: a `:` follows it. */
        private fun isKey(line: String, end: Int, flow: Int): Boolean {
            var j = end
            while (j < line.length && line[j] == ' ') j++
            return j < line.length && line[j] == ':' && (j + 1 == line.length || line[j + 1] == ' ' || flow > 0)
        }
    }
}
