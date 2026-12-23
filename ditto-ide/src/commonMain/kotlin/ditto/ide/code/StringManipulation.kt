@file:OptIn(ExperimentalEncodingApi::class)

package ditto.ide.code

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.random.Random
import toolkit.text.SourceText
import toolkit.text.loc

/** The families string manipulation's commands come in, as the right-click menu's submenus and the keys page name them. */
enum class StringFamily(val title: SourceText, val explains: SourceText) {
    CASE("Case", "Changes the case of the words at each selection"),
    LINES("Lines", "Sorts, joins or changes the lines at each selection"),
    ESCAPE("Escape", "Escapes or unescapes the text at each selection"),
    ENCODE("Encode", "Encodes or decodes the text at each selection"),
    NUMBERS("Numbers", "Changes the numbers at each selection"),
    OTHER("Other", "Changes the text at each selection"),
}

/**
 * A string manipulation: [id] on the keys page, [title] in quick search and the right-click menu, in [family]. It
 * [applies] where there is text for it (a selection, or what it takes at a caret), and [run] makes it at every
 * selection as one undo step, returning whether anything changed.
 */
class StringCommand internal constructor(
    val id: String,
    val title: SourceText,
    val family: StringFamily,
    private val takes: (CodeEditor) -> Boolean,
    private val make: (CodeEditor, String) -> Boolean,
) {
    fun applies(editor: CodeEditor): Boolean = !editor.readOnly && takes(editor)

    fun run(editor: CodeEditor): Boolean = applies(editor) && make(editor, title.loc)
}

/**
 * The code editor's string manipulation, as JetBrains' String Manipulation plugin has it, in every language: case,
 * lines, escapes, encodings, numbers, alignment and quotes. Each works on every selection; at an empty caret a case
 * change takes the word there, a number change the number there and a quote swap the string there, and a line command
 * the whole text (Join lines the caret's line and the next).
 */
object StringManipulation {
    /** What Shuffle lines draws from; a test gives its own. */
    var random: Random = Random.Default

