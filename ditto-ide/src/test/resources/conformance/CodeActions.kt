package dittocode.ide.code

import dittocode.ide.code.CodeEditor.Replacement

/**
 * What a code editor's keys and commands do to its text and selections, each for every selection at once, as code
 * editors do with several carets. Typing pairs brackets and quotes and types over the closing one; Enter keeps the
 * line's indent and steps in after an opening bracket; Backspace in a line's indent steps back to the stop before.
 */
object CodeActions {
    const val TAB_SIZE = 4

    /** Types [text] in place of each selection, as keys do; an opening bracket pairs, or wraps what is selected. */
    fun type(editor: CodeEditor, text: String): Boolean {
        if (text.isEmpty()) return false
        val language = editor.language
        val buffer = editor.buffer
        val single = text.singleOrNull()
        val pairs = language.brackets
        // Typing the closing bracket or quote that stands just after every caret steps over it.
        if (single != null && (closes(pairs, single) || single in language.quotes) && editor.selections.all { it.empty && charAt(buffer, it.caret) == single && !(single in language.quotes && insideWord(buffer, it.caret)) }) {
            editor.select(editor.selections.map { Selection(Place(it.caret.line, it.caret.column + 1)) }, keepRun = true)
            return true
        }
        return editor.replaceEach(EditKind.TYPING) { selection ->
            val opening = single?.let { opens(pairs, it) }
            when {
                opening != null && !selection.empty -> {
                    val inner = editor.selected(selection)
                    Replacement(selection.start, selection.end, single + inner + opening, caretAt = 1 + inner.length, selectFrom = 1)
                }
                opening != null && closesNicely(buffer, selection.caret, pairs) -> Replacement(selection.start, selection.end, "$single$opening", caretAt = 1)
                single != null && single in language.quotes && selection.empty && quotePairs(editor, selection.caret, single) ->
                    Replacement(selection.start, selection.end, "$single$single", caretAt = 1)
                else -> Replacement(selection.start, selection.end, text)
            }
        }
    }

    /**
     * Enter: a new line indented as the one it breaks, one indent further after an opening bracket; between a pair, the
     * closing one goes down onto a line of its own, the caret on the indented line between.
     */
    fun newLine(editor: CodeEditor): Boolean {
        val buffer = editor.buffer
        val language = editor.language
        return editor.replaceEach(EditKind.NEW_LINE) { selection ->
            val start = selection.start
            val line = buffer.line(start.line)
            val indent = line.takeWhile { it == ' ' || it == '\t' }.let { if (it.length > start.column) it.substring(0, start.column) else it }
            val before = line.substring(0, start.column)
            val endLine = buffer.line(selection.end.line)
            val after = endLine.substring(selection.end.column)
            // What follows the caret on its line keeps no spaces in front of it on its new line.
            val skip = after.length - after.trimStart(' ', '\t').length
            val to = Place(selection.end.line, selection.end.column + skip)
            val rest = after.trimStart(' ', '\t')
            if (!language.indentsAfter(before)) return@replaceEach Replacement(start, to, "\n$indent")
            val inner = "\n$indent${language.indent}"
            val closer = before.trimEnd().lastOrNull()?.let { opens(language.brackets, it) }
            if (closer != null && rest.firstOrNull() == closer) Replacement(start, to, "$inner\n$indent", caretAt = inner.length)
            else Replacement(start, to, inner)
        }
    }

