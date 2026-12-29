package ditto.ide.markdown

/**
 * Where a huge Markdown text can be read in parts that read as the whole would: lines that start a top-level block
 * after a blank line, at the first column, outside a fenced code block or an HTML block that runs past blank lines
 * (CommonMark's kinds 1 to 5), and not a list's marker (a list goes on past blank lines). Every block before such a line
 * ends before it, and none after it depends on what is before it but the link and footnote definitions, which each
 * part is read with ([definitions]). A run with no such line for [FORCED] lines is cut all the same before the next
 * line at the first column after a blank one, wherever it stands (an unclosed fence then reads as text again after
 * it): one part is never more than the view can hold. A fence the lines here take wrongly (one in a list item, or in
 * an HTML block) is set right as the part is read: one left open at a part's end is read on into what follows.
 */
internal object MarkdownSections {
    /** Lines a part holds at least before it may end. */
    const val LINES = 200

    /** Lines past which a part is cut at the next blank line, whatever the line after it is. */
    const val FORCED = 8_000

    /** The first line of each part of [lines], the first 0: each part at least [least] lines, cut past [forced]. */
    fun starts(lines: List<String>, least: Int = LINES, forced: Int = FORCED): IntArray {
        val out = IntArrayList()
        out.add(0)
        val reader = Reader()
        var blank = true
        var since = 0
        for (i in lines.indices) {
            val line = lines[i]
            val wasBlank = blank
            blank = line.isBlank()
            since++
            if (i > 0 && wasBlank && !blank && since > least && fresh(line) && (reader.outside() || since > forced)) {
                out.add(i)
                since = 0
                reader.reset()
            }
            reader.read(line)
        }
        return out.toArray()
    }

