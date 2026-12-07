package ditto.ide.code

import ditto.ide.code.languages.MarkdownLanguage

/**
 * Where a text is read for spelling: in Markdown its prose (not fenced code, code spans, link addresses, HTML tags or
 * autolinks), in other languages the comments and strings the highlighter has read (code itself is not prose).
 */
object SpellRegions {
    /** The ranges of [editor]'s text to check, as offsets of it, in order. */
    fun of(editor: CodeEditor): List<IntRange> =
        if (editor.language === MarkdownLanguage) markdown(editor.text) else commentsAndStrings(editor)

    /** The prose of Markdown [text]: it all, but what is not for reading. */
    fun markdown(text: String): List<IntRange> {
        val skipped = ArrayList<IntRange>()
        // Fenced blocks, as ``` or ~~~ lines open and close them.
        var at = 0
        var fence: String? = null
        var fenceFrom = 0
        while (at <= text.length) {
            val end = text.indexOf('\n', at).let { if (it < 0) text.length else it }
            val line = text.substring(at, end)
            val trimmed = line.trimStart()
            val marker = when {
                trimmed.startsWith("```") -> "`".repeat(trimmed.takeWhile { it == '`' }.length)
                trimmed.startsWith("~~~") -> "~".repeat(trimmed.takeWhile { it == '~' }.length)
                else -> null
            }
            if (fence == null && marker != null) {
                fence = marker
                fenceFrom = at
            } else if (fence != null && marker != null && marker[0] == fence[0] && marker.length >= fence.length && trimmed.drop(marker.length).isBlank()) {
                skipped += fenceFrom until end
                fence = null
            }
            at = end + 1
        }
        if (fence != null) skipped += fenceFrom until text.length
        // Inline: code spans, link and image addresses, HTML tags, autolinks, bare links.
        for (pattern in INLINE) for (match in pattern.findAll(text)) {
            val group = if (match.groups.size > 1 && match.groups[1] != null) match.groups[1]!!.range else match.range
            skipped += group
        }
        return complement(skipped, text.length)
    }

    private val INLINE = listOf(
        Regex("`+[^`\\n]*`+"),
        Regex("\\]\\(([^)\\n]*)\\)"),
        Regex("\\]\\[[^\\]\\n]*\\]"),
        Regex("^\\s{0,3}\\[[^\\]\\n]+]:.*$", RegexOption.MULTILINE),
        Regex("</?[A-Za-z][^>\\n]*>"),
        Regex("<[A-Za-z][A-Za-z0-9+.-]*:[^>\\s]*>"),
        Regex("(?:https?|ftp)://\\S+"),
    )

    private fun commentsAndStrings(editor: CodeEditor): List<IntRange> {
        val ranges = ArrayList<IntRange>()
        val buffer = editor.buffer
        for (line in 0 until buffer.lineCount) {
            val tokens = editor.highlighter.tokens(line, budgetNanos = 0)
            val start = buffer.offsetOf(Place(line, 0))
            var i = 0
            while (i + 2 < tokens.size) {
                if (CodeSpans.quiet(editor, tokens[i + 2])) ranges += (start + tokens[i]) until (start + tokens[i + 1])
                i += 3
            }
        }
        return prose(editor.text, ranges)
    }

    /**
     * The prose of comments' and strings' [ranges] of [text]: code in backticks (`` `typeof` ``) left out, as Markdown
     * leaves it, and a string that is one name (`"upperarm"`, `"hivel"`, `"dwmapi.dll"`: no space, not a capitalised word
     * as a label is) left out whole, as it is a key, a file or a setting and not a sentence.
     */
    fun prose(text: CharSequence, ranges: List<IntRange>): List<IntRange> {
        val out = ArrayList<IntRange>(ranges.size)
        for (range in ranges) {
            val inner = text.subSequence(range.first, range.last + 1).toString()
            val bare = inner.trim().removeSurrounding("\"").removeSurrounding("'")
            if (bare.isNotEmpty() && bare.none { it.isWhitespace() } && !(bare[0].isUpperCase() && bare.drop(1).all { it.isLowerCase() })) continue
            var at = range.first
            var tick = inner.indexOf('`')
            while (tick >= 0) {
                val close = inner.indexOf('`', tick + 1)
                if (close < 0) break
                if (range.first + tick > at) out += at until range.first + tick
                at = range.first + close + 1
                tick = inner.indexOf('`', close + 1)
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