    /**
     * Backspace: what is selected, or the character before the caret; with [word], back to the start of the word before.
     * In a line's indent it steps back to the indent stop before; between a bracket pair just typed, both go.
     */
    fun backspace(editor: CodeEditor, word: Boolean): Boolean {
        val buffer = editor.buffer
        val language = editor.language
        return editor.replaceEach(EditKind.DELETE) { selection ->
            if (!selection.empty) return@replaceEach Replacement(selection.start, selection.end, "")
            val caret = selection.caret
            if (caret == Place.START) return@replaceEach null
            if (caret.column == 0) return@replaceEach Replacement(Place(caret.line - 1, buffer.lineLength(caret.line - 1)), caret, "")
            val line = buffer.line(caret.line)
            if (word) return@replaceEach Replacement(wordLeft(buffer, caret), caret, "")
            val before = line.substring(0, caret.column)
            if (before.isNotEmpty() && before.all { it == ' ' }) {
                val stop = (caret.column - 1) / TAB_SIZE * TAB_SIZE
                return@replaceEach Replacement(Place(caret.line, stop), caret, "")
            }
            val previous = line[caret.column - 1]
            val next = line.getOrNull(caret.column)
            val pairedWith = opens(language.brackets, previous) ?: previous.takeIf { it in language.quotes }
            if (pairedWith != null && next == pairedWith) return@replaceEach Replacement(Place(caret.line, caret.column - 1), Place(caret.line, caret.column + 1), "")
            val width = if (caret.column >= 2 && Character.isSurrogatePair(line[caret.column - 2], previous)) 2 else 1
            Replacement(Place(caret.line, caret.column - width), caret, "")
        }
    }

    /** Delete: what is selected, or the character after the caret; with [word], on to the end of the word after. */
    fun delete(editor: CodeEditor, word: Boolean): Boolean {
        val buffer = editor.buffer
        return editor.replaceEach(EditKind.DELETE) { selection ->
            if (!selection.empty) return@replaceEach Replacement(selection.start, selection.end, "")
            val caret = selection.caret
            val length = buffer.lineLength(caret.line)
            when {
                caret.column >= length && caret.line >= buffer.lineCount - 1 -> null
                caret.column >= length -> Replacement(caret, Place(caret.line + 1, 0), "")
                word -> Replacement(caret, wordRight(buffer, caret), "")
                else -> {
                    val line = buffer.line(caret.line)
                    val width = if (caret.column + 1 < length && Character.isSurrogatePair(line[caret.column], line[caret.column + 1])) 2 else 1
                    Replacement(caret, Place(caret.line, caret.column + width), "")
                }
            }
        }
    }

    /** Tab: the caret steps on to the next indent stop; a selection over lines indents each line it touches. */
    fun indent(editor: CodeEditor): Boolean {
        val selections = editor.selections
        if (selections.all { it.start.line == it.end.line }) {
            return editor.replaceEach(EditKind.TYPING) { selection ->
                val column = visualColumn(editor.buffer.line(selection.start.line), selection.start.column)
                Replacement(selection.start, selection.end, " ".repeat(TAB_SIZE - column % TAB_SIZE))
            }
        }
        return eachLine(editor, EditKind.INDENT) { line -> if (line.isBlank()) line else editor.language.indent + line }
    }

    /** Shift+Tab: each line a selection touches, or a caret's, steps back one indent where it has one. */
    fun outdent(editor: CodeEditor): Boolean = eachLine(editor, EditKind.OUTDENT) { line ->
        when {
            line.startsWith('\t') -> line.substring(1)
            else -> line.substring(minOf(line.takeWhile { it == ' ' }.length, TAB_SIZE))
        }
    }

    /**
     * Ctrl+/: comments out the lines the selections touch, at the shallowest indent among them; when every one of them
     * is a comment already, uncomments them. Blank lines are left be. A language with block comments only wraps them.
     */
    fun toggleComment(editor: CodeEditor): Boolean {
        val marker = editor.language.lineComment ?: return toggleBlockComment(editor)
        val lines = touchedLines(editor).map { editor.buffer.line(it) }.filter { it.isNotBlank() }
        if (lines.isEmpty()) return false
        val commented = lines.all { it.trimStart().startsWith(marker) }
        val column = lines.minOf { line -> line.takeWhile { it == ' ' || it == '\t' }.length }
        return eachLine(editor, if (commented) EditKind.UNCOMMENT else EditKind.COMMENT) { line ->
            when {
                line.isBlank() -> line
                commented -> {
                    val at = line.indexOf(marker)
                    line.substring(0, at) + line.substring(at + marker.length + if (line.startsWith("$marker ", at)) 1 else 0)
                }
                else -> line.substring(0, column) + "$marker " + line.substring(column)
            }
        }
    }

