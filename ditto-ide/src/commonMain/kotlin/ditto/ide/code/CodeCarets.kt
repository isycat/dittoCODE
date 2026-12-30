package ditto.ide.code

import kotlin.math.abs
import kotlin.math.max

/**
 * Many carets and selections, bound and behaving as in JetBrains IDEs (the IntelliJ Platform's default keymap, and
 * what its editor actions do, read from their sources):
 *
 * | Keys | Do |
 * |-|-|
 * | Alt+J | Select the word at the caret; again, add the next place the selection's text stands (whole words where it began from a caret) |
 * | Alt+Shift+J | Take away the selection added last |
 * | Ctrl+Alt+Shift+J | Select every place the selection's text stands |
 * | Alt+Shift+G | A caret at the end of each line selected |
 * | Ctrl, Ctrl+Up/Down (Ctrl pressed twice, held) | Clone the carets above or below; the other way takes the clones back |
 * | Ctrl, Ctrl+Left/Right/Home/End | Extend every selection, as Shift does |
 * | Alt+Shift+Insert | Column selection mode: a drag, Shift+click and Shift and the arrows select rectangles of columns |
 * | Escape | Back to the oldest caret, nothing selected |
 * | Alt+drag, middle-button drag | Select a rectangle of columns (in column selection mode, Alt+drag selects plainly) |
 * | Ctrl+Alt+Shift+drag | Add a rectangle of columns to the selections |
 * | Alt+Shift+click | Add a caret, or take away the one clicked; double-click adds a word, a drag adds a selection |
 * | Alt+Shift+middle-click | Select the rectangle from the caret to the click |
 * | Alt+middle-click | Show the documentation of the name clicked |
 */
object CodeCarets {
    /** What IntelliJ says when Alt+J finds no further place: the next press looks from the top. */
    const val NOT_FOUND = "Not found, try again to search from top"

    /** Caret actions that carry on from themselves when pressed again, as IntelliJ's read the action before them. */
    enum class Action { OCCURRENCE, CLONE, EXTEND }

    /**
     * A rectangle of columns: from row 0, the row [origin] is on, to [rows] rows below it (above where negative), from
     * cell [fromX] to cell [toX] of each row, counted as [RowMoves.xOf] counts them. [made] is what it selected, so it is
     * carried on only while the selections are still those.
     */
    data class Block(val origin: Place, val fromX: Int, val rows: Int, val toX: Int, val made: List<Selection>)

    /** Escape: only the oldest caret stays, and nothing stays selected; false where there is nothing to put away. */
    fun escape(editor: CodeEditor): Boolean {
        if (editor.selections.size == 1 && editor.primary.empty) return false
        val oldest = editor.selections[editor.oldestIndex]
        editor.select(listOf(Selection(oldest.caret, oldest.caret, oldest.goal)))
        return true
    }

    /**
     * Alt+J: with nothing selected, selects the word at the primary caret, and the presses after it match whole words;
     * with a selection, adds the next place its text stands after it, its caret as far into it. Where there is none
     * further, says so, and the next press looks from the top. Places already selected are passed over; where only
     * they are left, nothing is added and nothing said, as IntelliJ's adds nothing on one already selected.
     */
    fun selectNextOccurrence(editor: CodeEditor) {
        val repeated = editor.actionBefore == Action.OCCURRENCE
        val wrap = editor.notFound && repeated
        editor.notFound = false
        if (!repeated) editor.wholeWords = false
        editor.lastAction = Action.OCCURRENCE
        val buffer = editor.buffer
        val primary = editor.primary
        if (primary.empty) {
            val line = primary.caret.line
            val (startCol, endCol) = identifierAt(buffer.line(line), primary.caret.column) ?: return
            replacePrimary(editor, Selection(Place(line, startCol), Place(line, endCol)))
            editor.wholeWords = true
            return
        }
        val wanted = editor.selected(primary)
        val start = buffer.offsetOf(primary.start)
        val shift = buffer.offsetOf(primary.caret) - start
        val taken = editor.selections.map { buffer.offsetOf(it.start) until buffer.offsetOf(it.end) }
        val from = if (wrap) 0 else buffer.offsetOf(primary.end)
        val multiline = '\n' in wanted
        val text = if (multiline) LinesText(buffer.snapshot(), buffer.length) else null
        fun nextFrom(offset: Int): Int =
            if (text != null) find(text, wanted, offset, editor.wholeWords)
            else findSingleLine(buffer, wanted, offset, editor.wholeWords)
        val first = nextFrom(from)
        var found = first
        while (found >= 0 && taken.any { found in it || found + wanted.length - 1 in it }) found = nextFrom(found + 1)
        if (found < 0) {
            // Only places already selected are left: nothing is added, and the next press looks from the top again.
            editor.notFound = true
            if (first < 0) editor.hint = NOT_FOUND
            return
        }
        val selection = occurrence(editor, found, wanted.length, shift)
        val all = editor.selections + selection
        editor.select(all, all.lastIndex, made = LongArray(all.size) { if (it < editor.selections.size) editor.ageOf(it) else editor.newAge() })
    }