    val commands: List<StringCommand> = buildList {
        fun case(id: String, title: SourceText, convert: (String) -> String) = add(StringCommand(id, title, StringFamily.CASE, ::hasTextOrWord) { e, t -> text(e, t, AtCaret.WORD, convert) })
        case("to-camel-case", "To camelCase") { phrase(it) { words -> words.mapIndexed { i, w -> if (i == 0) w.lowercase() else capital(w) }.joinToString("") } }
        case("to-pascal-case", "To PascalCase") { phrase(it) { words -> words.joinToString("") { w -> capital(w) } } }
        case("to-snake-case", "To snake_case") { phrase(it) { words -> words.joinToString("_") { w -> w.lowercase() } } }
        case("to-screaming-snake-case", "To SCREAMING_SNAKE_CASE") { phrase(it) { words -> words.joinToString("_") { w -> w.uppercase() } } }
        case("to-kebab-case", "To kebab-case") { phrase(it) { words -> words.joinToString("-") { w -> w.lowercase() } } }
        case("to-dot-case", "To dot.case") { phrase(it) { words -> words.joinToString(".") { w -> w.lowercase() } } }
        case("to-title-case", "To Title Case") { phrase(it) { words -> words.joinToString(" ") { w -> capital(w) } } }
        case("to-sentence-case", "To Sentence case") { phrase(it) { words -> words.mapIndexed { i, w -> if (i == 0) capital(w) else w.lowercase() }.joinToString(" ") } }
        case("to-upper-case", "To UPPER CASE") { it.uppercase() }
        case("to-lower-case", "To lower case") { it.lowercase() }
        case("invert-case", "Invert case") { s -> buildString(s.length) { for (c in s) append(if (c.isUpperCase()) c.lowercaseChar() else if (c.isLowerCase()) c.uppercaseChar() else c) } }

        fun lines(id: String, title: SourceText, change: (List<String>) -> List<String>) = add(StringCommand(id, title, StringFamily.LINES, { true }) { e, t -> lines(e, t, change) })
        lines("sort-lines", "Sort lines") { it.sorted() }
        lines("sort-lines-descending", "Sort lines descending") { it.sortedDescending() }
        lines("sort-lines-by-length", "Sort lines by length") { it.sortedWith(compareBy<String> { line -> line.length }.thenBy { line -> line }) }
        lines("sort-lines-ignoring-case", "Sort lines ignoring case") { it.sortedWith(String.CASE_INSENSITIVE_ORDER.thenBy { line -> line }) }
        lines("reverse-lines", "Reverse lines") { it.reversed() }
        lines("shuffle-lines", "Shuffle lines") { it.shuffled(random) }
        lines("remove-duplicate-lines", "Remove duplicate lines") { it.distinct() }
        lines("trim-lines", "Trim lines") { it.map(String::trim) }
        add(StringCommand("join-lines", "Join lines", StringFamily.LINES, { true }, ::join))
        add(StringCommand("align-to-columns", "Align to columns", StringFamily.LINES, ::hasMultiLineSelection, ::align))

        fun code(id: String, title: SourceText, family: StringFamily, convert: (String) -> String?) = add(StringCommand(id, title, family, ::hasSelection) { e, t -> text(e, t, AtCaret.NONE, convert) })
        code("escape-java", "Escape Java string", StringFamily.ESCAPE) { escapeJava(it, dollar = false) }
        code("unescape-java", "Unescape Java string", StringFamily.ESCAPE) { unescapeJava(it) }
        code("escape-kotlin", "Escape Kotlin string", StringFamily.ESCAPE) { escapeJava(it, dollar = true) }
        code("unescape-kotlin", "Unescape Kotlin string", StringFamily.ESCAPE) { unescapeJava(it) }
        code("escape-json", "Escape JSON string", StringFamily.ESCAPE, ::escapeJson)
        code("unescape-json", "Unescape JSON string", StringFamily.ESCAPE) { unescapeJava(it) }
        code("escape-xml", "Escape XML", StringFamily.ESCAPE) { escapeMarkup(it, html = false) }
        code("unescape-xml", "Unescape XML", StringFamily.ESCAPE) { unescapeMarkup(it, html = false) }
        code("escape-html", "Escape HTML", StringFamily.ESCAPE) { escapeMarkup(it, html = true) }
        code("unescape-html", "Unescape HTML", StringFamily.ESCAPE) { unescapeMarkup(it, html = true) }
        code("escape-regex", "Escape regular expression", StringFamily.ESCAPE) { s -> buildString { for (c in s) { if (c in REGEX_SPECIAL) append('\\'); append(c) } } }
        code("unescape-regex", "Unescape regular expression", StringFamily.ESCAPE) { s -> Regex("""\\([\\^$.|?*+()\[\]{}/-])""").replace(s) { it.groupValues[1] } }
        code("encode-base64", "Encode Base64", StringFamily.ENCODE) { Base64.Default.encode(it.encodeToByteArray()) }
        code("decode-base64", "Decode Base64", StringFamily.ENCODE, ::decodeBase64)
        code("encode-url", "Encode URL", StringFamily.ENCODE) { encodeUrl(it).replace("+", "%20") }
        code("decode-url", "Decode URL", StringFamily.ENCODE) { runCatching { decodeUrl(it.replace("+", "%2B")) }.getOrNull() }
        code("encode-hex", "Encode hex", StringFamily.ENCODE) { s -> s.encodeToByteArray().joinToString("") { b -> (b.toInt() and 0xFF).toString(16).padStart(2, '0') } }
        code("decode-hex", "Decode hex", StringFamily.ENCODE, ::decodeHex)

        add(StringCommand("increment-numbers", "Increment numbers", StringFamily.NUMBERS, ::hasTextOrNumber) { e, t -> text(e, t, AtCaret.NUMBER) { step(it, up = true) } })
        add(StringCommand("decrement-numbers", "Decrement numbers", StringFamily.NUMBERS, ::hasTextOrNumber) { e, t -> text(e, t, AtCaret.NUMBER) { step(it, up = false) } })
        add(StringCommand("swap-quotes", "Swap quotes", StringFamily.OTHER, ::hasTextOrString) { e, t -> text(e, t, AtCaret.STRING, ::swapQuotes) })
    }

    /** The command [id], or null where there is none. */
    fun command(id: String): StringCommand? = commands.firstOrNull { it.id == id }

    /** What a command takes at an empty caret. */
    private enum class AtCaret { NONE, WORD, NUMBER, STRING }