    /** Ctrl+Shift+/: wraps each selection in a block comment, or takes the one around it away. */
    fun toggleBlockComment(editor: CodeEditor): Boolean {
        val (open, close) = editor.language.blockComment ?: return false
        return editor.replaceEach(EditKind.COMMENT) { selection ->
            val text = editor.selected(selection)
            if (text.startsWith(open) && text.endsWith(close) && text.length >= open.length + close.length) {
                val inner = text.substring(open.length, text.length - close.length)
                Replacement(selection.start, selection.end, inner, caretAt = inner.length, selectFrom = 0)
            } else {
                Replacement(selection.start, selection.end, "$open$text$close", caretAt = open.length + text.length, selectFrom = open.length)
            }
        }
    }

    /** Ctrl+D: the lines each selection touches, or the caret's, again below them, the selection going with the copy. */
    fun duplicateLines(editor: CodeEditor): Boolean {
        val buffer = editor.buffer
        return editor.replaceEach(EditKind.DUPLICATE) { selection ->
            if (!selection.empty && selection.start.line == selection.end.line) {
                val text = editor.selected(selection)
                return@replaceEach Replacement(selection.end, selection.end, text, caretAt = text.length, selectFrom = 0)
            }
            val (first, last) = lines(selection)
            val block = buffer.text(Place(first, 0), Place(last, buffer.lineLength(last)))
            val end = Place(last, buffer.lineLength(last))
            val anchorAt = 1 + offsetIn(buffer, Place(first, 0), selection.anchor)
            val caretAt = 1 + offsetIn(buffer, Place(first, 0), selection.caret)
            Replacement(end, end, "\n$block", caretAt = caretAt, selectFrom = anchorAt)
        }
    }

    /** The lines each selection touches go, the caret staying in its column on the line that comes up. */
    fun deleteLines(editor: CodeEditor): Boolean {
        val buffer = editor.buffer
        return editor.replaceEach(EditKind.DELETE_LINES) { selection ->
            val (first, last) = lines(selection)
            when {
                last < buffer.lineCount - 1 -> Replacement(Place(first, 0), Place(last + 1, 0), "")
                first > 0 -> Replacement(Place(first - 1, buffer.lineLength(first - 1)), Place(last, buffer.lineLength(last)), "")
                else -> Replacement(Place(0, 0), Place(last, buffer.lineLength(last)), "")
            }
        }
    }

    /** Alt+Up and Alt+Down: the lines the selections touch move one line up or down, as a block, the selections with them. */
    fun moveLines(editor: CodeEditor, down: Boolean): Boolean {
        val buffer = editor.buffer
        val blocks = editor.selections.map { lines(it) }
        if (down && blocks.any { it.second >= buffer.lineCount - 1 } || !down && blocks.any { it.first == 0 }) return false
        val before = editor.selections
        val moved = editor.replaceEach(EditKind.MOVE_LINES) { selection ->
            val (first, last) = lines(selection)
            val block = buffer.text(Place(first, 0), Place(last, buffer.lineLength(last)))
            if (down) {
                val next = buffer.line(last + 1)
                Replacement(Place(first, 0), Place(last + 1, next.length), "$next\n$block", caretAt = next.length + 1 + offsetIn(buffer, Place(first, 0), selection.caret), selectFrom = next.length + 1 + offsetIn(buffer, Place(first, 0), selection.anchor))
            } else {
                val previous = buffer.line(first - 1)
                Replacement(Place(first - 1, 0), Place(last, buffer.lineLength(last)), "$block\n$previous", caretAt = offsetIn(buffer, Place(first, 0), selection.caret), selectFrom = offsetIn(buffer, Place(first, 0), selection.anchor))
            }
        }
        return moved || before != editor.selections
    }