    /** Alt+Shift+J: takes away the selection added last; where there is one, takes away what it selects. */
    fun unselectPreviousOccurrence(editor: CodeEditor) {
        editor.notFound = false
        editor.lastAction = Action.OCCURRENCE
        val selections = editor.selections
        if (selections.size > 1) {
            val kept = selections.indices.filter { it != editor.primaryIndex }
            val newest = kept.indexOfFirst { index -> kept.all { editor.ageOf(it) <= editor.ageOf(index) } }
            editor.select(kept.map { selections[it] }, newest, made = LongArray(kept.size) { editor.ageOf(kept[it]) })
        } else {
            val caret = editor.primary.caret
            editor.select(listOf(Selection(caret)))
        }
    }

    /**
     * Ctrl+Alt+Shift+J: every place the primary selection's text stands is selected, each caret as far into it; with
     * nothing selected, every place the word at the caret stands, whole.
     */
    fun selectAllOccurrences(editor: CodeEditor) {
        val buffer = editor.buffer
        var primary = editor.primary
        var whole = false
        if (primary.empty) {
            val line = primary.caret.line
            val (startCol, endCol) = identifierAt(buffer.line(line), primary.caret.column) ?: return
            primary = Selection(Place(line, startCol), Place(line, endCol))
            whole = true
        }
        val wanted = editor.selected(primary)
        if (wanted.isEmpty()) return
        val shift = buffer.offsetOf(primary.caret) - buffer.offsetOf(primary.start)
        val found = ArrayList<Selection>()
        val text = LinesText(buffer.snapshot(), buffer.length)
        if ('\n' !in wanted) {
            text.forEachChunk { baseOffset, chunk ->
                var at = chunk.indexOf(wanted, 0)
                while (at >= 0) {
                    if (!whole || wholeAt(chunk, at, at + wanted.length)) {
                        found += occurrence(editor, baseOffset + at, wanted.length, shift)
                        at = chunk.indexOf(wanted, at + wanted.length)
                    } else {
                        at = chunk.indexOf(wanted, at + 1)
                    }
                }
                true
            }
        } else {
            var at = find(text, wanted, 0, whole)
            while (at >= 0) {
                found += occurrence(editor, at, wanted.length, shift)
                at = find(text, wanted, at + wanted.length, whole)
            }
        }
        if (found.isEmpty()) return
        editor.select(found, found.lastIndex, made = LongArray(found.size) { editor.newAge() })
    }

    /**
     * Alt+Shift+G: a caret at the end of every line each selection holds (not the line a selection ends at the start
     * of), the selections put away; a caret alone goes to its line's end.
     */
    fun caretPerSelectedLine(editor: CodeEditor) {
        val buffer = editor.buffer
        val carets = ArrayList<Selection>()
        for (selection in editor.selections) {
            val first = selection.start.line
            var last = selection.end.line
            if (last > first && selection.end.column == 0) last--
            for (line in first..last) carets += Selection(Place(line, buffer.lineLength(line)))
        }
        editor.select(carets, carets.lastIndex, made = LongArray(carets.size) { editor.newAge() })
    }

