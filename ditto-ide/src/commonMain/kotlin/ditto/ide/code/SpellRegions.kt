package ditto.ide.code

/**
 * Where a text is read for spelling: its language's prose where it says ([Language.prose]: Markdown's, not fenced code,
 * code spans, link addresses, HTML tags or autolinks), otherwise the comments and strings the highlighter has read
 * (code itself is not prose).
 */
object SpellRegions {
    /** The ranges of [editor]'s text to check, as offsets of it, in order. */
    fun of(editor: CodeEditor): List<IntRange> =
        editor.language.prose?.of(editor.text, null) ?: commentsAndStrings(editor, 0, editor.buffer.lineCount - 1, editor.text)

    /**
     * The prose of Markdown [text]: it all, but what is not for reading. [inFence] is the fence open where [text] starts,
     * a piece of a larger text ([fenceAt]); null at a text's start.
     */
    fun markdown(text: String, inFence: String? = null): List<IntRange> {
        val skipped = ArrayList<IntRange>()
        // Fenced blocks, as ``` or ~~~ lines open and close them.
        var at = 0
        var fence: String? = inFence
        var fenceFrom = 0
        while (at <= text.length) {
            val end = text.indexOf('\n', at).let { if (it < 0) text.length else it }
            val marker = fenceMarker(text.substring(at, end))
            if (fence == null && marker != null) {
                fence = marker
                fenceFrom = at
            } else if (fence != null && marker != null && closes(fence, marker, text.substring(at, end))) {
                skipped += fenceFrom until end
                fence = null
            }
            at = end + 1
        }
        if (fence != null) skipped += fenceFrom until text.length
        // Inline: code spans, link and image addresses, HTML tags, autolinks, bare links.
        for ((pattern, end) in INLINE) for (match in pattern.findAll(upToLast(text, end))) {
            val group = if (match.groups.size > 1 && match.groups[1] != null) match.groups[1]!!.span else match.range
            skipped += group
        }
        return complement(skipped, text.length)
    }

    // Each with the character it ends at, where it always ends at one.
    private val INLINE = listOf(
        Regex("`+[^`\\n]*`+") to '`',
        Regex("\\]\\(([^)\\n]*)\\)") to ')',
        Regex("\\]\\[[^\\]\\n]*\\]") to ']',
        Regex("^\\s{0,3}\\[[^\\]\\n]+]:.*$", RegexOption.MULTILINE) to null,
        Regex("</?[A-Za-z][^>\\n]*>") to '>',
        Regex("<[A-Za-z][A-Za-z0-9+.-]*:[^>\\s]*>") to '>',
        Regex("(?:https?|ftp)://\\S+") to null,
    )

    /**
     * [text] up to its last [end], past which nothing that ends with one can be: many opened there and never closed
     * (`<a <a <a`) would each be read to the end of the line. All of it where [end] is null.
     */
    fun upToLast(text: String, end: Char?): String = if (end == null) text else text.substring(0, text.lastIndexOf(end) + 1)

    /** The fence (its marker) open at the start of line [line] of [lines], as [markdown] reads them; null where none is. */
    fun fenceAt(lines: List<String>, line: Int): String? {
        var fence: String? = null
        for (i in 0 until minOf(line, lines.size)) {
            val marker = fenceMarker(lines[i]) ?: continue
            if (fence == null) fence = marker else if (closes(fence, marker, lines[i])) fence = null
        }
        return fence
    }

    // A line's fence marker, ``` or ~~~ and as many more as it has; null where it has none.
    private fun fenceMarker(line: String): String? {
        val trimmed = line.trimStart()
        return when {
            trimmed.startsWith("```") -> "`".repeat(trimmed.takeWhile { it == '`' }.length)
            trimmed.startsWith("~~~") -> "~".repeat(trimmed.takeWhile { it == '~' }.length)
            else -> null
        }
    }

    private fun closes(fence: String, marker: String, line: String): Boolean =
        marker[0] == fence[0] && marker.length >= fence.length && line.trimStart().drop(marker.length).isBlank()