    /** Ctrl+C: what each selection holds, or with nothing selected the caret's whole line, onto the clipboard. */
    fun copy(editor: CodeEditor) {
        editor.clipboard.text = clipboardText(editor)
    }

    /** Ctrl+X: as [copy], then what was copied goes. */
    fun cut(editor: CodeEditor): Boolean {
        copy(editor)
        val buffer = editor.buffer
        return editor.replaceEach(EditKind.CUT) { selection ->
            if (!selection.empty) return@replaceEach Replacement(selection.start, selection.end, "")
            val line = selection.caret.line
            if (line < buffer.lineCount - 1) Replacement(Place(line, 0), Place(line + 1, 0), "")
            else if (line > 0) Replacement(Place(line - 1, buffer.lineLength(line - 1)), Place(line, buffer.lineLength(line)), "")
            else Replacement(Place(0, 0), Place(0, buffer.lineLength(0)), "")
        }
    }

    /**
     * Ctrl+V: the clipboard's text in place of each selection; with as many carets as the text has lines, one line at each;
     * a whole line copied with nothing selected goes in above the caret's line.
     */
    fun paste(editor: CodeEditor): Boolean {
        val text = editor.clipboard.text?.replace("\r\n", "\n")?.replace('\r', '\n') ?: return false
        val selections = editor.selections
        val parts = text.removeSuffix("\n").split('\n')
        val spread = selections.size > 1 && parts.size == selections.size
        val wholeLine = text.endsWith('\n') && lastCopyWasLines && text == lastCopied
        return editor.replaceEach(EditKind.PASTE) { selection ->
            val index = selections.indexOf(selection)
            val piece = if (spread) parts[index] else text
            if (wholeLine && selection.empty && !spread) {
                // The line's text up to the caret is taken and put back after what goes in, so the caret stays on it.
                val start = Place(selection.caret.line, 0)
                Replacement(start, selection.caret, piece + editor.buffer.line(start.line).substring(0, selection.caret.column))
            } else {
                Replacement(selection.start, selection.end, piece)
            }
        }
    }

    // Whether the last copy was of whole lines, with nothing selected, so pasting it goes in above the caret's line.
    private var lastCopyWasLines = false
    private var lastCopied: String? = null

    private fun clipboardText(editor: CodeEditor): String {
        val buffer = editor.buffer
        val selections = editor.selections
        lastCopyWasLines = selections.all { it.empty }
        val text = if (lastCopyWasLines) {
            selections.map { it.caret.line }.distinct().joinToString("") { buffer.line(it) + "\n" }
        } else {
            selections.filter { !it.empty }.joinToString("\n") { editor.selected(it) }
        }
        lastCopied = text
        return text
    }

    // Moving the caret.

    /** Left or right one character, or one word with [word]; a selection collapses to its side unless [extend]. */
    fun moveHorizontal(editor: CodeEditor, right: Boolean, word: Boolean, extend: Boolean) {
        val buffer = editor.buffer
        editor.select(editor.selections.map { selection ->
            if (!extend && !selection.empty && !word) return@map Selection(if (right) selection.end else selection.start)
            val caret = selection.caret
            val to = when {
                word && right -> wordRight(buffer, caret)
                word -> wordLeft(buffer, caret)
                right -> stepRight(buffer, caret)
                else -> stepLeft(buffer, caret)
            }
            if (extend) Selection(selection.anchor, to) else Selection(to)
        }, editor.primaryIndex)
    }

