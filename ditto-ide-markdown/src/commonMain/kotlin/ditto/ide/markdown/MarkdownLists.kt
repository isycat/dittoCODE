package ditto.ide.markdown

import ditto.ide.code.CodeEditor
import ditto.ide.code.EditKind
import ditto.ide.code.Place
import ditto.ide.code.Selection
import ditto.ide.code.TextBuffer

import toolkit.text.loc

/**
 * Tab and Shift+Tab on Markdown list items: the item (with the lines under it) moves one level, under the item above or
 * back out beside its parent, and an ordered item takes the number that level is up to.
 */
object MarkdownLists {
    private val ITEM = Regex("""^( *)([-*+]|(\d{1,9})([.)])) +""")

    private class Item(val indent: Int, val width: Int, val number: Long?, val delimiter: String?)

    private fun item(text: String): Item? = ITEM.find(text)?.let {
        Item(it.groupValues[1].length, it.value.length - it.groupValues[1].length, it.groupValues[3].toLongOrNull(), it.groups[4]?.value)
    }

    private fun indentOf(text: String) = text.takeWhile { it == ' ' }.length

    /** Whether a non-item line starts a CommonMark block that ends a list even without a preceding blank line. */
    private fun interruptsList(text: String): Boolean {
        val trimmed = text.trimStart(' ')
        return trimmed.startsWith('#') || trimmed.startsWith('>') || trimmed.startsWith("```") || trimmed.startsWith("~~~")
    }

    /**
     * The new text of each line to change when [lines] (first..last) are Tabbed (or Shift+Tabbed, with [outdent]), or
     * null where no selected line is a list item that can move, so Tab keeps its own meaning.
     */
    fun shift(buffer: TextBuffer, lines: IntRange, outdent: Boolean): Map<Int, String>? {
        val edits = HashMap<Int, String>()
        var line = lines.first
        while (line <= lines.last) {
            val text = buffer.line(line)
            val self = item(text)
            if (self == null || text.startsWith('\t')) { line++; continue }
            val last = childrenEnd(buffer, line, self.indent)
            val moved = move(buffer, line, self, outdent)
            if (moved != null) {
                val (delta, head) = moved
                edits[line] = head
                for (child in line + 1..last) {
                    val old = buffer.line(child)
                    if (old.isBlank()) continue
                    edits[child] = if (delta >= 0) " ".repeat(delta) + old else old.substring(minOf(-delta, indentOf(old)))
                }
            }
            line = last + 1
        }
        return edits.ifEmpty { null }
    }

    /** The last line of the item at [line]: the lines after it indented more than it, blank ones only before such. */
    private fun childrenEnd(buffer: TextBuffer, line: Int, indent: Int): Int {
        var last = line
        var next = line + 1
        while (next < buffer.lineCount) {
            val text = buffer.line(next)
            if (text.isBlank()) { next++; continue }
            if (indentOf(text) <= indent) break
            last = next
            next++
        }
        return last
    }

    /** How far the item at [line] moves and its new first line, or null where it cannot. */
    private fun move(buffer: TextBuffer, line: Int, self: Item, outdent: Boolean): Pair<Int, String>? {
        val text = buffer.line(line)
        if (outdent) {
            if (self.indent == 0) return null
            var parent: Item? = null
            var above = line - 1
            while (above >= 0) {
                val t = buffer.line(above)
                if (t.isNotBlank() && indentOf(t) < self.indent) { parent = item(t); break }
                above--
            }
            val to = parent?.indent ?: 0
            return (to - self.indent) to renumber(text.substring(self.indent - to), self, parent?.number?.let { it + 1 } ?: self.number?.let { 1L })
        }
        // Tab: needs the item above, at its own level, to go under.
        var sibling: Item? = null
        var above = line - 1
        while (above >= 0) {
            val t = buffer.line(above)
            if (t.isNotBlank()) {
                val i = indentOf(t)
                if (i < self.indent) return null
                if (i == self.indent) { sibling = item(t) ?: return null; break }
            }
            above--
        }
        sibling ?: return null
        val to = self.indent + sibling.width
        var number = 1L
        for (between in above + 1 until line) {
            val i = item(buffer.line(between)) ?: continue
            if (i.indent == to && i.number != null) number = i.number + 1
        }
        return sibling.width to renumber(" ".repeat(sibling.width) + text, self, number.takeIf { self.number != null })
    }

    private fun renumber(text: String, self: Item, number: Long?): String {
        if (self.number == null || number == null) return text
        val start = indentOf(text)
        return text.substring(0, start) + number + self.delimiter + text.substring(start + self.number.toString().length + 1)
    }

    private class Number(val line: Int, val column: Int, val length: Int, val value: Long)