    /**
     * Puts [convert]'s text in place of each selection's, or of what [at] takes at an empty caret, as one undo step
     * named [title]: a selection stays on what it became, a caret where it was in it. Where [convert] gives null or the
     * same text, that selection is left as it was.
     */
    private fun text(editor: CodeEditor, title: String, at: AtCaret, convert: (String) -> String?): Boolean {
        val buffer = editor.buffer
        return editor.replaceEach(EditKind.OTHER, title) { selection ->
            val range = if (!selection.empty) selection.start to selection.end else caretRange(buffer, selection.caret, at) ?: return@replaceEach null
            val old = buffer.text(range.first, range.second)
            val new = convert(old)?.takeIf { it != old } ?: return@replaceEach null
            if (selection.empty) {
                val into = buffer.offsetOf(selection.caret) - buffer.offsetOf(range.first)
                CodeEditor.Replacement(range.first, range.second, new, caretAt = into.coerceAtMost(new.length))
            } else {
                CodeEditor.Replacement(range.first, range.second, new, caretAt = new.length, selectFrom = 0)
            }
        }
    }

    /** What [at] takes at the caret [place]: the word, the number or the quoted string there; null where there is none. */
    private fun caretRange(buffer: TextBuffer, place: Place, at: AtCaret): Pair<Place, Place>? {
        val line = buffer.line(place.line)
        val column = place.column
        return when (at) {
            AtCaret.NONE -> null
            AtCaret.WORD -> CodeActions.wordAt(buffer, place).takeIf { (a, b) -> b.column > a.column && CodeActions.classOf(line[a.column]) == CodeActions.CharClass.WORD }
            AtCaret.NUMBER -> numberAt(line, column)?.let { Place(place.line, it.first) to Place(place.line, it.last + 1) }
            AtCaret.STRING -> quoted(line, column)?.let { Place(place.line, it.first) to Place(place.line, it.last + 1) }
        }
    }

    private fun hasSelection(editor: CodeEditor) = editor.selections.any { !it.empty }

    private fun hasMultiLineSelection(editor: CodeEditor) = editor.selections.any { it.end.line > it.start.line }

    private fun hasTextOrWord(editor: CodeEditor) = editor.selections.any { !it.empty || caretRange(editor.buffer, it.caret, AtCaret.WORD) != null }

    private fun hasTextOrNumber(editor: CodeEditor) = editor.selections.any {
        if (it.empty) caretRange(editor.buffer, it.caret, AtCaret.NUMBER) != null else holds(editor.buffer, it, ::isDigit)
    }

    private fun hasTextOrString(editor: CodeEditor) = editor.selections.any {
        if (it.empty) caretRange(editor.buffer, it.caret, AtCaret.STRING) != null else holds(editor.buffer, it) { c -> c == '"' || c == '\'' }
    }

    /** Whether [selection] has a character that is [wanted], read line by line: asked at every key, so never a copy of the whole. */
    private fun holds(buffer: TextBuffer, selection: Selection, wanted: (Char) -> Boolean): Boolean {
        for (number in selection.start.line..selection.end.line) {
            val line = buffer.line(number)
            val from = if (number == selection.start.line) selection.start.column else 0
            val to = if (number == selection.end.line) selection.end.column else line.length
            for (i in from until to) if (wanted(line[i])) return true
        }
        return false
    }

    // --- Case ---

    /**
     * [join] of the words of [text], where it is one phrase (letters, digits and the separators _ - . and space, on one
     * line); otherwise of each name in it, the rest left as it is, so that a selected line's names each change.
     */
    private fun phrase(text: String, join: (List<String>) -> String): String {
        if (PHRASE.matches(text)) return words(text).takeIf { it.isNotEmpty() }?.let(join) ?: text
        return NAME.replace(text) { match -> words(match.value).takeIf { it.isNotEmpty() }?.let(join) ?: match.value }
    }

    /** The words of [text]: split at anything but letters and digits, and where the case turns, "HTTPServer" as HTTP, Server. */
    internal fun words(text: String): List<String> {
        val words = ArrayList<String>()
        for (part in text.split(SEPARATORS)) {
            if (part.isEmpty()) continue
            var start = 0
            for (i in 1 until part.length) {
                val before = part[i - 1]
                val c = part[i]
                val next = part.getOrNull(i + 1)
                val turns = c.isUpperCase() && (before.isLowerCase() || before.isDigit() || (before.isUpperCase() && next != null && next.isLowerCase()))
                if (turns) {
                    words += part.substring(start, i)
                    start = i
                }
            }
            words += part.substring(start)
        }
        return words
    }