    /**
     * The comments and strings of lines [from] to [to] of [editor]'s text, as the highlighter has read them, as offsets
     * of [text], the text of those lines.
     */
    fun commentsAndStrings(editor: CodeEditor, from: Int, to: Int, text: String): List<IntRange> =
        prose(text, rawCommentsAndStrings(editor, from, to))

    /** Raw comment and string spans of lines [from] to [to] from already-read lexer tokens, as offsets from line [from]. */
    internal fun rawCommentsAndStrings(editor: CodeEditor, from: Int, to: Int): List<IntRange> {
        val ranges = ArrayList<IntRange>()
        val buffer = editor.buffer
        var start = 0
        for (line in from..to) {
            val tokens = editor.highlighter.lexedTokens(line)
            var i = 0
            while (i + 2 < tokens.size) {
                if (CodeSpans.quiet(editor, tokens[i + 2])) ranges += (start + tokens[i]) until (start + tokens[i + 1])
                i += 3
            }
            start += buffer.lineLength(line) + 1
        }
        return ranges
    }

    /**
     * The prose of comments' and strings' [ranges] of [text]: code in backticks (`` `typeof` ``) left out, as Markdown
     * leaves it, and a string that is one name (`"upperarm"`, `"hivel"`, `"dwmapi.dll"`: no space, not a capitalised word
     * as a label is) left out whole, as it is a key, a file or a setting and not a sentence.
     */
    fun prose(text: CharSequence, ranges: List<IntRange>): List<IntRange> {
        val out = ArrayList<IntRange>(ranges.size)
        for (range in ranges) {
            if (range.isEmpty()) continue
            var bStart = range.first
            var bEnd = range.last
            while (bStart <= bEnd && text[bStart].isWhitespace()) bStart++
            while (bEnd >= bStart && text[bEnd].isWhitespace()) bEnd--
            if (bEnd - bStart + 1 >= 2 && text[bStart] == '"' && text[bEnd] == '"') {
                bStart++
                bEnd--
            }
            if (bEnd - bStart + 1 >= 2 && text[bStart] == '\'' && text[bEnd] == '\'') {
                bStart++
                bEnd--
            }
            if (bStart <= bEnd) {
                var hasWs = false
                var allLowerRest = true
                for (i in bStart..bEnd) {
                    val c = text[i]
                    if (c.isWhitespace()) { hasWs = true; break }
                    if (i > bStart && !c.isLowerCase()) allLowerRest = false
                }
                if (!hasWs && !(text[bStart].isUpperCase() && allLowerRest)) continue
            }
            var at = range.first
            var i = range.first
            while (i <= range.last) {
                if (text[i] == '`') {
                    var close = i + 1
                    while (close <= range.last && text[close] != '`') close++
                    if (close > range.last) break
                    if (i > at) out += at until i
                    at = close + 1
                    i = close + 1
                } else {
                    i++
                }
            }
            if (at <= range.last) out += at..range.last
        }
        return out
    }

    private fun complement(skipped: List<IntRange>, length: Int): List<IntRange> {
        val out = ArrayList<IntRange>()
        var at = 0
        for (range in skipped.sortedBy { it.first }) {
            if (range.first > at) out += at until range.first
            at = maxOf(at, range.last + 1)
        }
        if (at < length) out += at until length
        return out
    }
}

/** What the highlighter's spans say of code. */
internal object CodeSpans {
    /** Whether span [id] is a comment's or a string's. */
    fun quiet(editor: CodeEditor, id: Int): Boolean {
        (editor.highlighter.lexer as? StyledLexer)?.let { return it.quiet(id) }
        var key: HighlightKey? = HighlightKey.byId(id)
        while (key != null) {
            if (key === DefaultKeys.STRING || key === DefaultKeys.LINE_COMMENT || key === DefaultKeys.BLOCK_COMMENT || key === DefaultKeys.DOC_COMMENT) return true
            key = key.fallback
        }
        return false
    }
}