    /**
     * The link and footnote definitions of [lines], as the live view reads every part with them: each paragraph after a
     * blank line or a heading that starts with `[` is read, and what it defines kept, in the form [LiveState] keeps a
     * whole reading's.
     */
    fun definitions(lines: List<String>, of: (String) -> String): String {
        val out = StringBuilder()
        val reader = Reader()
        var previous = ""
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            if (reader.outside() && (previous.isBlank() || ended(previous)) && opensDefinition(line)) {
                val paragraph = StringBuilder()
                var j = i
                while (j < lines.size && lines[j].isNotBlank()) {
                    paragraph.append(lines[j]).append('\n')
                    reader.read(lines[j])
                    j++
                }
                out.append(of(paragraph.toString()))
                previous = lines[j - 1]
                i = j
                continue
            }
            reader.read(line)
            previous = line
            i++
        }
        return out.toString()
    }

    /**
     * Whether [line] starts a definition: `[` after up to three spaces, inside any block quotes and list items
     * (`> `, `- `, `1. `), with `]:` after it.
     */
    private fun opensDefinition(line: String): Boolean {
        var i = 0
        while (true) {
            var spaces = 0
            while (spaces < 3 && i < line.length && line[i] == ' ') { i++; spaces++ }
            if (i >= line.length) return false
            val c = line[i]
            when {
                c == '>' -> i++
                (c == '-' || c == '*' || c == '+') && line.getOrNull(i + 1) == ' ' -> i += 2
                c in '0'..'9' -> {
                    var j = i
                    while (j < line.length && line[j] in '0'..'9') j++
                    if (j < line.length && (line[j] == '.' || line[j] == ')') && line.getOrNull(j + 1) == ' ') i = j + 2 else return false
                }
                else -> return c == '[' && line.indexOf("]:", i) > 0
            }
        }
    }

    /** Whether [line] is a block that ends with it, so a definition can follow at once: an ATX heading, a rule or a closing fence. */
    private fun ended(line: String): Boolean {
        val trimmed = line.trimStart()
        if (line.length - trimmed.length > 3 || trimmed.isEmpty()) return false
        if (trimmed[0] == '#') {
            val hashes = trimmed.takeWhile { it == '#' }.length
            return hashes <= 6 && (hashes == trimmed.length || trimmed[hashes] == ' ' || trimmed[hashes] == '\t')
        }
        val c = trimmed[0]
        if (c == '`' || c == '~') return trimmed.trimEnd().all { it == c } && trimmed.trimEnd().length >= 3
        return (c == '-' || c == '*' || c == '_') && trimmed.count { it == c } >= 3 && trimmed.all { it == c || it == ' ' || it == '\t' }
    }

    /** Whether [line] starts a block at the first column that does not go on from one before: no indent, no list marker. */
    fun fresh(line: String): Boolean {
        if (line.isEmpty()) return false
        val c = line[0]
        if (c == ' ' || c == '\t') return false
        if (c == '-' || c == '*' || c == '+') return line.length > 1 && line[1] != ' ' && line[1] != '\t'
        if (c in '0'..'9') {
            var i = 0
            while (i < line.length && i < 9 && line[i] in '0'..'9') i++
            if (i < line.length && (line[i] == '.' || line[i] == ')')) return !(i + 1 == line.length || line[i + 1] == ' ' || line[i + 1] == '\t')
        }
        return true
    }

    /** Follows fenced code blocks and HTML blocks of kinds 1 to 5 line by line: whether a line stands outside them. */
    private class Reader {
        private var fence = ' '
        private var fenceLength = 0
        // The column a list item's text starts at, where a list item was the last block begun (0: none); and the one
        // the fence open was opened in, which a line less indented than it ends, as it ends the item.
        private var listIndent = 0
        private var fenceIndent = 0
        // What ends the HTML block it is in: one string, or (kind 1) any of [HTML_CLOSERS], or (kinds 6 and 7) a blank line.
        private var closer: String? = null
        private var kindOne = false
        private var untilBlank = false
        // Whether the line before was a paragraph's, which an HTML block of kind 7 cannot break into.
        private var paragraph = false

        // How many HTML tables and collapsible sections the HTML blocks read leave open: what is between their blocks is in them.
        private var tables = 0

        fun outside(): Boolean = fenceLength == 0 && closer == null && !kindOne && !untilBlank && tables == 0

        fun reset() {
            fenceLength = 0
            closer = null
            kindOne = false
            untilBlank = false
            paragraph = false
            listIndent = 0
            tables = 0
        }

        private fun closesKindOne(text: String) = HTML_CLOSERS.any { text.contains(it, ignoreCase = true) }

        /** Where a list item's text starts, where [line] begins one at [at] (`- `, `1. `); null where it does not. */
        private fun itemText(line: String, at: Int): Int? {
            var i = at
            val c = line[i]
            if (c == '-' || c == '*' || c == '+') i++
            else if (c in '0'..'9') {
                while (i < line.length && i - at < 9 && line[i] in '0'..'9') i++
                if (i >= line.length || (line[i] != '.' && line[i] != ')')) return null
                i++
            } else return null
            if (i < line.length && line[i] != ' ' && line[i] != '\t') return null
            var spaces = 0
            while (i + spaces < line.length && line[i + spaces] == ' ' && spaces < 4) spaces++
            return i + maxOf(1, spaces)
        }

        fun read(line: String) {
            val html = untilBlank
            readLine(line)
            if (html || untilBlank) tables = maxOf(0, tables + HtmlTables.depth(line) + DetailsReader.depth(line))
        }

        private fun readLine(line: String) {
            val wasParagraph = paragraph
            paragraph = false
            if (untilBlank) {
                if (line.isBlank()) untilBlank = false
                return
            }
            var i = 0
            while (i < 3 && i < line.length && line[i] == ' ') i++
            if (fenceLength > 0) {
                if (fenceIndent > 0 && line.isNotBlank() && line.length - line.trimStart().length < fenceIndent) {
                    // The list item ends, its fence with it: the line is read as any other.
                    fenceLength = 0
                    listIndent = 0
                } else {
                    var n = 0
                    while (i + n < line.length && line[i + n] == fence) n++
                    if (n >= fenceLength && line.substring(i + n).isBlank()) fenceLength = 0
                    return
                }
            }
            if (kindOne) {
                if (closesKindOne(line)) kindOne = false
                return
            }
            closer?.let {
                if (line.contains(it)) closer = null
                return
            }
            if (i >= line.length) return
            val c = line[i]
            paragraph = i < 4 && c != '#' && c != '>' && c != '<'
            itemText(line, i)?.let { listIndent = it } ?: run { if (i == 0 && !line[0].isWhitespace()) listIndent = 0 }
            // A fence in a list item's text: at the item's column or past it.
            val inItem = if (listIndent > 0 && line.length - line.trimStart().length >= listIndent) listIndent else 0
            if (inItem > 0) i = listIndent
            if (i < line.length && (line[i] == '`' || line[i] == '~')) {
                val f = line[i]
                var n = 0
                while (i + n < line.length && line[i + n] == f) n++
                if (n >= 3 && (f == '~' || line.indexOf('`', i + n) < 0)) {
                    fence = f
                    fenceLength = n
                    fenceIndent = inItem
                }
                return
            }
            if (c != '<') return
            val rest = line.substring(i)
            if (HTML_NAMES.any { name -> rest.startsWith("<$name", ignoreCase = true) && rest.getOrNull(name.length + 1).let { it == null || it == ' ' || it == '\t' || it == '>' } }) {
                kindOne = !closesKindOne(rest)
                return
            }
            val open = when {
                rest.startsWith("<!--") -> "-->"
                rest.startsWith("<?") -> "?>"
                rest.startsWith("<![CDATA[") -> "]]>"
                rest.length > 2 && rest[1] == '!' && rest[2].isLetter() -> ">"
                else -> {
                    if (blockTag(rest) || !wasParagraph && KIND_SEVEN.matches(rest.trimEnd())) untilBlank = true
                    return
                }
            }
            if (!rest.substring(2).contains(open)) closer = open
        }
    }

    private val HTML_NAMES = listOf("script", "pre", "style", "textarea")
    private val HTML_CLOSERS = HTML_NAMES.map { "</$it>" }

    /** CommonMark's block names, whose tags open an HTML block of kind 6, which runs to a blank line. */
    private val BLOCK_NAMES = setOf(
        "address", "article", "aside", "base", "basefont", "blockquote", "body", "caption", "center", "col", "colgroup", "dd",
        "details", "dialog", "dir", "div", "dl", "dt", "fieldset", "figcaption", "figure", "footer", "form", "frame",
        "frameset", "h1", "h2", "h3", "h4", "h5", "h6", "head", "header", "hr", "html", "iframe", "legend", "li", "link",
        "main", "menu", "menuitem", "nav", "noframes", "ol", "optgroup", "option", "p", "param", "search", "section",
        "summary", "table", "tbody", "td", "tfoot", "th", "thead", "title", "tr", "track", "ul",
    )

    private fun blockTag(rest: String): Boolean {
        var i = if (rest.startsWith("</")) 2 else 1
        val from = i
        while (i < rest.length && (rest[i].isLetterOrDigit())) i++
        if (i == from || rest.substring(from, i).lowercase() !in BLOCK_NAMES) return false
        return i == rest.length || rest[i] == ' ' || rest[i] == '\t' || rest[i] == '>' || rest.startsWith("/>", i)
    }

    /** A whole open or closing tag alone on its line: an HTML block of kind 7. */
    private val KIND_SEVEN = Regex("""<(/[A-Za-z][A-Za-z0-9-]*\s*|[A-Za-z][A-Za-z0-9-]*(\s+[A-Za-z_:][A-Za-z0-9_.:-]*(\s*=\s*("[^"]*"|'[^']*'|[^\s"'=<>`]+))?)*\s*/?)>\s*""")

    private class IntArrayList {
        private var values = IntArray(64)
        private var size = 0
        fun add(value: Int) {
            if (size == values.size) values = values.copyOf(size * 2)
            values[size++] = value
        }
        fun toArray(): IntArray = values.copyOf(size)
    }
}