    /**
     * Ctrl, Ctrl+Up or Down: a clone of each caret on the line above or below, at the column it was cloned from however
     * short the lines between; a selection clones to the same columns, on the next line long enough to hold some of it.
     * Pressed again, the clones made last clone on; pressed the other way, they are taken back, as IntelliJ's do.
     */
    fun cloneCarets(editor: CodeEditor, above: Boolean) {
        val repeated = editor.actionBefore == Action.CLONE || editor.actionBefore == Action.EXTEND
        if (!repeated) {
            editor.cloneLevels.clear()
            editor.cloneColumns.clear()
        }
        editor.lastAction = Action.CLONE
        val buffer = editor.buffer
        val selections = editor.selections
        val levels = IntArray(selections.size) { editor.cloneLevels[editor.ageOf(it)] ?: 0 }
        var current = 0
        for (level in levels) if (abs(level) > abs(current)) current = level
        val chosen = selections.indices.filter { abs(levels[it]) == abs(current) }
        if (current > 0 && above || current < 0 && !above) {
            val kept = selections.indices.filter { it !in chosen }
            for (index in chosen) editor.cloneLevels.remove(editor.ageOf(index))
            val newest = kept.indexOfFirst { index -> kept.all { editor.ageOf(it) <= editor.ageOf(index) } }
            editor.select(kept.map { selections[it] }, newest, made = LongArray(kept.size) { editor.ageOf(kept[it]) })
            return
        }
        val level = if (above) current - 1 else current + 1
        val added = ArrayList<Selection>()
        val columns = ArrayList<IntArray>()
        for (index in chosen) {
            val original = selections[index]
            val kept = editor.cloneColumns[editor.ageOf(index)]
                ?: intArrayOf(CodeActions.visualColumn(buffer.line(original.caret.line), original.caret.column), CodeActions.visualColumn(buffer.line(original.anchor.line), original.anchor.column))
            var from = original
            while (true) {
                val clone = cloneOnce(buffer, from, kept, above) ?: break
                if (original.empty || !clone.empty) {
                    val taken = (selections + added).any { it.start < clone.end && clone.start < it.end || it.caret == clone.caret || (clone.empty && clone.caret > it.start && clone.caret < it.end) }
                    if (!taken) {
                        added += clone
                        columns += kept
                    }
                    break
                }
                from = clone
            }
        }
        if (added.isEmpty()) return
        val made = LongArray(selections.size + added.size) { if (it < selections.size) editor.ageOf(it) else editor.newAge() }
        for (i in added.indices) {
            val age = made[selections.size + i]
            editor.cloneLevels[age] = level
            editor.cloneColumns[age] = columns[i]
        }
        val all = selections + added
        editor.select(all, all.lastIndex, made = made)
    }

    /** One clone of [from] a line above or below, at the cells [columns] (the caret's, the anchor's); null past the text's ends. */
    private fun cloneOnce(buffer: TextBuffer, from: Selection, columns: IntArray, above: Boolean): Selection? {
        val shift = if (above) -1 else 1
        val line = from.caret.line + shift
        if (line !in 0 until buffer.lineCount) return null
        val caret = Place(line, CodeActions.columnAt(buffer.line(line), columns[0]))
        val anchorLine = from.anchor.line + shift
        val anchor = when {
            anchorLine < 0 -> Place.START
            anchorLine >= buffer.lineCount -> buffer.end
            else -> Place(anchorLine, CodeActions.columnAt(buffer.line(anchorLine), columns[1]))
        }
        return Selection(anchor, caret, columns[0])
    }

    /**
     * Selects the rectangle from cell [fromX] of the row [origin] is on to cell [toX] of the row [rows] below it (above
     * where negative), a selection on each row between, clipped to each row's text; the row [rows] away holds the
     * primary one. [base] are kept beside it, as Ctrl+Alt+Shift and a drag adds a rectangle to them.
     */
    fun selectBlock(editor: CodeEditor, origin: Place, fromX: Int, rows: Int, toX: Int, base: List<Selection> = emptyList(), baseAges: LongArray = LongArray(0)) {
        val buffer = editor.buffer
        val moves = editor.rows
        val laid = moves as? Rows
        val originRow = laid?.let { it.rowOf(origin.line) + it.segmentOf(origin) } ?: origin.line
        val total = laid?.total ?: buffer.lineCount
        val reach = (originRow + rows).coerceIn(0, total - 1) - originRow
        val steps = if (reach >= 0) 0..reach else 0 downTo reach
        val picked = steps.map { step -> Selection(moves.step(buffer, origin, step, fromX), moves.step(buffer, origin, step, max(0, toX)), max(0, toX)) }
        val all = base + picked
        val made = LongArray(all.size) { if (it < base.size) baseAges[it] else editor.newAge() }
        editor.select(all, all.lastIndex, made = made)
        editor.block = Block(origin, fromX, reach, max(0, toX), editor.selections)
    }