    private fun capital(word: String) = word.lowercase().replaceFirstChar { it.titlecaseChar() }

    // --- Lines ---

    /**
     * The lines each selection covers, or the whole text for an empty caret, through [change], as one undo step named
     * [title]: a selection then covers the lines it became, a caret stays where it was.
     */
    private fun lines(editor: CodeEditor, title: String, change: (List<String>) -> List<String>): Boolean {
        val buffer = editor.buffer
        val blocks = blocks(editor) { selection -> if (selection.empty) 0..buffer.lineCount - 1 else covered(selection) }
        return rewrite(editor, title, blocks, change) { selection, block, lines ->
            if (selection.empty) selection else Selection(Place(block.first, 0), Place(block.first + lines.lastIndex, lines.last().length))
        }
    }

    /** Joins the lines each selection covers, or a caret's line and the next, with one space, as IntelliJ's Join Lines. */
    private fun join(editor: CodeEditor, title: String): Boolean {
        val buffer = editor.buffer
        val blocks = blocks(editor) { selection ->
            if (selection.empty) selection.caret.line..minOf(selection.caret.line + 1, buffer.lineCount - 1) else covered(selection)
        }
        val joined: (List<String>) -> List<String> = { lines ->
            listOf(lines.drop(1).fold(lines.first()) { text, next -> joinTwo(text, next) })
        }
        return rewrite(editor, title, blocks, joined) { selection, block, lines ->
            if (selection.empty) Selection(Place(block.first, joinTwo(buffer.line(block.first), "").length)) else Selection(Place(block.first, 0), Place(block.first, lines.last().length))
        }
    }

    private fun joinTwo(text: String, next: String): String {
        val tail = next.trimStart()
        val head = text.trimEnd()
        return if (tail.isEmpty()) head else if (head.isEmpty()) tail else "$head $tail"
    }

    /** Lines each selection covers, aligned to columns at the separator they all have, as JetBrains' Align to Columns. */
    private fun align(editor: CodeEditor, title: String): Boolean {
        val blocks = blocks(editor) { selection -> if (selection.end.line > selection.start.line) covered(selection) else null }
        return rewrite(editor, title, blocks, ::alignLines) { _, block, lines ->
            Selection(Place(block.first, 0), Place(block.first + lines.lastIndex, lines.last().length))
        }
    }

    /** [lines] aligned at the first of the separators every line that is not blank holds; as they were where there is none. */
    internal fun alignLines(lines: List<String>): List<String> {
        val full = lines.filter { it.isNotBlank() }
        val separator = ALIGN_SEPARATORS.firstOrNull { sep -> full.size > 1 && full.all { sep in it } } ?: return lines
        val every = separator == "," || separator == "|"
        val cells = lines.map { line ->
            if (line.isBlank()) null
            else {
                val parts = if (every) line.split(separator) else listOf(line.substringBefore(separator), line.substringAfter(separator))
                parts.mapIndexed { i, part -> if (i == 0) part.trimEnd() else part.trim() }
            }
        }
        val columns = cells.maxOf { it?.size ?: 0 }
        val widths = IntArray(columns)
        for (row in cells) row?.forEachIndexed { i, cell -> if (i < row.lastIndex) widths[i] = maxOf(widths[i], cell.length) }
        // An assignment's or an arrow's separator lines up, a list's cells after their commas.
        val before = separator != "," && separator != ":"
        return cells.mapIndexed { index, row ->
            if (row == null) lines[index]
            else buildString {
                for ((i, cell) in row.withIndex()) {
                    if (i == row.lastIndex) { append(cell); break }
                    if (before) append(cell.padEnd(widths[i])).append(' ').append(separator).append(' ')
                    else append((cell + separator).padEnd(widths[i] + separator.length)).append(' ')
                }
            }.trimEnd()
        }
    }

    /** The whole lines [selection] covers: its last line left out where it ends at that line's start. */
    private fun covered(selection: Selection): IntRange {
        val end = if (selection.end.column == 0 && selection.end.line > selection.start.line) selection.end.line - 1 else selection.end.line
        return selection.start.line..end
    }

