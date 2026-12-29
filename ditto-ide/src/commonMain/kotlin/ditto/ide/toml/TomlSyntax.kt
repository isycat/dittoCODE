package ditto.ide.toml

import ditto.ide.code.appendCodePointOf
import ditto.ide.code.hex

/**
 * A TOML document's syntax, as TOML 1.1 (toml.io/en/v1.1.0) reads it: its statements (table headers and key/value
 * pairs) with where each part stands in the text, and every error, each with the range it covers. It reads on past an
 * error, a line at a time, so an editor has the rest of the document while one line is wrong. What the statements
 * define together, and the rules that join them (a key defined twice, a table defined twice), are [TomlTables]'.
 */
class TomlSyntax private constructor(
    /** The text read. */
    val text: CharSequence,
    /** The headers and pairs, in the text's order. */
    val statements: List<Statement>,
    /** The errors, in the text's order. */
    val errors: List<TomlError>,
    /** The comments, each from its `#` to its line's end, in the text's order. */
    val comments: List<Comment>,
    /** Where each inline table with a line break or comment between its pairs starts (TOML 1.1; 1.0 has neither). */
    val linedTables: List<Int>,
) {
    class Comment(val start: Int, val end: Int)

    /** A key's part: its value (a quoted key's, unescaped) and its range. */
    class KeyPart(val name: String, val start: Int, val end: Int)

    /** A dotted key. */
    class Key(val parts: List<KeyPart>) {
        val start: Int get() = parts.first().start
        val end: Int get() = parts.last().end
        override fun toString(): String = parts.joinToString(".") { it.name }
    }

    sealed class Statement(val start: Int, val end: Int)

    /** `[key]`, or `[[key]]` where [array]. */
    class Header(val key: Key, val array: Boolean, start: Int, end: Int) : Statement(start, end)

    /** A header that could not be read: the pairs after it belong to no table that came before. */
    class BrokenHeader(start: Int, end: Int) : Statement(start, end)

    /** `key = value`. */
    class Pair(val key: Key, val value: Value, start: Int, end: Int) : Statement(start, end)

    /** A value and its range. */
    sealed class Value(val start: Int, val end: Int)

    class StringValue(val value: String, val kind: StringKind, start: Int, end: Int) : Value(start, end)
    class IntegerValue(val value: Long, start: Int, end: Int) : Value(start, end)
    class FloatValue(val value: Double, start: Int, end: Int) : Value(start, end)
    class BoolValue(val value: Boolean, start: Int, end: Int) : Value(start, end)

    /** A date, a time or both, its [text] as written, of [kind]. */
    class DateTimeValue(val text: String, val kind: DateTimeKind, start: Int, end: Int) : Value(start, end)
    class ArrayValue(val items: List<Value>, start: Int, end: Int) : Value(start, end)
    class InlineTable(val pairs: List<Pair>, start: Int, end: Int) : Value(start, end)

    /** A value that could not be read: its range, with the error that says why among [errors]. Its key is still defined. */
    class Invalid(start: Int, end: Int) : Value(start, end)

    enum class StringKind { BASIC, LITERAL, MULTILINE_BASIC, MULTILINE_LITERAL }
    enum class DateTimeKind { OFFSET_DATE_TIME, LOCAL_DATE_TIME, LOCAL_DATE, LOCAL_TIME }

    companion object {
        /**
         * How deep arrays, inline tables and the parts of dotted keys nest at most: this reader and what reads its tree recurse a
         * level at a time, which natively ends the program where the stack runs out. Far past any file written.
         */
        const val MAX_NESTING = 128
        private const val TOO_DEEP = "Nested more than $MAX_NESTING levels deep."

        fun read(text: CharSequence): TomlSyntax {
            val statements = ArrayList<Statement>()
            return Reader(text).run {
                readDocument { statements += it }
                TomlSyntax(text, statements, errors, comments, linedTables)
            }
        }

        /** Hands [text]'s statements to [each] as they are read, keeping none: a huge text's tree takes 25 bytes a character. Gives its comments. */
        fun each(text: CharSequence, each: (Statement) -> Unit): List<Comment> = Reader(text).run {
            readDocument(each)
            comments
        }

        /**
         * Hands [text]'s statements to [each] as they are read without retaining comments, lined-table offsets, string
         * contents or scalar array items, returning its syntax errors. An inline table inside an array is kept only
         * where [keepInlineTable] asks for it.
         */
        internal fun stream(
            text: CharSequence,
            keepInlineTable: (InlineTable) -> Boolean = { true },
            each: (Statement) -> Unit,
        ): List<TomlError> = Reader(text, keepValues = false, keepInlineTable = keepInlineTable).run {
            readDocument(each)
            errors
        }

        /** Whether [token] is a value: a quoted string, a number, a boolean, a date or a time. */
        internal fun isValue(token: String): Boolean = token.startsWith('"') || token.startsWith('\'') ||
            try {
                Reader(token).scalar(token, 0, token.length) != null
            } catch (_: Reader.Stop) {
                true // Shaped as a value, out of its range.
            }
    }

    private class Reader(
        val text: CharSequence,
        private val keepValues: Boolean = true,
        private val keepInlineTable: (InlineTable) -> Boolean = { true },
    ) {
        val errors = ArrayList<TomlError>()
        val comments = ArrayList<Comment>()
        val linedTables = ArrayList<Int>()
        var at = if (text.startsWith("\uFEFF")) 1 else 0
        val n = text.length

        fun error(start: Int, end: Int, message: String) {
            val from = minOf(start, n)
            errors += TomlError(from, minOf(maxOf(end, from), n), message)
        }

        /** Thrown where a statement cannot be read on: the rest of its line is skipped. */
        class Stop : RuntimeException()

        fun stop(start: Int, end: Int, message: String): Nothing {
            error(start, end, message)
            throw Stop()
        }

        fun peek(offset: Int = 0): Char = if (at + offset < n) text[at + offset] else '\u0000'
        fun ended(): Boolean = at >= n

        fun skipSpaces() {
            while (at < n && (text[at] == ' ' || text[at] == '\t')) at++
        }

        /** A comment from `#`: its characters are checked. */
        fun skipComment() {
            if (at >= n || text[at] != '#') return
            val start = at
            while (at < n && text[at] != '\n') {
                val c = text[at]
                if (c == '\r' && at + 1 < n && text[at + 1] == '\n') break
                if (isControl(c) && c != '\t') error(at, at + 1, "A comment cannot hold the control character U+${hex(c.code, 4)}.")
                at++
            }
            if (keepValues) comments += Comment(start, at)
        }

        /** A newline here: `\n` or `\r\n`; false at anything else. */
        fun newline(): Boolean {
            if (at < n && text[at] == '\n') { at++; return true }
            if (at + 1 < n && text[at] == '\r' && text[at + 1] == '\n') { at += 2; return true }
            return false
        }

        /** Spaces, comments and newlines, as between the values of an array. */
        fun skipBlank() {
            while (true) {
                skipSpaces()
                skipComment()
                if (!newline()) {
                    if (at < n && text[at] == '\r') stop(at, at + 1, "A carriage return must be followed by a line feed.")
                    return
                }
            }
        }

        fun readDocument(each: (Statement) -> Unit) {
            while (true) {
                val lineStart = at
                try {
                    skipBlank()
                    if (ended()) return
                    if (peek() == '[') {
                        val header = at
                        try {
                            each(readHeader())
                        } catch (stopped: Stop) {
                            each(BrokenHeader(header, lineEnd(at)))
                            throw stopped
                        }
                    } else each(readPair(inline = false))
                    skipSpaces()
                    skipComment()
                    // An array or inline table left open ended before the line that follows it.
                    if (!ended() && !atLineStart() && !newline()) {
                        val start = at
                        stop(start, lineEnd(start), if (text[start] == '\r') "A carriage return must be followed by a line feed." else "Expected the end of the line, found '${text[start]}'.")
                    }
                } catch (_: Stop) {
                    // On to the next line; one that never moved is stepped past, so reading always ends.
                    if (at == lineStart) at++
                    at = lineEnd(at)
                    newline()
                }
            }
        }

        fun lineEnd(from: Int): Int {
            var i = from
            while (i < n && text[i] != '\n') i++
            if (i > from && text[i - 1] == '\r') return i - 1
            return i
        }

        fun readHeader(): Header {
            val start = at
            val array = peek(1) == '['
            at += if (array) 2 else 1
            skipSpaces()
            val key = readKey()
            skipSpaces()
            if (array) {
                if (peek() != ']' || peek(1) != ']') stop(at, at + 1, "Expected ']]' to close the array of tables' header.")
                at += 2
            } else {
                if (peek() != ']') stop(at, at + 1, "Expected ']' to close the table's header.")
                at++
            }
            return Header(key, array, start, at)
        }

        fun readPair(inline: Boolean): Pair {
            val start = at
            val key = readKey()
            skipSpaces()
            if (peek() != '=') stop(at, at + 1, if (ended() || peek() == '\n' || peek() == '\r') "Expected '=' and a value after the key." else "Expected '=' after the key, found '${peek()}'.")
            at++
            skipSpaces()
            // Each part of a dotted key is a table in the one before.
            val within = nesting
            nesting += key.parts.size - 1
            val valueStart = at
            val value = try {
                readValue(inline)
            } catch (stopped: Stop) {
                if (inline) throw stopped
                // The rest of the line goes; the key stays defined, so a second definition of it is still found.
                at = maxOf(lineEnd(at), valueStart)
                Invalid(valueStart, at)
            } finally {
                nesting = within
            }
            return Pair(key, value, start, at)
        }

        fun readKey(): Key {
            val parts = ArrayList<KeyPart>()
            while (true) {
                parts += readKeyPart()
                skipSpaces()
                if (peek() != '.') return Key(parts)
                if (nesting + parts.size > MAX_NESTING) stop(at, at + 1, TOO_DEEP)
                at++
                skipSpaces()
            }
        }

        fun readKeyPart(): KeyPart {
            val start = at
            val c = peek()
            return when {
                c == '"' -> {
                    if (peek(1) == '"' && peek(2) == '"') stop(at, at + 3, "A key cannot be a multi-line string.")
                    KeyPart(readBasic(), start, at)
                }
                c == '\'' -> {
                    if (peek(1) == '\'' && peek(2) == '\'') stop(at, at + 3, "A key cannot be a multi-line string.")
                    KeyPart(readLiteral(), start, at)
                }
                isBare(c) -> {
                    while (at < n && isBare(text[at])) at++
                    KeyPart(text.substring(start, at), start, at)
                }
                ended() || c == '\n' || c == '\r' -> stop(at, at, "Expected a key.")
                else -> stop(at, at + 1, "A bare key holds only letters A-Z and a-z, digits, '_' and '-': '$c' is none of them.")
            }
        }

        fun readValue(inline: Boolean): Value {
            val start = at
            return when (peek()) {
                '"' -> if (peek(1) == '"' && peek(2) == '"') StringValue(readMultilineBasic(keepValues), StringKind.MULTILINE_BASIC, start, at) else StringValue(readBasic(keepValues), StringKind.BASIC, start, at)
                '\'' -> if (peek(1) == '\'' && peek(2) == '\'') StringValue(readMultilineLiteral(keepValues), StringKind.MULTILINE_LITERAL, start, at) else StringValue(readLiteral(keepValues), StringKind.LITERAL, start, at)
                '[' -> readArray()
                '{' -> readInlineTable()
                '\u0000' -> if (ended()) stop(at, at, "Expected a value.") else readScalar()
                '\n', '\r' -> stop(at, at, "Expected a value.")
                else -> readScalar()
            }
        }

        // The arrays, inline tables and dotted keys' tables open around [at].
        var nesting = 0

        fun readArray(): ArrayValue {
            val start = at
            enter(start)
            val items = ArrayList<Value>()
            readItems(start, ']', "array", "value") {
                val item = readValue(inline = true)
                if (keepValues || item is InlineTable && keepInlineTable(item) || item is ArrayValue && item.items.isNotEmpty()) {
                    items += item
                }
            }
            return ArrayValue(items, start, at)
        }

        /** Into the array or inline table that opens at [at]; one past [MAX_NESTING] is not read, and is passed over as any item that cannot be. */
        fun enter(start: Int) {
            if (nesting >= MAX_NESTING) stop(start, start + 1, TOO_DEEP)
            nesting++
            at++
        }

        /** An inline table: over several lines, with a trailing comma, comments between its pairs (TOML 1.1). */
        fun readInlineTable(): InlineTable {
            val start = at
            enter(start)
            val pairs = ArrayList<Pair>()
            readItems(start, '}', "inline table", "pair") { pairs += readPair(inline = true) }
            return InlineTable(pairs, start, at)
        }

        /**
         * An array's values or an inline table's pairs, each read by [item], up to [close]. One that cannot be read is
         * passed over to the next ',' or [close] at its depth. Where a line that can only start a statement comes
         * first, the container ends before it, unclosed, and reading goes on from that line.
         */
        fun readItems(start: Int, close: Char, what: String, item: String, read: () -> Unit) = try {
            readOpen(start, close, what, item, read)
        } finally {
            nesting--
        }

        private fun readOpen(start: Int, close: Char, what: String, item: String, read: () -> Unit) {
            val unclosed = "The $what is never closed with '$close'."
            // Whether the error that stopped an item said it is never closed, so it is said once.
            var said = false
            // Whether an inline table has a line break or comment between its pairs, counted once it is closed.
            var lined = false
            fun blank() {
                if (!keepValues) {
                    skipBlank()
                    return
                }
                val from = at
                val counted = comments.size
                skipBlank()
                if (close == '}' && (comments.size > counted || (from until at).any { text[it] == '\n' })) lined = true
            }
            fun closed() {
                at++
                if (lined) linedTables += start
            }
            while (true) {
                blank()
                if (ended()) stop(start, start + 1, unclosed)
                if (startsStatement(close)) { error(start, start + 1, unclosed); return }
                if (peek() == close) { closed(); return }
                try {
                    read()
                    blank()
                    when (peek()) {
                        ',' -> at++
                        close -> { closed(); return }
                        else -> when {
                            ended() -> { said = true; stop(start, start + 1, unclosed) }
                            startsStatement(close) -> { error(start, start + 1, unclosed); return }
                            else -> stop(at, at + 1, "Expected ',' or '$close' after the $what's $item, found '${peek()}'.")
                        }
                    }
                } catch (stopped: Stop) {
                    when (passItem(close)) {
                        ',' -> {}
                        close -> return
                        '\n' -> { error(start, start + 1, unclosed); return }
                        else -> { if (!said) error(start, start + 1, unclosed); throw stopped }
                    }
                }
            }
        }

        /**
         * Past what is left of an item that could not be read: to just after the next ',' or [close] at its depth (which
         * it gives), or to a line that can only start a statement ('\n'), or to the text's end ('\u0000').
         */
        fun passItem(close: Char): Char {
            var depth = 0
            var lineStart = false
            if (startsStatement(close)) return '\n'
            while (at < n) {
                val c = text[at]
                if (c == '\n') { at++; lineStart = true; continue }
                if (lineStart && c != ' ' && c != '\t' && c != '\r') {
                    lineStart = false
                    if (depth == 0 && startsStatement(close)) return '\n'
                }
                when {
                    c == '"' || c == '\'' -> passString(c)
                    c == '#' -> at = lineEnd(at)
                    c == '[' || c == '{' -> { depth++; at++ }
                    c == ']' || c == '}' -> {
                        at++
                        if (depth == 0) { if (c == close) return close } else depth--
                    }
                    c == ',' && depth == 0 -> { at++; return ',' }
                    else -> at++
                }
            }
            return '\u0000'
        }

        /** Past a string from its opening [quote], as far as it goes. */
        fun passString(quote: Char) {
            if (peek(1) == quote && peek(2) == quote) {
                at += 3
                while (at < n && !(text[at] == quote && peek(1) == quote && peek(2) == quote)) at += if (quote == '"' && text[at] == '\\') 2 else 1
                at = minOf(n, at + 3)
                return
            }
            at++
            while (at < n && text[at] != quote && text[at] != '\n') at += if (quote == '"' && text[at] == '\\') 2 else 1
            if (at < n && text[at] == quote) at++
        }

        /** Whether only spaces stand between [at] and its line's start. */
        fun atLineStart(): Boolean {
            var i = at
            while (i > 0 && (text[i - 1] == ' ' || text[i - 1] == '\t')) i--
            return i == 0 || text[i - 1] == '\n'
        }

        /** Whether a statement starts at [at], the first character of its line that is not a space (see [TomlLines]). */
        fun startsStatement(close: Char): Boolean {
            if (!atLineStart()) return false
            val line = text.subSequence(at, lineEnd(at))
            return TomlLines.isHeader(line) || close == ']' && TomlLines.isPair(line)
        }

        fun readBasic(keep: Boolean = true): String {
            val start = at
            at++
            val out = if (keep) StringBuilder() else null
            while (true) {
                if (at >= n || text[at] == '\n' || (text[at] == '\r' && peek(1) == '\n')) stop(start, at, "The string is never closed with '\"' on its line.")
                val c = text[at]
                when {
                    c == '"' -> { at++; return out?.toString() ?: "" }
                    c == '\\' -> readEscape(out, multiline = false)
                    isControl(c) && c != '\t' -> { error(at, at + 1, "A string cannot hold the control character U+${hex(c.code, 4)}: write it as an escape."); out?.append(c); at++ }
                    else -> { out?.append(c); at++ }
                }
            }
        }

        fun readMultilineBasic(keep: Boolean = true): String {
            val start = at
            at += 3
            newline()
            val out = if (keep) StringBuilder() else null
            while (true) {
                if (at >= n) stop(start, start + 3, "The multi-line string is never closed with '\"\"\"'.")
                val c = text[at]
                when {
                    c == '"' && peek(1) == '"' && peek(2) == '"' -> {
                        // Up to two quotes before the closing three are the string's own.
                        var quotes = 3
                        while (quotes < 5 && peek(quotes) == '"') quotes++
                        if (out != null) repeat(quotes - 3) { out.append('"') }
                        at += quotes
                        return out?.toString() ?: ""
                    }
                    c == '\\' -> {
                        // A backslash ending its line trims every space and newline after it.
                        var i = at + 1
                        while (i < n && (text[i] == ' ' || text[i] == '\t')) i++
                        if (i < n && (text[i] == '\n' || (text[i] == '\r' && i + 1 < n && text[i + 1] == '\n'))) {
                            at = i
                            while (at < n && (text[at] == ' ' || text[at] == '\t' || text[at] == '\n' || (text[at] == '\r' && peek(1) == '\n'))) at++
                        } else readEscape(out, multiline = true)
                    }
                    c == '\r' && peek(1) == '\n' -> { out?.append('\n'); at += 2 }
                    c == '\n' -> { out?.append('\n'); at++ }
                    isControl(c) && c != '\t' -> { error(at, at + 1, "A string cannot hold the control character U+${hex(c.code, 4)}: write it as an escape."); out?.append(c); at++ }
                    else -> { out?.append(c); at++ }
                }
            }
        }

        fun readLiteral(keep: Boolean = true): String {
            val start = at
            at++
            val from = at
            while (true) {
                if (at >= n || text[at] == '\n' || (text[at] == '\r' && peek(1) == '\n')) stop(start, at, "The string is never closed with \"'\" on its line.")
                val c = text[at]
                if (c == '\'') { at++; return if (keep) text.substring(from, at - 1) else "" }
                if (isControl(c) && c != '\t') error(at, at + 1, "A literal string cannot hold the control character U+${hex(c.code, 4)}.")
                at++
            }
        }

        fun readMultilineLiteral(keep: Boolean = true): String {
            val start = at
            at += 3
            newline()
            val out = if (keep) StringBuilder() else null
            while (true) {
                if (at >= n) stop(start, start + 3, "The multi-line string is never closed with \"'''\".")
                val c = text[at]
                when {
                    c == '\'' && peek(1) == '\'' && peek(2) == '\'' -> {
                        var quotes = 3
                        while (quotes < 5 && peek(quotes) == '\'') quotes++
                        if (out != null) repeat(quotes - 3) { out.append('\'') }
                        at += quotes
                        return out?.toString() ?: ""
                    }
                    c == '\r' && peek(1) == '\n' -> { out?.append('\n'); at += 2 }
                    c == '\n' -> { out?.append('\n'); at++ }
                    isControl(c) && c != '\t' -> { error(at, at + 1, "A literal string cannot hold the control character U+${hex(c.code, 4)}."); out?.append(c); at++ }
                    else -> { out?.append(c); at++ }
                }
            }
        }

        fun readEscape(out: StringBuilder?, multiline: Boolean) {
            val start = at
            val c = peek(1)
            at += 2
            when (c) {
                'b' -> out?.append('\b')
                't' -> out?.append('\t')
                'n' -> out?.append('\n')
                'f' -> out?.append('\u000C')
                'r' -> out?.append('\r')
                'e' -> out?.append('\u001B')
                '"' -> out?.append('"')
                '\\' -> out?.append('\\')
                'x' -> { val cp = readHex(start, 2); out?.appendCodePointOf(cp) }
                'u' -> { val cp = readHex(start, 4); out?.appendCodePointOf(cp) }
                'U' -> { val cp = readHex(start, 8); out?.appendCodePointOf(cp) }
                else -> {
                    if (at > n) stop(start, n, "The string is never closed.")
                    // Reading goes on in the string: an escape it has not is one error, not the end of its value.
                    error(start, minOf(at, n), "'\\$c' is no escape TOML has: \\b \\t \\n \\f \\r \\e \\\" \\\\ \\xHH \\uHHHH and \\UHHHHHHHH are.")
                }
            }
        }

        fun readHex(start: Int, digits: Int): Int {
            if (at + digits > n || (0 until digits).any { !isHex(text[at + it]) }) {
                error(start, minOf(at + digits, n), "'\\${text[start + 1]}' is followed by $digits hexadecimal digits.")
                return 0xFFFD
            }
            val value = text.substring(at, at + digits).toLong(16)
            at += digits
            if (value > 0x10FFFF || value in 0xD800..0xDFFF) {
                error(start, at, "U+${value.toString(16).uppercase()} is no Unicode scalar value.")
                return 0xFFFD
            }
            return value.toInt()
        }

        /** A number, a boolean, a date or a time: the characters up to what may follow a value. */
        fun readScalar(): Value {
            val start = at
            while (at < n && isScalarChar(text[at])) at++
            // A date and a time apart by a space are one value.
            if (at - start == 10 && peek() == ' ' && DATE.matches(text.substring(start, at)) && at + 3 < n && text[at + 1].isDigit() && text[at + 2].isDigit() && text[at + 3] == ':') {
                at++
                while (at < n && isScalarChar(text[at])) at++
            }
            val token = text.substring(start, at)
            if (token.isEmpty()) stop(at, at + 1, "Expected a value, found '${peek()}'.")
            return scalar(token, start, at) ?: stop(
                start, at,
                if (token[0].isDigit() || (token[0] == '+' || token[0] == '-') && token.length > 1 && token[1].isDigit()) "'$token' is no number, date or time as TOML writes them: no leading zeros, '_' only between digits."
                else "'$token' is no TOML value: a string is quoted.",
            )
        }

        fun scalar(token: String, start: Int, end: Int): Value? {
            when (token) {
                "true" -> return BoolValue(true, start, end)
                "false" -> return BoolValue(false, start, end)
                "inf", "+inf" -> return FloatValue(Double.POSITIVE_INFINITY, start, end)
                "-inf" -> return FloatValue(Double.NEGATIVE_INFINITY, start, end)
                "nan", "+nan", "-nan" -> return FloatValue(Double.NaN, start, end)
            }
            // A number of digits alone, as most are, asks no pattern; nor does a date or time where neither can be.
            if (token.all { it in '0'..'9' } && (token.length == 1 || token[0] != '0')) return whole(token, token, 10, start, end)
            if (':' in token || token.length >= 10 && token[4] == '-') dateTime(token, start, end)?.let { return it }
            val plain = withoutSeparators(token) ?: return null
            integer(token, plain, start, end)?.let { return it }
            if (FLOAT.matches(plain)) {
                val value = plain.toDouble()
                if (value.isInfinite()) stop(start, end, "'$token' is too large for a 64-bit float.")
                return FloatValue(value, start, end)
            }
            return null
        }

        /** The whole number [token] is, its underscores taken out in [plain]; null where it is none. */
        fun integer(token: String, plain: String, start: Int, end: Int): Value? {
            val (digits, radix) = when {
                HEX.matches(plain) -> plain.substring(2) to 16
                OCTAL.matches(plain) -> plain.substring(2) to 8
                BINARY.matches(plain) -> plain.substring(2) to 2
                DECIMAL.matches(plain) -> plain.removePrefix("+") to 10
                else -> return null
            }
            return whole(token, digits, radix, start, end)
        }

        /** [token]'s [digits], well formed, so a number that cannot be read is out of range. */
        fun whole(token: String, digits: String, radix: Int, start: Int, end: Int): Value =
            IntegerValue(digits.toLongOrNull(radix) ?: stop(start, end, "'$token' is beyond a 64-bit integer's range."), start, end)

        fun dateTime(token: String, start: Int, end: Int): Value? {
            val m = DATE_TIME.matchEntire(token) ?: return null
            val (date, time, offset) = Triple(m.groups[1]?.value, m.groups[3]?.value, m.groups[8]?.value)
            if (date == null && time == null) return null
            if ((m.groups[2] != null) != (date != null && time != null)) return null
            if (date != null) {
                val (y, mo, d) = date.split('-').map(String::toInt)
                val days = when (mo) { 1, 3, 5, 7, 8, 10, 12 -> 31; 4, 6, 9, 11 -> 30; 2 -> if (y % 4 == 0 && (y % 100 != 0 || y % 400 == 0)) 29 else 28; else -> stop(start, end, "Month $mo is no month.") }
                if (d < 1 || d > days) stop(start, end, "$date has no day $d.")
            }
            if (time != null) {
                val hour = m.groups[4]!!.value.toInt()
                val minute = m.groups[5]!!.value.toInt()
                val second = m.groups[6]?.value?.toInt() ?: 0
                if (hour > 23 || minute > 59 || second > 60) stop(start, end, "$time is no time of day.")
            }
            if (offset != null && offset.length > 1) {
                val (oh, om) = offset.substring(1).split(':').map(String::toInt)
                if (oh > 23 || om > 59) stop(start, end, "$offset is no offset.")
            }
            val kind = when {
                date != null && time != null -> if (offset != null) DateTimeKind.OFFSET_DATE_TIME else DateTimeKind.LOCAL_DATE_TIME
                date != null -> if (offset != null) return null else DateTimeKind.LOCAL_DATE
                else -> if (offset != null) return null else DateTimeKind.LOCAL_TIME
            }
            return DateTimeValue(token, kind, start, end)
        }
    }
}