    /**
     * Shift and an arrow in column selection mode: the rectangle grows or shrinks by a row or a cell at its caret's
     * corner; begun from the primary selection where none is being made. Cells past the widest row's end are not taken.
     */
    fun extendBlock(editor: CodeEditor, rows: Int, cells: Int) {
        val moves = editor.rows
        val buffer = editor.buffer
        val block = editor.block?.takeIf { it.made == editor.selections } ?: editor.primary.let { primary ->
            val laid = moves as? Rows
            fun row(place: Place) = laid?.let { it.rowOf(place.line) + it.segmentOf(place) } ?: place.line
            Block(primary.anchor, moves.xOf(buffer, primary.anchor), row(primary.caret) - row(primary.anchor), moves.xOf(buffer, primary.caret), emptyList())
        }
        val widest = block.made.maxOfOrNull { moves.xOf(buffer, moves.end(buffer, it.caret)) } ?: moves.xOf(buffer, moves.end(buffer, editor.primary.caret))
        val toX = when {
            cells > 0 -> minOf(block.toX + cells, max(widest, block.toX))
            else -> max(0, block.toX + cells)
        }
        selectBlock(editor, block.origin, block.fromX, block.rows + rows, toX)
    }

    /** Puts [selection] in place of the primary one, keeping when it was made. */
    private fun replacePrimary(editor: CodeEditor, selection: Selection) {
        val all = editor.selections.toMutableList()
        all[editor.primaryIndex] = selection
        editor.select(all, editor.primaryIndex, made = LongArray(all.size) { editor.ageOf(it) })
    }

    /** The selection of [length] characters at [offset], its caret [shift] into it, as IntelliJ places a found one's. */
    private fun occurrence(editor: CodeEditor, offset: Int, length: Int, shift: Int): Selection {
        val buffer = editor.buffer
        val start = buffer.placeOf(offset)
        val end = buffer.placeOf(offset + length)
        val caret = buffer.placeOf(offset + shift.coerceIn(0, length))
        return Selection(if (caret == start) end else start, caret)
    }

    /**
     * The identifier at [offset], or just before it, as IntelliJ's `SelectWordUtil.getWordSelectionRange` takes it: Java
     * identifier characters; null off one.
     */
    fun identifierAt(text: String, offset: Int): Pair<Int, Int>? {
        if (text.isEmpty()) return null
        var at = offset.coerceIn(0, text.length)
        if (at == text.length || (at > 0 && !isIdentifierPart(text[at]) && isIdentifierPart(text[at - 1]))) at--
        if (!isIdentifierPart(text[at]) || text[at] == '\n') return null
        var start = at
        var end = at
        while (start > 0 && isIdentifierPart(text[start - 1]) && text[start - 1] != '\n') start--
        while (end < text.length && isIdentifierPart(text[end]) && text[end] != '\n') end++
        return start to end
    }

    /** Finds single-line [wanted] in [buffer] from document offset [from] without joining the file into one String. */
    private fun findSingleLine(buffer: TextBuffer, wanted: String, from: Int, whole: Boolean): Int {
        if (wanted.isEmpty() || from > buffer.length - wanted.length) return -1
        val startPlace = buffer.placeOf(from)
        var line = startPlace.line
        var col = startPlace.column
        var lineOffset = from - col
        val count = buffer.lineCount
        while (line < count) {
            val text = buffer.line(line)
            if (text.length - col >= wanted.length) {
                var at = text.indexOf(wanted, col)
                while (at >= 0 && whole && !wholeAt(text, at, at + wanted.length)) at = text.indexOf(wanted, at + 1)
                if (at >= 0) return lineOffset + at
            }
            lineOffset += text.length + 1
            col = 0
            line++
        }
        return -1
    }

    /** Where [wanted] next stands in [text] from [from], case kept; with [whole], only where words do not run on past it. */
    private fun find(text: CharSequence, wanted: String, from: Int, whole: Boolean): Int {
        if (wanted.isEmpty()) return -1
        var at = text.indexOf(wanted, from)
        while (at >= 0 && whole && !wholeAt(text, at, at + wanted.length)) at = text.indexOf(wanted, at + 1)
        return at
    }

    private fun wholeAt(text: CharSequence, start: Int, end: Int): Boolean {
        fun word(i: Int) = isIdentifierPart(text[i]) && text[i] != '\n'
        val before = start == 0 || !word(start - 1) || !word(start)
        val after = end == text.length || !word(end) || !word(end - 1)
        return before && after
    }
}