    /** The line ranges [of] gives each selection (null for none), those that overlap or touch merged, in order. */
    private fun blocks(editor: CodeEditor, of: (Selection) -> IntRange?): List<IntRange> {
        val ranges = editor.selections.mapNotNull(of).sortedBy { it.first }
        val merged = ArrayList<IntRange>()
        for (range in ranges) {
            val last = merged.lastOrNull()
            if (last != null && range.first <= last.last) merged[merged.lastIndex] = last.first..maxOf(last.last, range.last)
            else merged += range
        }
        return merged
    }

    /**
     * Puts [change]'s lines in place of each block's, as one undo step named [title]; each selection goes where
     * [after] puts it in its block's new lines, the blocks below having moved by the lines gained or lost above them.
     */
    private fun rewrite(
        editor: CodeEditor,
        title: String,
        blocks: List<IntRange>,
        change: (List<String>) -> List<String>,
        after: (Selection, IntRange, List<String>) -> Selection,
    ): Boolean {
        if (blocks.isEmpty()) return false
        val buffer = editor.buffer
        val replacements = ArrayList<CodeEditor.Replacement>()
        val moved = ArrayList<Pair<IntRange, List<String>>>()
        var shift = 0
        for (block in blocks) {
            val old = block.map(buffer::line)
            val new = change(old).ifEmpty { listOf("") }
            if (new != old) replacements += CodeEditor.Replacement(Place(block.first, 0), Place(block.last, old.last().length), new.joinToString("\n"))
            moved += (block.first + shift)..(block.first + shift + new.lastIndex) to new
            shift += new.size - old.size
        }
        if (replacements.isEmpty()) return false
        val selections = editor.selections.map { selection ->
            val index = blocks.indexOfFirst { selection.start.line in it || selection.caret.line in it }
            if (index < 0) selection else moved[index].let { (range, lines) -> after(selection, range, lines) }
        }
        return editor.change(EditKind.OTHER, replacements, selections, title)
    }

    // --- Escapes ---

    private fun escapeJava(text: String, dollar: Boolean) = buildString(text.length + 8) {
        for (c in text) when (c) {
            '\\' -> append("\\\\")
            '"' -> append("\\\"")
            '\'' -> append("\\'")
            '\n' -> append("\\n")
            '\t' -> append("\\t")
            '\r' -> append("\\r")
            '\b' -> append("\\b")
            '$' -> append(if (dollar) "\\$" else "$")
            else -> if (c < ' ') append("\\u").append(c.code.toString(16).padStart(4, '0')) else append(c)
        }
    }

    private fun escapeJson(text: String) = buildString(text.length + 8) {
        for (c in text) when (c) {
            '\\' -> append("\\\\")
            '"' -> append("\\\"")
            '\n' -> append("\\n")
            '\t' -> append("\\t")
            '\r' -> append("\\r")
            '\b' -> append("\\b")
            '\u000C' -> append("\\f")
            else -> if (c < ' ') append("\\u").append(c.code.toString(16).padStart(4, '0')) else append(c)
        }
    }

    /** [text] with the backslash escapes of Java, Kotlin and JSON taken out; an unknown one left as it is. */
    private fun unescapeJava(text: String) = buildString(text.length) {
        var i = 0
        while (i < text.length) {
            val c = text[i]
            val next = text.getOrNull(i + 1)
            if (c != '\\' || next == null) { append(c); i++; continue }
            val simple = when (next) {
                'n' -> '\n'; 't' -> '\t'; 'r' -> '\r'; 'b' -> '\b'; 'f' -> '\u000C'
                '\\', '"', '\'', '$', '/' -> next
                else -> null
            }
            if (simple != null) { append(simple); i += 2; continue }
            val hex = if (next == 'u') text.substring(i + 2, minOf(i + 6, text.length)) else ""
            if (hex.length == 4 && hex.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) { append(hex.toInt(16).toChar()); i += 6; continue }
            append(c)
            i++
        }
    }