    /** Up or down [lines] lines, keeping to the column the caret was at as it began moving up and down. */
    fun moveVertical(editor: CodeEditor, lines: Int, extend: Boolean) {
        val buffer = editor.buffer
        editor.select(editor.selections.map { selection ->
            val caret = if (!extend && !selection.empty) (if (lines < 0) selection.start else selection.end) else selection.caret
            val goal = if (selection.goal >= 0) selection.goal else visualColumn(buffer.line(caret.line), caret.column)
            val target = caret.line + lines
            val to = when {
                target < 0 -> Place.START
                target >= buffer.lineCount -> buffer.end
                else -> Place(target, columnAt(buffer.line(target), goal))
            }
            if (extend) Selection(selection.anchor, to, goal) else Selection(to, to, goal)
        }, editor.primaryIndex)
    }

    /** Home: to the first character of the line's code, or from there to the line's start. */
    fun home(editor: CodeEditor, extend: Boolean) {
        val buffer = editor.buffer
        editor.select(editor.selections.map { selection ->
            val caret = selection.caret
            val line = buffer.line(caret.line)
            val code = line.takeWhile { it == ' ' || it == '\t' }.length
            val to = Place(caret.line, if (caret.column == code) 0 else code)
            if (extend) Selection(selection.anchor, to) else Selection(to)
        }, editor.primaryIndex)
    }

    /** End: to the end of the line. */
    fun end(editor: CodeEditor, extend: Boolean) {
        val buffer = editor.buffer
        editor.select(editor.selections.map { selection ->
            val to = Place(selection.caret.line, buffer.lineLength(selection.caret.line))
            if (extend) Selection(selection.anchor, to) else Selection(to)
        }, editor.primaryIndex)
    }

    /** Ctrl+Home and Ctrl+End: to the text's start or end, the selections becoming one. */
    fun documentEdge(editor: CodeEditor, end: Boolean, extend: Boolean) {
        val to = if (end) editor.buffer.end else Place.START
        editor.select(listOf(if (extend) Selection(editor.primary.anchor, to) else Selection(to)))
    }

    fun selectAll(editor: CodeEditor) = editor.select(listOf(Selection(Place.START, editor.buffer.end)))

    /** The word at [place], or the run of spaces or of punctuation there, as a double-click selects. */
    fun wordAt(buffer: TextBuffer, place: Place): Pair<Place, Place> {
        val line = buffer.line(place.line)
        if (line.isEmpty()) return place to place
        val at = place.column.coerceIn(0, line.length)
        val probe = if (at < line.length && (at == 0 || classOf(line[at]) != CharClass.SPACE || classOf(line[at - 1]) == CharClass.SPACE)) at else at - 1
        val kind = classOf(line[probe.coerceIn(0, line.lastIndex)])
        var start = probe.coerceIn(0, line.lastIndex)
        var end = start
        while (start > 0 && classOf(line[start - 1]) == kind) start--
        while (end < line.length && classOf(line[end]) == kind) end++
        return Place(place.line, start) to Place(place.line, end)
    }

    /** Adds a caret on the line above or below each, at the same column, as Ctrl+Alt+Up and Down do. */
    fun addCaretVertically(editor: CodeEditor, down: Boolean) {
        val buffer = editor.buffer
        val primary = editor.primary
        val goal = if (primary.goal >= 0) primary.goal else visualColumn(buffer.line(primary.caret.line), primary.caret.column)
        val edge = if (down) editor.selections.maxBy { it.caret.line } else editor.selections.minBy { it.caret.line }
        val line = edge.caret.line + if (down) 1 else -1
        if (line !in 0 until buffer.lineCount) return
        val added = Selection(Place(line, columnAt(buffer.line(line), goal)), Place(line, columnAt(buffer.line(line), goal)), goal)
        val all = editor.selections + added
        editor.select(all, all.lastIndex)
    }