/** A problem in a TOML document: where it is and what is wrong; an [error], or a warning where not. */
class TomlError(val start: Int, val end: Int, val message: String, val error: Boolean = true) {
    override fun toString(): String = "$start-$end: $message"
}

private fun isBare(c: Char): Boolean = c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c == '_' || c == '-'

private fun isHex(c: Char): Boolean = c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F'

/** What TOML allows in no string or comment unescaped: U+0000 to U+001F (tab and newlines aside, which callers allow) and U+007F. */
internal fun isControl(c: Char): Boolean = c < ' ' || c == '\u007F'

private fun isScalarChar(c: Char): Boolean = c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c == '_' || c == '-' || c == '+' || c == '.' || c == ':'

private val DATE = Regex("""\d{4}-\d{2}-\d{2}""")

// A date, a time, or both apart by T or a space, with an offset; seconds may be left out (TOML 1.1), and with them the fraction.
private val DATE_TIME = Regex("""(\d{4}-\d{2}-\d{2})?([Tt ])?((\d{2}):(\d{2})(?::(\d{2})(\.\d+)?)?)?([Zz]|[+-]\d{2}:\d{2})?""")

/**
 * [token] without the underscores between a number's digits, or null where one stands anywhere else. They are taken out
 * before the patterns below, which then repeat no group: a pattern goes a call deeper for each time it repeats one, and a
 * number of thousands of digits ended a native program.
 */
private fun withoutSeparators(token: String): String? {
    if ('_' !in token) return token
    val hex = token.startsWith("0x")
    fun digit(i: Int): Boolean = i in token.indices && (token[i] in '0'..'9' || hex && i > 1 && (token[i] in 'a'..'f' || token[i] in 'A'..'F'))
    for (i in token.indices) if (token[i] == '_' && !(digit(i - 1) && digit(i + 1))) return null
    return token.replace("_", "")
}

private val DECIMAL = Regex("""[+-]?(0|[1-9]\d*)""")
private val HEX = Regex("""0x[0-9A-Fa-f]+""")
private val OCTAL = Regex("""0o[0-7]+""")
private val BINARY = Regex("""0b[01]+""")
private val FLOAT = Regex("""[+-]?(0|[1-9]\d*)(\.\d+([eE][+-]?\d+)?|[eE][+-]?\d+)""")