    private fun escapeMarkup(text: String, html: Boolean) = buildString(text.length + 8) {
        for (c in text) when (c) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            '\'' -> append(if (html) "&#39;" else "&apos;")
            else -> append(c)
        }
    }

    /** [text] with its character references read: numeric ones, XML's five, and HTML's common names for HTML. */
    private fun unescapeMarkup(text: String, html: Boolean) = ENTITY.replace(text) { match ->
        val name = match.groupValues[1]
        val code = when {
            name.startsWith("#x") || name.startsWith("#X") -> name.substring(2).toIntOrNull(16)
            name.startsWith("#") -> name.substring(1).toIntOrNull()
            else -> (if (html) HTML_ENTITIES[name] else XML_ENTITIES[name])
        }
        if (code == null || code !in 0..0x10FFFF) match.value else codePointText(code)
    }

    // --- Encodings ---

    private fun decodeBase64(text: String): String? {
        val clean = text.filterNot { it.isWhitespace() }
        val bytes = runCatching { BASE64.decode(clean) }.getOrNull() ?: runCatching { BASE64_URL.decode(clean) }.getOrNull() ?: return null
        return utf8(bytes)
    }

    private fun decodeHex(text: String): String? {
        val clean = text.filterNot { it.isWhitespace() }.removePrefix("0x")
        if (clean.isEmpty() || clean.length % 2 != 0 || clean.any { it.digitToIntOrNull(16) == null }) return null
        return utf8(ByteArray(clean.length / 2) { ((clean[it * 2].digitToInt(16) shl 4) or clean[it * 2 + 1].digitToInt(16)).toByte() })
    }

    /** [bytes] read as UTF-8, or null where they are not text. */
    private fun utf8(bytes: ByteArray): String? = try {
        bytes.decodeToString(throwOnInvalidSequence = true)
    } catch (_: CharacterCodingException) {
        null
    }

    // Java's Base64 decoders, which take the last unit's padding or its absence.
    private val BASE64 = Base64.Default.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL)
    private val BASE64_URL = Base64.UrlSafe.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL)

    /** [text] as an HTML form encodes it (Java's URLEncoder in UTF-8): letters, digits and `.-*_` kept, a space `+`, the rest `%XX`. */
    private fun encodeUrl(text: String): String = buildString {
        for (b in text.encodeToByteArray()) {
            val c = (b.toInt() and 0xFF).toChar()
            when {
                c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '.' || c == '-' || c == '*' || c == '_' -> append(c)
                c == ' ' -> append('+')
                else -> append('%').append(HEX[(b.toInt() shr 4) and 0xF]).append(HEX[b.toInt() and 0xF])
            }
        }
    }

    /** [text] as Java's URLDecoder reads it in UTF-8: `+` a space, `%XX` a byte; throws on a `%` without two hexadecimal digits. */
    private fun decodeUrl(text: String): String = buildString {
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when (c) {
                '+' -> { append(' '); i++ }
                '%' -> {
                    val bytes = ArrayList<Byte>()
                    while (i < text.length && text[i] == '%') {
                        require(i + 2 < text.length) { "an incomplete escape" }
                        val high = text.getOrNull(i + 1)?.digitToIntOrNull(16)
                        val low = text.getOrNull(i + 2)?.digitToIntOrNull(16)
                        require(high != null && low != null) { "an escape that is not hexadecimal" }
                        bytes += ((high shl 4) or low).toByte()
                        i += 3
                    }
                    append(bytes.toByteArray().decodeToString())
                }
                else -> { append(c); i++ }
            }
        }
    }

    private const val HEX = "0123456789ABCDEF"

    // --- Numbers and quotes ---

    /** [text] with each whole number in it moved one [up] or down, keeping its digits' width where it had leading zeros. */
    private fun step(text: String, up: Boolean): String = buildString {
        var at = 0
        var i = 0
        while (i < text.length) {
            if (!isDigit(text[i])) { i++; continue }
            val start = signed(text, i)
            while (i < text.length && isDigit(text[i])) i++
            append(text, at, start).append(stepNumber(text.substring(start, i), up))
            at = i
        }
        append(text, at, text.length)
    }

    private fun stepNumber(number: String, up: Boolean): String {
        val negative = number.startsWith("-")
        val magnitude = number.removePrefix("-").trimStart('0').ifEmpty { "0" }
        // Away from zero adds one to the magnitude; towards it takes one off, and zero goes to one the other side.
        val (resultNegative, abs) = when {
            magnitude == "0" -> !up to "1"
            negative != up -> negative to addOne(magnitude)
            else -> negative to subtractOne(magnitude)
        }
        val digits = number.removePrefix("-").length
        return (if (resultNegative && abs != "0") "-" else "") + if (number.trimStart('-').startsWith("0") && digits > 1) abs.padStart(digits, '0') else abs
    }

    /**
     * The whole number of [line] the caret at [column] is in or touches, read outwards from there: every key asks for it,
     * and a pattern that looks behind reads a long line again from its start for each character natively.
     */
    private fun numberAt(line: String, column: Int): IntRange? {
        var start = when {
            column > 0 && isDigit(line[column - 1]) -> column - 1
            column < line.length && isDigit(line[column]) -> column
            column + 1 < line.length && line[column] == '-' && isDigit(line[column + 1]) -> column + 1
            else -> return null
        }
        var end = start
        while (start > 0 && isDigit(line[start - 1])) start--
        while (end < line.length && isDigit(line[end])) end++
        val first = signed(line, start)
        return if (first <= column) first until end else null
    }

    /** Where the number whose digits start at [digits] starts: at its minus, unless that joins it to a word ("a-1", "2-1"). */
    private fun signed(text: String, digits: Int): Int {
        val minus = digits - 1
        if (minus < 0 || text[minus] != '-') return digits
        return if (minus > 0 && NAME.matches(text.substring(minus - 1, minus))) digits else minus
    }

    private fun isDigit(c: Char) = c in '0'..'9'

    /** The decimal digits [digits] plus one. */
    private fun addOne(digits: String): String {
        val out = digits.toCharArray()
        var i = out.size - 1
        while (i >= 0 && out[i] == '9') out[i--] = '0'
        return if (i < 0) "1" + out.concatToString() else { out[i] = out[i] + 1; out.concatToString() }
    }

    /** The decimal digits [digits] (more than zero) less one, without leading zeros. */
    private fun subtractOne(digits: String): String {
        val out = digits.toCharArray()
        var i = out.size - 1
        while (out[i] == '0') out[i--] = '9'
        out[i] = out[i] - 1
        return out.concatToString().trimStart('0').ifEmpty { "0" }
    }

    /** [text] with its single and double quotes swapped. */
    private fun swapQuotes(text: String) = buildString(text.length) { for (c in text) append(if (c == '"') '\'' else if (c == '\'') '"' else c) }

    /** The quoted string, quotes and all, that [column] of [line] lies in; null where it lies in none. */
    private fun quoted(line: String, column: Int): IntRange? {
        var i = 0
        while (i < line.length) {
            val quote = line[i]
            if (quote != '"' && quote != '\'') { i++; continue }
            var j = i + 1
            while (j < line.length && line[j] != quote) j += if (line[j] == '\\') 2 else 1
            if (j >= line.length) return null
            if (column in i..j + 1) return i..j
            i = j + 1
        }
        return null
    }

    private val PHRASE = Regex("""[\p{L}\p{N}_.\- ]+""")
    private val NAME = Regex("""[\p{L}\p{N}_]+""")
    private val SEPARATORS = Regex("""[^\p{L}\p{N}]+""")
    private val ENTITY = Regex("""&(#[xX]?[0-9A-Fa-f]+|[A-Za-z][A-Za-z0-9]*);""")
    private const val REGEX_SPECIAL = """\^$.|?*+()[]{}/"""
    private val ALIGN_SEPARATORS = listOf("->", "=", ":", "|", ",")
    private val XML_ENTITIES = mapOf("amp" to '&'.code, "lt" to '<'.code, "gt" to '>'.code, "quot" to '"'.code, "apos" to '\''.code)
    private val HTML_ENTITIES = XML_ENTITIES + mapOf(
        "nbsp" to 0xA0, "copy" to 0xA9, "reg" to 0xAE, "trade" to 0x2122, "hellip" to 0x2026, "mdash" to 0x2014, "ndash" to 0x2013,
        "lsquo" to 0x2018, "rsquo" to 0x2019, "ldquo" to 0x201C, "rdquo" to 0x201D, "euro" to 0x20AC, "pound" to 0xA3, "yen" to 0xA5,
        "cent" to 0xA2, "sect" to 0xA7, "deg" to 0xB0, "plusmn" to 0xB1, "times" to 0xD7, "divide" to 0xF7, "middot" to 0xB7,
        "bull" to 0x2022, "laquo" to 0xAB, "raquo" to 0xBB, "iexcl" to 0xA1, "iquest" to 0xBF, "para" to 0xB6, "micro" to 0xB5,
    )
}
