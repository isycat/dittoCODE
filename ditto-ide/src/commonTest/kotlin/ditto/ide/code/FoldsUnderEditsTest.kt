package ditto.ide.code

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The folds move with every edit as each region's ends would one by one ([TextChange.map]), go where an edit replaces
 * them or leaves them on one line, and answer the view's questions (the folds on a range of lines, the rows of the text
 * with some collapsed) as a pass over all of them would: thousands of random edits, of characters and of lines, put in
 * and taken out, checked after each against that model.
 */
class FoldsUnderEditsTest {
    private class Model(var start: Place, var end: Place, val fold: Fold)

    @Test
    fun foldsMoveWithEveryEditAsEachEndWouldAlone() {
        val random = Random(7)
        repeat(6) { round ->
            val lines = List(120) { "x".repeat(random.nextInt(0, 30)) + listOf("", " {", " }", " } {")[random.nextInt(4)] }
            val text = lines.joinToString("\n")
            val buffer = TextBuffer(text)
            val folds = Folds(buffer)
            // Each brace pair over lines, so the regions nest; in some rounds a few by hand crossing them, and some
            // that cross each other.
            val regions = ArrayList<FoldRegion>()
            val open = ArrayList<Int>()
            for (i in text.indices) when (text[i]) {
                '{' -> open += i
                '}' -> if (open.isNotEmpty()) regions += FoldRegion(open.removeAt(open.size - 1), i + 1, "{...}")
            }
            if (round % 3 == 2) repeat(10) { val a = random.nextInt(text.length / 2); regions += FoldRegion(a, a + random.nextInt(50, 400), "...") }
            folds.update(regions)
            if (round % 2 == 1) repeat(4) { val a = random.nextInt(lines.size - 10); folds.foldManually(Place(a, 0), Place(a + random.nextInt(1, 9), 0)) }
            for (fold in folds.all) if (random.nextInt(4) == 0) folds.collapse(fold)
            val model = folds.all.map { Model(it.start, it.end, it) }.toMutableList()
            // Rows kept from the start, which follow each edit by themselves, beside rows made afresh at each look.
            val kept = FoldRows(buffer, LineRows(buffer), folds)
            val wrapped = WrapRows(buffer, 24)
            val keptWrapped = FoldRows(buffer, wrapped, folds)
            check(buffer, folds, model, "round $round as found", kept)
            repeat(500) { step ->
                val change = edit(buffer, random)
                // A collapsed region the edit lies inside shows; each end moves alone.
                for (m in model) if (m.fold.collapsed && change.start > m.start && change.start < m.end) assertTrue(!m.fold.collapsed, "round $round step $step: $change expands ${m.fold}")
                val gone = model.filter { m ->
                    val replaced = change.removed.isNotEmpty() && change.start <= m.start && change.oldEnd >= m.end
                    m.start = change.map(m.start, after = true)
                    m.end = change.map(m.end)
                    replaced || m.end <= m.start || (!m.fold.manual && m.end.line <= m.start.line)
                }
                model.removeAll(gone)
                model.sortWith(compareBy<Model> { it.start }.thenByDescending { it.end })
                // Looked at after most edits, after several now and then.
                if (random.nextInt(4) != 0) {
                    check(buffer, folds, model, "round $round step $step after $change", kept)
                    sameRows(buffer, keptWrapped, FoldRows(buffer, wrapped, folds), "round $round step $step wrapped")
                }
            }
        }
    }

    private fun edit(buffer: TextBuffer, random: Random): TextChange {
        val line = random.nextInt(buffer.lineCount)
        val from = Place(line, random.nextInt(buffer.lineLength(line) + 1))
        val to = if (random.nextInt(3) == 0) {
            val endLine = (line + random.nextInt(0, 4)).coerceAtMost(buffer.lineCount - 1)
            maxOf(from, Place(endLine, random.nextInt(buffer.lineLength(endLine) + 1)))
        } else from
        val inserted = when (random.nextInt(4)) {
            0 -> ""
            1 -> "\n"
            2 -> "ab\ncd\n"
            else -> "y"
        }
        return buffer.replace(from, to, if (from == to && inserted.isEmpty()) "z" else inserted)
    }