    /**
     * Selects the next place the primary selection's text stands, adding a selection there (Alt+J); with nothing
     * selected, first selects the word at the caret.
     */
    fun selectNextOccurrence(editor: CodeEditor) {
        val buffer = editor.buffer
        val primary = editor.primary
        if (primary.empty) {
            val (start, end) = wordAt(buffer, primary.caret)
            if (start == end) return
            editor.select(editor.selections.map { if (it == primary) Selection(start, end) else it }, editor.primaryIndex)
            return
        }
        val wanted = editor.selected(primary)
        val text = editor.text
        val from = buffer.offsetOf(editor.selections.maxBy { it.end }.end)
        val taken = editor.selections.map { buffer.offsetOf(it.start) }.toSet()
        var found = text.indexOf(wanted, from)
        if (found < 0) found = text.indexOf(wanted)
        while (found >= 0 && found in taken) {
            found = text.indexOf(wanted, found + 1)
            if (found < 0) return
        }
        if (found < 0) return
        val selection = Selection(buffer.placeOf(found), buffer.placeOf(found + wanted.length))
        val all = editor.selections + selection
        editor.select(all, all.lastIndex)
        editor.reveal()
    }

    // Measures.

    /** How far into [line] [column] is drawn, in character cells: tabs reach their next stop. */
    fun visualColumn(line: String, column: Int): Int {
        var visual = 0
        for (i in 0 until column.coerceAtMost(line.length)) visual = if (line[i] == '\t') (visual / TAB_SIZE + 1) * TAB_SIZE else visual + 1
        return visual
    }

    /** The column of [line] nearest to the cell [visual], as [visualColumn] counts cells. */
    fun columnAt(line: String, visual: Int): Int {
        var cells = 0
        for (i in line.indices) {
            val next = if (line[i] == '\t') (cells / TAB_SIZE + 1) * TAB_SIZE else cells + 1
            if (next > visual) return if (visual - cells < next - visual) i else i + 1
            cells = next
        }
        return line.length
    }

    /** What kind of character [c] is, for words: part of a name, a space, or punctuation. */
    enum class CharClass { WORD, SPACE, PUNCTUATION }

    fun classOf(c: Char): CharClass = when {
        c == '_' || c.isLetterOrDigit() -> CharClass.WORD
        c.isWhitespace() -> CharClass.SPACE
        else -> CharClass.PUNCTUATION
    }

    fun wordLeft(buffer: TextBuffer, from: Place): Place {
        if (from.column == 0) return if (from.line == 0) from else Place(from.line - 1, buffer.lineLength(from.line - 1))
        val line = buffer.line(from.line)
        var i = from.column
        while (i > 0 && classOf(line[i - 1]) == CharClass.SPACE) i--
        if (i == 0) return Place(from.line, 0)
        val kind = classOf(line[i - 1])
        while (i > 0 && classOf(line[i - 1]) == kind) i--
        return Place(from.line, i)
    }

    fun wordRight(buffer: TextBuffer, from: Place): Place {
        val line = buffer.line(from.line)
        if (from.column >= line.length) return if (from.line >= buffer.lineCount - 1) from else Place(from.line + 1, 0)
        var i = from.column
        val kind = classOf(line[i])
        while (i < line.length && classOf(line[i]) == kind) i++
        while (i < line.length && classOf(line[i]) == CharClass.SPACE && kind != CharClass.SPACE) i++
        return Place(from.line, i)
    }

    private fun stepLeft(buffer: TextBuffer, from: Place): Place {
        if (from.column == 0) return if (from.line == 0) from else Place(from.line - 1, buffer.lineLength(from.line - 1))
        val line = buffer.line(from.line)
        val back = if (from.column >= 2 && Character.isSurrogatePair(line[from.column - 2], line[from.column - 1])) 2 else 1
        return Place(from.line, from.column - back)
    }

    private fun stepRight(buffer: TextBuffer, from: Place): Place {
        val line = buffer.line(from.line)
        if (from.column >= line.length) return if (from.line >= buffer.lineCount - 1) from else Place(from.line + 1, 0)
        val on = if (from.column + 1 < line.length && Character.isSurrogatePair(line[from.column], line[from.column + 1])) 2 else 1
        return Place(from.line, from.column + on)
    }

