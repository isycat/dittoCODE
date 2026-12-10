package ditto.ide.table

import ditto.ide.code.Place
import ditto.ide.code.TextBuffer
import toolkit.text.loc

/**
 * How a file of delimiter-separated values writes them (RFC 4180): a [separator] between values, one record a line,
 * and a value holding the separator, a quote or a line break written between [quote]s, a quote in it doubled.
 */
class DelimitedFormat(val separator: Char, val quote: Char = '"') {
    /** Its name as the document's bar and status say it. */
    val name: String get() = when (separator) {
        '\t' -> "TSV"
        ',' -> "CSV"
        ';' -> "CSV (;)"
        '|' -> "Pipe-separated"
        else -> "Separated by $separator"
    }

    /**
     * [value] as a field of this format, written over one that was [quoted]: between quotes where it was, or where it
     * holds the separator, a quote or a line break, or starts or ends with a space (which readers trim); as it is else.
     */
    fun encode(value: String, quoted: Boolean = false): String {
        val needs = quoted || value.any { it == separator || it == quote || it == '\n' || it == '\r' } ||
            (value.isNotEmpty() && (value.first() == ' ' || value.last() == ' '))
        if (!needs) return value
        val out = StringBuilder(value.length + 2).append(quote)
        for (c in value) {
            if (c == quote) out.append(quote)
            out.append(c)
        }
        return out.append(quote).toString()
    }

    /** [values] as one record of this format. */
    fun record(values: List<String>): String = values.joinToString(separator.toString()) { encode(it) }

    override fun equals(other: Any?): Boolean = other is DelimitedFormat && other.separator == separator && other.quote == quote
    override fun hashCode(): Int = separator.code * 31 + quote.code
    override fun toString(): String = name

    companion object {
        val CSV = DelimitedFormat(',')
        val TSV = DelimitedFormat('\t')

        /** The formats a table can be read as, by hand, and their names. */
        val CHOICES: List<Pair<DelimitedFormat, String>> get() = listOf(
            CSV to "Commas".loc, DelimitedFormat(';') to "Semicolons".loc, TSV to "Tabs".loc, DelimitedFormat('|') to "Pipes".loc,
        )

        /** The extensions a file is a table by. */
        val EXTENSIONS = setOf("csv", "tsv", "tab")

        /** Whether [name] is a file of delimiter-separated values, by its extension. */
        fun isTable(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in EXTENSIONS

        /**
         * The format of the file [name] holding [buffer]: tabs for `.tsv` and `.tab`; for `.csv` commas, or semicolons
         * where its first lines have more of them outside quotes, as spreadsheets in many locales write it.
         */
        fun of(name: String, buffer: TextBuffer): DelimitedFormat? {
            val extension = name.substringAfterLast('.', "").lowercase()
            if (extension == "tsv" || extension == "tab") return TSV
            if (extension != "csv") return null
            var commas = 0
            var semicolons = 0
            var inQuotes = false
            for (line in 0 until minOf(buffer.lineCount, 20)) {
                for (c in buffer.line(line)) when {
                    c == '"' -> inQuotes = !inQuotes
                    inQuotes -> {}
                    c == ',' -> commas++
                    c == ';' -> semicolons++
                }
            }
            return if (semicolons > commas) DelimitedFormat(';') else CSV
        }
    }
}

/** Where a field lies in the text, from [start] to [end] (its quotes included), and whether it is [quoted]. */
class FieldSpan(val start: Place, val end: Place, val quoted: Boolean) {
    /** Where its value begins: past its opening quote where it has one. */
    val valueStart: Place get() = if (quoted) Place(start.line, start.column + 1) else start
}

/**
 * Reads records of [format] from lines of text: their values, and where each field lies. A record runs over several
 * lines where a quoted value holds a line break.
 */
class DelimitedReader(val format: DelimitedFormat) {
    private val separator = format.separator
    private val quote = format.quote

    /**
     * Whether a record still runs on past [line]'s end, read from inside a quoted value where [inQuotes]: the state the
     * next line starts in. A quote opens a value only at its start, as RFC 4180 has it; one elsewhere is a character.
     */
    fun endsInQuotes(line: String, inQuotes: Boolean): Boolean {
        // From quote to quote by indexOf, which the JDK runs a block of characters at a time.
        var quoted = inQuotes
        var i = 0
        val n = line.length
        while (true) {
            val q = line.indexOf(quote, i)
            if (quoted) {
                if (q < 0) return true
                if (q + 1 < n && line[q + 1] == quote) {
                    i = q + 2
                } else {
                    quoted = false
                    i = q + 1
                }
            } else {
                if (q < 0) return false
                if (q == 0 || line[q - 1] == separator) quoted = true
                i = q + 1
            }
        }
    }

    /** The values of the record on [lines] from [first] to [last], at most [limit] of them. */
    fun values(lines: (Int) -> String, first: Int, last: Int, limit: Int = Int.MAX_VALUE): Array<String> {
        val out = ArrayList<String>()
        read(lines, first, last, limit, out, null)
        return out.toTypedArray()
    }

    /** The value of field [column] of the record on [first] to [last], or null where it has fewer. */
    fun value(lines: (Int) -> String, first: Int, last: Int, column: Int): String? {
        val out = ArrayList<String>(column + 1)
        read(lines, first, last, column + 1, out, null, keep = column)
        return out.getOrNull(column)
    }

    /** The values and where each field lies, of the record on [first] to [last]. */
    fun spans(lines: (Int) -> String, first: Int, last: Int): Pair<Array<String>, Array<FieldSpan>> {
        val values = ArrayList<String>()
        val spans = ArrayList<FieldSpan>()
        read(lines, first, last, Int.MAX_VALUE, values, spans)
        return values.toTypedArray() to spans.toTypedArray()
    }

    /** Reads fields into [values] (and [spans]), at most [limit]; given [keep], only that column's value is made, the others left empty. */
    private fun read(lines: (Int) -> String, first: Int, last: Int, limit: Int, values: MutableList<String>, spans: MutableList<FieldSpan>?, keep: Int = -1) {
        val value = StringBuilder()
        var line = first
        var text = lines(line)
        var i = 0
        var startLine = line
        var startColumn = 0
        var quoted = false
        var wasQuoted = false
        var inField = false
        var building = keep <= 0
        fun finish(endLine: Int, endColumn: Int) {
            values += if (building) value.toString() else ""
            spans?.add(FieldSpan(Place(startLine, startColumn), Place(endLine, endColumn), wasQuoted))
            value.setLength(0)
            building = keep < 0 || values.size == keep
            wasQuoted = false
            inField = false
        }
        while (values.size < limit) {
            if (i >= text.length) {
                if (quoted && line < last) {
                    if (building) value.append('\n')
                    line++
                    text = lines(line)
                    i = 0
                    continue
                }
                finish(line, i)
                return
            }
            val c = text[i]
            if (!inField) {
                inField = true
                startLine = line
                startColumn = i
                if (c == quote) {
                    quoted = true
                    wasQuoted = true
                    i++
                    continue
                }
            }
            if (quoted) {
                if (c == quote) {
                    if (i + 1 < text.length && text[i + 1] == quote) {
                        if (building) value.append(quote)
                        i += 2
                    } else {
                        quoted = false
                        i++
                    }
                } else {
                    if (building) value.append(c)
                    i++
                }
            } else if (c == separator) {
                finish(line, i)
                i++
                inField = true
                startLine = line
                startColumn = i
                if (i >= text.length) {
                    finish(line, i)
                    return
                }
                inField = false
            } else {
                if (building) value.append(c)
                i++
            }
        }
    }
}