    private fun sameRows(buffer: TextBuffer, kept: FoldRows, fresh: FoldRows, what: String) {
        if (fresh.total != kept.total) assertEquals(fresh.total, kept.total, "$what: rows")
        for (line in 0 until buffer.lineCount) {
            if (fresh.hidden(line) != kept.hidden(line)) assertEquals(fresh.hidden(line), kept.hidden(line), "$what: line $line hidden")
            if (fresh.rowOf(line) != kept.rowOf(line)) assertEquals(fresh.rowOf(line), kept.rowOf(line), "$what: line $line's row")
            val fb = fresh.breaks(line)
            val kb = kept.breaks(line)
            if (!fb.contentEquals(kb)) assertEquals(fb.toList(), kb.toList(), "$what: line $line's breaks")
            val ffb = fresh.folded(line)?.breaks
            val kfb = kept.folded(line)?.breaks
            if ((ffb == null) != (kfb == null) || (ffb != null && kfb != null && !ffb.contentEquals(kfb))) {
                assertEquals(ffb?.toList(), kfb?.toList(), "$what: line $line's folded breaks")
            }
        }
        for (row in 0 until fresh.total) {
            if (fresh.lineAt(row) != kept.lineAt(row)) assertEquals(fresh.lineAt(row), kept.lineAt(row), "$what: row $row's line")
        }
    }

    private fun check(buffer: TextBuffer, folds: Folds, model: List<Model>, what: String, kept: FoldRows) {
        val all = folds.all
        if (model.size != all.size || model.indices.any { model[it].fold != all[it] }) {
            assertEquals(model.map { it.fold }, all, "$what: the folds, in order")
        }
        for (m in model) {
            if (m.start != m.fold.start) assertEquals(m.start, m.fold.start, "$what: ${m.fold}'s start")
            if (m.end != m.fold.end) assertEquals(m.end, m.fold.end, "$what: ${m.fold}'s end")
        }
        val from = buffer.lineCount / 3
        val to = from + 20
        val startExpected = model.filter { it.start.line in from..to }.map { it.fold }
        val startActual = folds.startingOn(from, to)
        if (startExpected != startActual) assertEquals(startExpected, startActual, "$what: those starting on lines $from to $to")
        val endExpected = model.filter { it.end.line in from..to }.mapTo(HashSet()) { it.fold }
        val endActual = folds.endingOn(from, to).toSet()
        if (endExpected != endActual) assertEquals(endExpected, endActual, "$what: those ending on lines $from to $to")
        // The collapsed ones no other holds, and the rows they leave, as a pass over every line has them.
        val shown = ArrayList<Fold>()
        var reach: Place? = null
        for (m in model) if (m.fold.collapsed && (reach == null || m.start >= reach)) { shown += m.fold; reach = m.end }
        val actualShown = folds.shown()
        if (shown != actualShown) assertEquals(shown, actualShown, "$what: shown")
        val rows = FoldRows(buffer, LineRows(buffer), folds)
        sameRows(buffer, kept, rows, what)
        val owner = IntArray(buffer.lineCount) { -1 }
        var i = 0
        while (i < shown.size) {
            var last = shown[i]
            i++
            while (i < shown.size && shown[i].start.line == last.end.line && shown[i].start.column >= last.end.column) last = shown[i++]
            val first = shown[shown.indexOf(last).let { k -> var j = k; while (j > 0 && shown[j].start.line == shown[j - 1].end.line && shown[j].start.column >= shown[j - 1].end.column) j--; j }]
            for (line in first.start.line..last.end.line) owner[line] = first.start.line
        }
        var row = 0
        for (line in 0 until buffer.lineCount) {
            val hidden = owner[line] >= 0 && owner[line] != line
            if (hidden != rows.hidden(line)) assertEquals(hidden, rows.hidden(line), "$what: line $line hidden")
            if (!hidden) {
                if (row != rows.rowOf(line)) assertEquals(row, rows.rowOf(line), "$what: line $line's row")
                if (line != rows.lineAt(row)) assertEquals(line, rows.lineAt(row), "$what: row $row's line")
                row++
            }
        }
        if (row != rows.total) assertEquals(row, rows.total, "$what: rows")
    }
}