    // Helpers.

    private fun charAt(buffer: TextBuffer, place: Place): Char? = buffer.line(place.line).getOrNull(place.column)

    private fun insideWord(buffer: TextBuffer, place: Place): Boolean {
        val line = buffer.line(place.line)
        return place.column > 0 && classOf(line[place.column - 1]) == CharClass.WORD
    }

    private fun opens(pairs: String, c: Char): Char? {
        var i = 0
        while (i + 1 < pairs.length) {
            if (pairs[i] == c) return pairs[i + 1]
            i += 2
        }
        return null
    }

    private fun closes(pairs: String, c: Char): Boolean {
        var i = 1
        while (i < pairs.length) {
            if (pairs[i] == c) return true
            i += 2
        }
        return false
    }

    /** Whether an opening bracket typed at [place] gets its closing one: only before a space, the line's end or a closer. */
    private fun closesNicely(buffer: TextBuffer, place: Place, pairs: String): Boolean {
        val next = charAt(buffer, place) ?: return true
        return next.isWhitespace() || closes(pairs, next) || next == ',' || next == ';'
    }

    /** Whether a quote typed at [place] gets its closing one: not after a name, nor inside a string or a comment. */
    private fun quotePairs(editor: CodeEditor, place: Place, quote: Char): Boolean {
        val buffer = editor.buffer
        val line = buffer.line(place.line)
        val previous = line.getOrNull(place.column - 1)
        if (previous != null && (classOf(previous) == CharClass.WORD || previous == quote || previous == '\\')) return false
        if (!closesNicely(buffer, place, editor.language.brackets)) return false
        val tokens = editor.highlighter.tokens(place.line)
        var i = 0
        while (i < tokens.size) {
            if (place.column > tokens[i] && place.column < tokens[i + 1]) return false
            i += 3
        }
        return true
    }

    private fun lines(selection: Selection): Pair<Int, Int> {
        val first = selection.start.line
        var last = selection.end.line
        if (last > first && selection.end.column == 0) last--
        return first to last
    }

    private fun touchedLines(editor: CodeEditor): List<Int> = editor.selections.flatMap { val (a, b) = lines(it); (a..b).toList() }.distinct()

    private fun offsetIn(buffer: TextBuffer, from: Place, to: Place): Int = buffer.offsetOf(to) - buffer.offsetOf(from)

    /**
     * Each line the selections touch, changed by [change], as one step. Each selection keeps to its text: its ends move
     * with what was put in or taken out before them on their lines.
     */
    private fun eachLine(editor: CodeEditor, kind: EditKind, change: (String) -> String): Boolean {
        val buffer = editor.buffer
        // Where each changed line first differs, and how much longer it grew.
        val shifts = HashMap<Int, Pair<Int, Int>>()
        val replacements = ArrayList<Replacement>()
        for (line in touchedLines(editor).sorted()) {
            val old = buffer.line(line)
            val new = change(old)
            if (old == new) continue
            val prefix = old.commonPrefixWith(new).length
            val suffix = minOf(old.commonSuffixWith(new).length, old.length - prefix, new.length - prefix)
            replacements += Replacement(Place(line, prefix), Place(line, old.length - suffix), new.substring(prefix, new.length - suffix))
            shifts[line] = prefix to new.length - old.length
        }
        if (replacements.isEmpty()) return false
        fun moved(place: Place): Place {
            val (at, delta) = shifts[place.line] ?: return place
            return when {
                place.column < at -> place
                delta < 0 && place.column < at - delta -> Place(place.line, at)
                else -> Place(place.line, (place.column + delta).coerceAtLeast(0))
            }
        }
        return editor.change(kind, replacements, editor.selections.map { Selection(moved(it.anchor), moved(it.caret)) })
    }
}