    /**
     * Renumbers the ordered list the item at or above [line] is in, so it reads one, two, three on without gaps from its
     * first number (a list numbered all alike is left as it is), as one more step of the edit in hand. Selections keep
     * their place in the text.
     */
    fun renumber(editor: CodeEditor, line: Int): Boolean {
        val buffer = editor.buffer
        var start = line.coerceIn(0, buffer.lineCount - 1)
        while (start >= 0 && item(buffer.line(start))?.number == null) {
            if (start == 0 || line - start >= 2) return false
            start--
        }
        if (start < 0) return false
        val anchor = item(buffer.line(start))!!
        val indent = anchor.indent
        val delimiter = anchor.delimiter
        // The run's first item: up while the lines above are items or lines in them at this level.
        var first = start
        var above = start - 1
        while (above >= 0) {
            val text = buffer.line(above)
            val i = item(text)
            when {
                text.isBlank() -> {}
                i != null && i.indent == indent && i.number != null && i.delimiter == delimiter -> first = above
                i != null && i.indent <= indent -> break
                i == null && indentOf(text) <= indent -> break
            }
            above--
        }
        val numbers = ArrayList<Number>()
        var next = first
        while (next < buffer.lineCount) {
            val text = buffer.line(next)
            val i = item(text)
            if (i != null && i.indent == indent) {
                if (i.number == null || i.delimiter != delimiter) break
                numbers += Number(next, indent, i.number.toString().length, i.number)
            } else if (i != null && i.indent < indent) break
            else if (i == null && text.isNotBlank() && indentOf(text) <= indent && ((next > 0 && buffer.line(next - 1).isBlank()) || interruptsList(text))) break
            next++
        }
        if (numbers.size < 2 || numbers[0].value == numbers[1].value) return false
        val replacements = ArrayList<CodeEditor.Replacement>()
        val shifts = HashMap<Int, Pair<Int, Int>>()
        for ((index, n) in numbers.withIndex()) {
            val wanted = (numbers[0].value + index).toString()
            if (wanted == n.value.toString()) continue
            replacements += CodeEditor.Replacement(Place(n.line, n.column), Place(n.line, n.column + n.length), wanted)
            shifts[n.line] = n.column + n.length to wanted.length - n.length
        }
        if (replacements.isEmpty()) return false
        fun moved(place: Place): Place {
            val (at, delta) = shifts[place.line] ?: return place
            return if (place.column < at) place else Place(place.line, (place.column + delta).coerceAtLeast(0))
        }
        return editor.change(EditKind.OTHER, replacements, editor.selections.map { Selection(moved(it.anchor), moved(it.caret)) })
    }

    private val LINE_ITEM = Regex("""^( *)(?:([-*+])|(\d{1,9})([.)]))( +)(\[[ xX]\] )?""")
    private val QUOTE = Regex("""^ {0,3}(?:> ?)+""")

    /**
     * Enter at the caret in a Markdown list item or quote, as Live does it: after an item's marker, the next marker
     * (number + 1, an empty box for a task) opens a new item at the caret; on an empty item the marker goes and the list
     * ends; in a quote the `>` goes on (on the next line after an alert's marker), and on an empty quote line it ends.
     * False where Enter is a plain newline.
     */
    fun enter(editor: CodeEditor): Boolean {
        val buffer = editor.buffer
        val caret = editor.primary.caret
        if (editor.selections.size != 1 || !editor.primary.empty || MarkdownFences.inside(buffer, caret.line)) return false
        val text = buffer.line(caret.line)
        val end = Place(caret.line, text.length)
        val start = Place(caret.line, 0)
        val marker = LINE_ITEM.find(text)
        if (marker != null) {
            if (caret.column < marker.value.length) return false
            val (indent, bullet, number, delimiter, spaces, box) = marker.destructured
            if (text.substring(marker.value.length).isBlank()) {
                return editor.grouped(EditKind.NEW_LINE.title.loc) {
                    val made = editor.change(EditKind.NEW_LINE, listOf(CodeEditor.Replacement(start, end, "")), listOf(Selection(start)))
                    if (made) renumber(editor, caret.line - 1)
                    made
                }
            }
            val next = indent + (if (bullet.isNotEmpty()) bullet else (number.toLong() + 1).toString() + delimiter) + spaces + (if (box.isNotEmpty()) "[ ] " else "")
            return editor.grouped(EditKind.NEW_LINE.title.loc) {
                val made = editor.replaceEach(EditKind.NEW_LINE) { CodeEditor.Replacement(it.start, it.end, "\n$next") }
                if (made) renumber(editor, editor.primary.caret.line)
                made
            }
        }
        val quote = QUOTE.find(text) ?: return false
        if (caret.column < quote.value.length) return false
        if (text.substring(quote.value.length).isBlank()) return editor.change(EditKind.NEW_LINE, listOf(CodeEditor.Replacement(start, end, "")), listOf(Selection(start)))
        val prefix = quote.value.let { if (it.endsWith(' ')) it else "$it " }
        // An alert's text begins on the line after its marker.
        if (AlertKind.of(text.substring(quote.value.length)) != null) return editor.replaceEach(EditKind.NEW_LINE) { CodeEditor.Replacement(it.start, it.end, "\n" + prefix) }
        return editor.replaceEach(EditKind.NEW_LINE) { CodeEditor.Replacement(it.start, it.end, "\n" + prefix.trimEnd() + "\n" + prefix) }
    }
}
