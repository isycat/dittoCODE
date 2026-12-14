package ditto.ide.markdown

import ditto.ide.code.Place
import ditto.ide.code.TextBuffer

/**
 * Enter at the end of a line that opens a code fence (three or more backticks or tildes, then an info string) with no
 * closing fence after it adds the closing fence, the caret on the empty line between, as VS Code, Typora and Obsidian do.
 */
object MarkdownFences {
    private val FENCE = Regex("""^( {0,3})(`{3,}|~{3,})(.*)$""")

    /** The text to insert at [caret] for Enter, and the caret's offset in it, or null where Enter is a plain newline. */
    fun closing(buffer: TextBuffer, caret: Place): Pair<String, Int>? {
        val text = buffer.line(caret.line)
        if (text.substring(caret.column).isNotBlank()) return null
        val opening = fence(text.trimEnd()) ?: return null
        if (opening.third.contains(opening.second[0]) && opening.second[0] == '`') return null
        // A fence already open at this line makes this one its closer.
        var open: Pair<Char, Int>? = null
        for (line in 0 until caret.line) open = step(open, buffer.line(line))
        if (open != null) return null
        val char = opening.second[0]
        val length = opening.second.length
        for (line in caret.line + 1 until buffer.lineCount) {
            val closer = fence(buffer.line(line).trimEnd())
            if (closer != null && closer.second[0] == char && closer.second.length >= length && closer.third.isBlank()) return null
        }
        val indent = opening.first
        val tail = "\n$indent\n$indent${opening.second}"
        return tail to 1 + indent.length
    }

    /** Whether [line] is inside a fenced code block (a fence's own lines count as inside). */
    fun inside(buffer: TextBuffer, line: Int): Boolean {
        var open: Pair<Char, Int>? = null
        for (i in 0 until line) open = step(open, buffer.line(i))
        return open != null || step(open, buffer.line(line)) != null
    }

    private fun fence(line: String): Triple<String, String, String>? =
        FENCE.matchEntire(line)?.let { Triple(it.groupValues[1], it.groupValues[2], it.groupValues[3]) }

    /** The fence open after [line], given the one open before it. */
    private fun step(open: Pair<Char, Int>?, line: String): Pair<Char, Int>? {
        val f = fence(line.trimEnd()) ?: return open
        val char = f.second[0]
        if (open == null) return if (char == '`' && f.third.contains('`')) null else char to f.second.length
        return if (char == open.first && f.second.length >= open.second && f.third.isBlank()) null else open
    }
}
