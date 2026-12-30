package ditto.ide.code

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue

/**
 * A part of a text that folds, as IntelliJ's fold regions: from [start] to [end] (offsets of the text it was found in),
 * shown as [placeholder] while collapsed; [collapsedByDefault] where it starts collapsed as the file opens.
 */
data class FoldRegion(val start: Int, val end: Int, val placeholder: String, val collapsedByDefault: Boolean = false)

/** How a language finds its fold regions in a text (IntelliJ's `FoldingBuilder`); it may take a while, so it runs off the interface's thread. */
fun interface FoldingProvider {
    fun regions(text: CharSequence): List<FoldRegion>

    /** [regions], without holding the thread where another finds them, as a page's does, which has only one. */
    suspend fun found(text: CharSequence): List<FoldRegion> = regions(text)
}

/**
 * One region of an editor's text that folds: its ends move with the text as it is edited. A [manual] one was folded by
 * hand from a selection (Ctrl+.), and stays until taken away, whatever the language finds.
 */
class Fold internal constructor(val placeholder: String, collapsed: Boolean, val manual: Boolean = false) {
    // Its ends, among the regions' ends ([Folds.Points]) that move them with each edit; a region let go of keeps where
    // it last stood.
    internal lateinit var points: Folds.Points
    internal var startPoint = -1
    internal var endPoint = -1
    internal var gone = false

    val start: Place get() = points.placeOf(startPoint)
    val end: Place get() = points.placeOf(endPoint)

    var collapsed: Boolean = collapsed
        internal set

    override fun toString(): String = "$start-$end $placeholder${if (collapsed) " (collapsed)" else ""}"
}

/**
 * An editor's fold regions, as IntelliJ's folding model keeps them: found by the language (off the interface's thread,
 * given here by [update]), moved with each edit, each collapsed or expanded. A region found again keeps whether it was
 * collapsed; regions start collapsed as the language says only the first time a text's regions are given. An edit
 * inside a collapsed region, or a caret put inside one, expands it.
 *
 * However many regions a text has, an edit costs only what it touches, as IntelliJ's range markers do: the regions' ends
 * are kept in order of where they stand, each line held less what a tree of shifts ([shifts], a Fenwick tree) adds to
 * it, so the lines an edit adds or takes away move every end after it at the cost of one entry in the tree; only the
 * ends on the lines it touched are moved one by one.
 */
class Folds(private val buffer: TextBuffer) {
    private var folds = ArrayList<Fold>()

    /** Every region, by where it starts, an outer one before those inside it. */
    val all: List<Fold> get() = folds

    /** Counts the changes to what is collapsed and where, so views draw again. */
    var version by mutableIntStateOf(0)
        private set

    /** Counts the same as [version], read without a snapshot's bookkeeping, by what asks of the folds many times a frame. */
    internal var stamp = 0L
        private set

    /** Counts the changes to which regions the text shows folded ([shown]): one collapsed, expanded or gone. */
    internal var showing = 0L
        private set

    /** Counts the edits made to the text, the last [EDITS] of them kept, so what is built on the folds moves with them. */
    internal var edits = 0L
        private set
    private val edited = arrayOfNulls<TextChange>(EDITS)

    /** Whether the language's regions have been given ([update]) since the text was opened. */
    internal var given = false
        private set

    // Every region's ends, in order of where they stand.
    private var points = Points(emptyList())

    // The collapsed regions, those made by hand, and the collapsed ones no other collapsed region holds (null until asked).
    private val collapsedFolds = LinkedHashSet<Fold>()
    private val manuals = ArrayList<Fold>()
    private var shownFolds: List<Fold>? = null

    // Whether every region lies inside those it starts within ([Found.nested]), none made by hand.
    private var nested = true

    private val subscription = buffer.listen(::changed)

    /**
     * The regions [regions] found in [text], ready for [update]: made off the interface's thread, as they take a pass over
     * every one. Sorted and put in order by primitive keys, nothing boxed, so a huge file's regions make little garbage.
     */
    fun found(text: CharSequence, regions: List<FoldRegion>): Found {
        val starts = lineStarts(text)
        val length = text.length
        fun lineOfFrom(offset: Int, from: Int): Int {
            var low = from
            val limit = minOf(starts.size - 1, from + 8)
            while (low < limit && starts[low + 1] <= offset) low++
            if (low < starts.size - 1 && starts[low + 1] <= offset) {
                var high = starts.size - 1
                while (low < high) {
                    val middle = (low + high + 1) ushr 1
                    if (starts[middle] <= offset) low = middle else high = middle - 1
                }
            }
            return low
        }
        fun placeOf(offset: Int, line: Int): Place {
            val lineEnd = if (line + 1 < starts.size) starts[line + 1] - 1 else length
            return Place(line, minOf(offset, lineEnd) - starts[line])
        }
        var validAndSorted = true
        var prevStart = -1
        var prevEnd = 0
        for (r in regions) {
            if (r.start !in 0..length || r.end !in r.start..length || r.end <= r.start ||
                r.start < prevStart || (r.start == prevStart && r.end > prevEnd)
            ) {
                validAndSorted = false
                break
            }
            prevStart = r.start
            prevEnd = r.end
        }
        val sorted = if (validAndSorted) regions else regions.filter { it.start in 0..length && it.end in it.start..length && it.end > it.start }.sortedWith(BY_START_OUTER_FIRST)
        val out = ArrayList<Placed>(sorted.size)
        // The ends in order of where they stand, an end before a start at one offset: sorted as offset, then that, then which.
        val keys = LongArray(sorted.size * 2)
        // Large files (e.g. 100 MB YAML) repeat the same fold placeholders millions of times; deduplicating keeps one String each.
        val shared = if (sorted.size > 256) HashMap<String, String>(256) else null
        var previous: FoldRegion? = null
        var startLine = 0
        for (region in sorted) {
            if (previous != null && previous.start == region.start && previous.end == region.end) continue
            previous = region
            val idx = out.size * 2
            keys[idx] = (region.start.toLong() shl 32) or (1L shl 31) or idx.toLong()
            keys[idx + 1] = (region.end.toLong() shl 32) or (idx + 1).toLong()
            val placeholder = if (shared != null) {
                shared[region.placeholder] ?: region.placeholder.also { if (shared.size < 8192) shared[it] = it }
            } else {
                region.placeholder
            }
            startLine = lineOfFrom(region.start, startLine)
            val endLine = lineOfFrom(region.end, startLine)
            out += Placed(Fold(placeholder, false), placeOf(region.start, startLine), placeOf(region.end, endLine), region.collapsedByDefault)
        }
        val keyCount = out.size * 2
        keys.sort(0, keyCount)
        return Found(out, IntArray(keyCount) { (keys[it] and 0x7FFF_FFFFL).toInt() })
    }

    /** A region and where it stands. */
    class Placed internal constructor(internal val fold: Fold, internal val start: Place, internal val end: Place, internal val byDefault: Boolean)

    /** Regions found in a text, for [update], by where they start, an outer one first; [order] their ends' order, as [Points] takes it. */
    class Found internal constructor(internal val placed: List<Placed>, order: IntArray? = null) {
        // Whether each region lies inside those it starts within, as a language's do: then the collapsed ones a place is
        // in are found from those the text shows folded.
        internal val nested: Boolean = run {
            val open = LongArray(placed.size)
            var depth = 0
            placed.all { p ->
                val start = key(p.start)
                while (depth > 0 && open[depth - 1] <= start) depth--
                val end = key(p.end)
                (depth == 0 || end <= open[depth - 1]).also { open[depth++] = end }
            }
        }
        internal val points = Points(placed, order)

        /** The folds, as [placed] has them, and those collapsed at first: made here, off the interface's thread; [update] takes [folds] as its own. */
        internal val folds: ArrayList<Fold> = ArrayList<Fold>(placed.size).also { list -> for (p in placed) list += p.fold }
        internal val byDefault: List<Fold> = placed.filter { it.byDefault }.map { it.fold }

        /** The region found from [start] to [end], by search: [placed] is in order of where they start, then outer first. */
        internal fun at(start: Place, end: Place): Fold? {
            var low = 0
            var high = placed.size
            while (low < high) {
                val middle = (low + high) ushr 1
                if (placed[middle].start < start) low = middle + 1 else high = middle
            }
            while (low < placed.size && placed[low].start == start) {
                val p = placed[low]
                if (p.end == end) return p.fold
                if (p.end < end) return null
                low++
            }
            return null
        }

        private fun key(place: Place): Long = (place.line.toLong() shl 32) or place.column.toLong()
    }

    /**
     * The ends of [placed], in order of where they stand (an end before a start where they stand together): which region,
     * whether it is its start, its column, and its line less what [shifts] (a Fenwick tree) adds to it.
     */
    class Points internal constructor(placed: List<Placed>, order: IntArray? = null) {
        internal val count = placed.size * 2
        internal val folds = arrayOfNulls<Fold>(count)
        internal val starts = BooleanArray(count)
        internal val lines = IntArray(count)
        internal val columns = IntArray(count)
        private var shifts: IntArray? = null

        init {
            val ordered = order ?: (0 until count).sortedWith(compareBy<Int> { val p = placed[it / 2]; if (it % 2 == 0) p.start else p.end }.thenBy { it % 2 == 0 }).toIntArray()
            for ((point, i) in ordered.withIndex()) {
                val p = placed[i / 2]
                val start = i % 2 == 0
                val place = if (start) p.start else p.end
                folds[point] = p.fold
                starts[point] = start
                lines[point] = place.line
                columns[point] = place.column
                p.fold.points = this
                if (start) p.fold.startPoint = point else p.fold.endPoint = point
            }
        }

        /** Where end [point] stands now. */
        internal fun placeOf(point: Int): Place = Place(lineOf(point), columns[point])

        internal fun lineOf(point: Int): Int {
            val s = shifts ?: return lines[point]
            var sum = lines[point]
            var k = point + 1
            while (k > 0) {
                sum += s[k]
                k -= k and -k
            }
            return sum
        }

        /** Puts end [point] at [place]. */
        internal fun set(point: Int, place: Place) {
            lines[point] = if (shifts == null) place.line else place.line - (lineOf(point) - lines[point])
            columns[point] = place.column
        }

        /** Moves every end from [point] on by [by] lines. */
        internal fun shiftFrom(point: Int, by: Int) {
            if (by == 0) return
            val s = shifts ?: IntArray(count + 1).also { shifts = it }
            var k = point + 1
            while (k <= count) {
                s[k] += by
                k += k and -k
            }
        }
    }

    /** Takes [regions], found in the text as it stands, keeping whether each region found before was collapsed. */
    fun update(regions: List<FoldRegion>) = update(found(buffer.text(Place.START, buffer.end), regions))

    /**
     * Takes the regions [found] in the text as it stands, keeping whether each region found before was collapsed: a cost
     * in step with the collapsed regions, not with all of them.
     */
    fun update(found: Found) {
        val wereCollapsed = collapsedFolds.filter { !it.manual }.map { it.start to it.end }
        val hand = ArrayList(manuals)
        collapsedFolds.retainAll { it.manual }
        for ((start, end) in wereCollapsed) found.at(start, end)?.let { it.collapsed = true; collapsedFolds += it }
        if (!given) for (fold in found.byDefault) { fold.collapsed = true; collapsedFolds += fold }
        if (hand.isEmpty()) {
            folds = found.folds
            points = found.points
        } else {
            // With regions folded by hand, every region is put in order again with them.
            val placed = found.placed + hand.map { Placed(it, it.start, it.end, false) }
            val sorted = placed.sortedWith(compareBy<Placed> { it.start }.thenByDescending { it.end })
            folds = ArrayList<Fold>(sorted.size).also { list -> for (p in sorted) list += p.fold }
            points = Points(sorted)
        }
        nested = found.nested && hand.isEmpty()
        given = true
        changedFolds()
    }

    private fun changedFolds() {
        shownFolds = null
        showing++
        moved()
    }

    /**
     * The lines the edits after the first [since] counted left changed, as they now stand, as `[from, to]` pairs; null
     * where more were made than are kept.
     */
    internal fun editedLinesSince(since: Long): IntArray? {
        if (edits - since > EDITS) return null
        val count = (edits - since).toInt()
        val out = IntArray(count * 2)
        for (k in 0 until count) {
            val change = edited[((since + k) % EDITS).toInt()]!!
            // The lines edited before it, moved by it.
            for (j in 0 until k) {
                out[2 * j] = change.mapLine(out[2 * j], false)
                out[2 * j + 1] = change.mapLine(out[2 * j + 1], true)
            }
            out[2 * k] = change.start.line
            out[2 * k + 1] = change.newEnd.line
        }
        return out
    }

    private fun TextChange.mapLine(line: Int, end: Boolean): Int = when {
        line < start.line -> line
        line > oldEnd.line -> line + lineDelta
        else -> if (end) newEnd.line else start.line
    }

    private fun moved() {
        version++
        stamp++
    }

    /** The first end standing at [place] or after it. */
    private fun firstPointFrom(place: Place): Int {
        var low = 0
        var high = points.count
        while (low < high) {
            val middle = (low + high) ushr 1
            if (points.placeOf(middle) < place) low = middle + 1 else high = middle
        }
        return low
    }

    /** The first end on a line after [line]. */
    private fun firstPointAfter(line: Int): Int {
        var low = 0
        var high = points.count
        while (low < high) {
            val middle = (low + high) ushr 1
            if (points.lineOf(middle) <= line) low = middle + 1 else high = middle
        }
        return low
    }

    /** The first region starting at [place] or after it, in [all]. */
    private fun firstFoldFrom(place: Place): Int {
        var low = 0
        var high = folds.size
        while (low < high) {
            val middle = (low + high) ushr 1
            if (folds[middle].start < place) low = middle + 1 else high = middle
        }
        return low
    }

    private fun changed(change: TextChange) {
        edited[(edits % EDITS).toInt()] = change
        edits++
        if (folds.isEmpty()) return
        // An edit within a collapsed region shows it.
        expandHolding(change.start)
        // The ends on the lines it touched move one by one; those after them, by the lines it put in or took away.
        val from = firstPointFrom(change.start)
        val to = firstPointAfter(change.oldEnd.line)
        val points = points
        if (to == from) {
            if (change.lineDelta != 0 && to < points.count) points.shiftFrom(to, change.lineDelta)
            moved()
            return
        }
        val touched = LinkedHashMap<Fold, Pair<Place, Place>>()
        val places = Array(to - from) { i ->
            val point = from + i
            points.folds[point]?.takeIf { !it.gone }?.let { fold -> touched.getOrPut(fold) { fold.start to fold.end } }
            // Text put at either end stays outside: before its start, after its end.
            change.map(points.placeOf(point), after = points.starts[point])
        }
        if (change.lineDelta != 0 && to < points.count) points.shiftFrom(to, change.lineDelta)
        if (to > from) {
            // Text taken away can bring ends together out of order: those it touched are put in order again.
            val order = places.indices.sortedWith(compareBy<Int> { places[it] }.thenBy { points.starts[from + it] })
            val owners = Array(order.size) { points.folds[from + order[it]] }
            val starts = BooleanArray(order.size) { points.starts[from + order[it]] }
            for (i in order.indices) {
                val point = from + i
                points.folds[point] = owners[i]
                points.starts[point] = starts[i]
                points.set(point, places[order[i]])
                owners[i]?.let { if (starts[i]) it.startPoint = point else it.endPoint = point }
            }
        }
        // Which regions show folded changes only where one goes, or text taken away held a collapsed one's end: there
        // ends may come together, and so be put in another order. Else each moves as it was, and so do the rows.
        var reordered = false
        var gone = false
        for ((fold, was) in touched) {
            if (fold.collapsed && change.removedLength > 0 && (was.first in change.start..change.oldEnd || was.second in change.start..change.oldEnd)) reordered = true
            // A region whose whole text was replaced goes with it, and one that no longer spans lines.
            val replaced = change.removedLength > 0 && change.start <= was.first && change.oldEnd >= was.second
            val start = fold.start
            val end = fold.end
            if (replaced || end <= start || (!fold.manual && end.line <= start.line)) {
                fold.gone = true
                gone = true
                if (fold.collapsed) reordered = true
            }
        }
        if (gone) for (fold in touched.keys) if (fold.gone) {
            var i = firstFoldFrom(fold.start)
            while (i < folds.size && folds[i] !== fold) i++
            if (i < folds.size) folds.removeAt(i)
            collapsedFolds -= fold
            manuals -= fold
        }
        // The regions starting where it touched, in order again (an outer one first where they now start together).
        val first = firstFoldFrom(change.start)
        var last = first
        while (last < folds.size && folds[last].start.line <= change.newEnd.line) last++
        if (change.removedLength > 0 && last - first > 1) folds.subList(first, last).sortWith(compareBy<Fold> { it.start }.thenByDescending { it.end })
        if (reordered) changedFolds() else moved()
    }

    /**
     * Expands every collapsed region [place] stands inside (not at its ends). Where regions nest, those are the one the
     * text shows folded there and those within it; else (regions by hand crossing others) every collapsed one is asked.
     */
    private fun expandHolding(place: Place): Boolean {
        val holding = ArrayList<Fold>()
        if (nested) {
            val shown = shown()
            var low = 0
            var high = shown.size
            while (low < high) {
                val middle = (low + high) ushr 1
                if (shown[middle].start < place) low = middle + 1 else high = middle
            }
            val outer = shown.getOrNull(low - 1)
            if (outer != null && place < outer.end) {
                var i = firstFoldFrom(outer.start)
                while (i < folds.size && folds[i].start < place) {
                    val fold = folds[i++]
                    if (fold.collapsed && place < fold.end) holding += fold
                }
            }
        } else {
            for (fold in collapsedFolds) if (fold.start < place && place < fold.end) holding += fold
        }
        if (holding.isEmpty()) return false
        for (fold in holding) {
            fold.collapsed = false
            collapsedFolds -= fold
        }
        changedFolds()
        return true
    }

    fun collapse(fold: Fold) = set(fold, true)
    fun expand(fold: Fold) = set(fold, false)

    private fun set(fold: Fold, collapsed: Boolean) {
        if (fold.collapsed == collapsed) return
        fold.collapsed = collapsed
        if (collapsed) collapsedFolds += fold else collapsedFolds -= fold
        changedFolds()
    }

    /** Folds [start] to [end] by hand, collapsed, shown as `...` (IntelliJ's Fold Selection). */
    fun foldManually(start: Place, end: Place) {
        if (end <= start) return
        val fold = Fold("...", collapsed = true, manual = true)
        val placed = folds.map { Placed(it, it.start, it.end, false) } + Placed(fold, start, end, false)
        val sorted = placed.sortedWith(compareBy<Placed> { it.start }.thenByDescending { it.end })
        folds = ArrayList<Fold>(sorted.size).also { list -> for (p in sorted) list += p.fold }
        points = Points(sorted)
        manuals += fold
        nested = false
        collapsedFolds += fold
        changedFolds()
    }

    /** Takes away a region folded by hand. */
    fun remove(fold: Fold) {
        if (!folds.remove(fold)) return
        fold.gone = true
        manuals -= fold
        collapsedFolds -= fold
        changedFolds()
    }

    /** Lets go of every region, as when the text becomes another language's. */
    fun clear() {
        if (folds.isEmpty()) return
        folds = ArrayList()
        points = Points(emptyList())
        collapsedFolds.clear()
        manuals.clear()
        nested = true
        given = false
        changedFolds()
    }

    /** Collapses or expands every region. */
    fun setAll(collapsed: Boolean) {
        var changed = false
        for (fold in folds) if (fold.collapsed != collapsed) {
            fold.collapsed = collapsed
            changed = true
        }
        collapsedFolds.clear()
        if (collapsed) collapsedFolds.addAll(folds)
        if (changed) changedFolds()
    }

    /** The innermost region holding [place] (its ends included), collapsed or not as [collapsed] asks; else one on its line. */
    fun at(place: Place, collapsed: Boolean): Fold? =
        folds.lastOrNull { it.collapsed == collapsed && it.start <= place && place <= it.end }
            ?: folds.firstOrNull { it.collapsed == collapsed && it.start.line == place.line }

    /** The regions holding [fold], and those inside it. */
    fun inside(fold: Fold): List<Fold> = folds.filter { it !== fold && fold.start <= it.start && it.end <= fold.end }

    /** Expands every collapsed region [place] stands inside (not at its ends), as a caret put there shows it. */
    fun reveal(place: Place) {
        if (collapsedFolds.isNotEmpty()) expandHolding(place)
    }

    /** The collapsed regions no other collapsed region holds, by where they start: those the text shows folded. */
    fun shown(): List<Fold> {
        shownFolds?.let { return it }
        val out = ArrayList<Fold>()
        if (collapsedFolds.isNotEmpty()) {
            var reach: Place? = null
            for (fold in folds) {
                if (!fold.collapsed) continue
                if (reach != null && fold.start < reach) continue
                out += fold
                reach = fold.end
            }
        }
        shownFolds = out
        return out
    }

    /** The regions starting on lines [from] to [to], by where they start: what a view's rows show markers for. */
    fun startingOn(from: Int, to: Int): List<Fold> {
        val out = ArrayList<Fold>()
        var i = firstFoldFrom(Place(from, 0))
        while (i < folds.size && folds[i].start.line <= to) out += folds[i++]
        return out
    }

    /** The regions ending on lines [from] to [to], by where they end. */
    fun endingOn(from: Int, to: Int): List<Fold> {
        val out = ArrayList<Fold>()
        var point = firstPointAfter(from - 1)
        while (point < points.count && points.lineOf(point) <= to) {
            val fold = points.folds[point]
            if (!points.starts[point] && fold != null && !fold.gone) out += fold
            point++
        }
        return out
    }

    fun close() = subscription.close()

    private companion object {
        /** How many of the last edits are kept for what is built on the folds ([editedLinesSince]). */
        const val EDITS = 64

        /** Regions by where they start, an outer one before those starting with it. */
        val BY_START_OUTER_FIRST = Comparator<FoldRegion> { a, b -> if (a.start != b.start) a.start.compareTo(b.start) else b.end.compareTo(a.end) }
    }
}

/**
 * A row the text shows folded: line [line]'s text up to the first fold, each fold's placeholder, and between and after
 * them the text of the line each ends on, as [pieces] in order. Where the text wraps, it takes several rows: [breaks]
 * are the cells (from its start, a placeholder taking a cell a character) its rows after the first begin at, those rows
 * [indent] cells in. Where it stands is read from its folds, which move with the text by themselves.
 */
class FoldedRow internal constructor(private val buffer: TextBuffer, internal val chain: Array<Fold>) {
    /** Columns [from] to [to] of line [line], and the fold shown after them, if one is. */
    class Piece(val line: Int, val from: Int, val to: Int, val fold: Fold?)

    /** The line it begins on, where its first fold starts. */
    val line: Int get() = chain[0].start.line

    /** The line its last fold ends on. */
    val lastLine: Int get() = chain[chain.size - 1].end.line

    private var made = emptyList<Piece>()
    private var madeAt = -1L

    /** Its pieces as the text stands, made again only once the text has changed. */
    val pieces: List<Piece>
        get() {
            if (madeAt == buffer.revision) return made
            val out = ArrayList<Piece>(chain.size + 1)
            val first = chain[0]
            out += Piece(first.start.line, 0, first.start.column, first)
            for (k in 1 until chain.size) out += Piece(chain[k - 1].end.line, chain[k - 1].end.column, chain[k].start.column, chain[k])
            val last = chain[chain.size - 1]
            out += Piece(last.end.line, last.end.column, buffer.lineLength(last.end.line), null)
            made = out
            madeAt = buffer.revision
            return out
        }

    var breaks: IntArray = IntArray(0)
        internal set
    var indent: Int = 0
        internal set

    /** Which of its rows the cell [cell] begins on: the last whose start is at or before it. */
    fun segmentOf(cell: Int): Int {
        var segment = 0
        while (segment < breaks.size && breaks[segment] <= cell) segment++
        return segment
    }

    /** The cell its row [segment] begins at. */
    fun segmentStart(segment: Int): Int = if (segment == 0) 0 else breaks[segment - 1]
}

/**
 * The rows of a text with collapsed folds: the lines a fold hides take no row, and the line a fold starts on shows the
 * [FoldedRow] it begins, on one row, or where [base] wraps, on as many as its text wraps to; the other lines stand in
 * [base]'s rows (one a line, or wrapped). Moving the caret goes over a folded row as it shows: up and down by its x,
 * left and right over a placeholder as one character.
 */
class FoldRows(private val buffer: TextBuffer, val base: Rows, private val folds: Folds) : Rows {
    // The folded rows in order, and how many of the base's rows each hides, summed by a Fenwick tree: the rows hidden
    // before a folded row are a sum over the tree, where each row begins is read from its folds as they stand, and an
    // edit works out again only the folded rows on its lines. Built whole only as which folds show changes (one
    // collapsed or expanded, one gone) or the base's rows do without the text changing.
    private var rows = emptyArray<FoldedRow>()
    private var hides = IntArray(0)
    private var tree = IntArray(1)
    private var builtShowing = -1L
    private var builtBase = Long.MIN_VALUE
    private var seen = 0L

    // With nothing collapsed, every question goes to the base rows.
    private var through = true

    override val version: Long get() = base.version + folds.stamp

    /** Brought up to date with the folds and the text: every question asks it first, as WrapRows does. */
    private fun ensure() {
        val baseVersion = base.version
        if (folds.showing != builtShowing || baseVersion != builtBase) return build(baseVersion)
        if (seen == folds.edits) return
        val edited = folds.editedLinesSince(seen) ?: return build(baseVersion)
        seen = folds.edits
        if (through) return
        for (k in 0 until edited.size / 2) relay(edited[2 * k], edited[2 * k + 1])
    }

    private fun build(baseVersion: Long) {
        builtShowing = folds.showing
        builtBase = baseVersion
        seen = folds.edits
        val shown = folds.shown()
        through = shown.isEmpty()
        if (through) {
            rows = EMPTY_ROWS
            hides = NONE
            tree = EMPTY_TREE
            return
        }
        rows = chained(shown)
        hides = IntArray(rows.size) { k -> rows[k].let { wrap(it); hiddenBy(it) } }
        tree = summed(hides)
    }

    /** [shown] in rows: folds in a chain where the next starts on the line the last ends on, after its end. */
    private fun chained(shown: List<Fold>): Array<FoldedRow> {
        val out = ArrayList<FoldedRow>()
        var i = 0
        while (i < shown.size) {
            val from = i
            i++
            while (i < shown.size && shown[i].start.line == shown[i - 1].end.line && shown[i].start.column >= shown[i - 1].end.column) i++
            out += FoldedRow(buffer, Array(i - from) { shown[from + it] })
        }
        return out.toTypedArray()
    }

    /** The base's rows [row] hides: those of its lines, less the rows it shows on. */
    private fun hiddenBy(row: FoldedRow): Int {
        val last = row.lastLine
        val to = if (last + 1 < buffer.lineCount) base.rowOf(last + 1) else base.total
        return to - base.rowOf(row.line) - (1 + row.breaks.size)
    }

    private fun summed(values: IntArray): IntArray {
        val sums = IntArray(values.size + 1)
        for (k in values.indices) {
            sums[k + 1] += values[k]
            val up = (k + 1) + ((k + 1) and -(k + 1))
            if (up <= values.size) sums[up] += sums[k + 1]
        }
        return sums
    }

    /** The base's rows hidden by the folded rows before [k]. */
    private fun hiddenBefore(k: Int): Int {
        var sum = 0
        var i = k
        while (i > 0) {
            sum += tree[i]
            i -= i and -i
        }
        return sum
    }

    private fun hiddenAfter(k: Int): Int = hiddenBefore(k + 1)

    private fun setHides(k: Int, value: Int) {
        val by = value - hides[k]
        if (by == 0) return
        hides[k] = value
        var i = k + 1
        while (i < tree.size) {
            tree[i] += by
            i += i and -i
        }
    }

    /** The row folded row [k] shows on first. */
    private fun shownAt(k: Int): Int = base.rowOf(rows[k].line) - hiddenBefore(k)

    /**
     * The folded rows an edit left on lines [from] to [to] (and one each side, which it may have joined to them, or
     * parted from), chained again and wrapped again as they now stand: in place where they chain as before.
     */
    private fun relay(from: Int, to: Int) {
        var first = firstEndingFrom(from) - 1
        var last = rowFrom(to) + 1
        first = first.coerceAtLeast(0)
        last = last.coerceAtMost(rows.size - 1)
        if (first > last) return
        val folds = ArrayList<Fold>()
        for (k in first..last) folds.addAll(rows[k].chain)
        val again = chained(folds)
        val same = again.size == last - first + 1 && again.indices.all { again[it].chain.contentEquals(rows[first + it].chain) }
        if (same) {
            for (k in first..last) {
                wrap(rows[k])
                setHides(k, hiddenBy(rows[k]))
            }
            return
        }
        for (row in again) wrap(row)
        rows = rows.copyOfRange(0, first) + again + rows.copyOfRange(last + 1, rows.size)
        hides = IntArray(rows.size) { k -> if (k < first) hides[k] else if (k < first + again.size) hiddenBy(rows[k]) else hides[k - again.size + (last - first + 1)] }
        tree = summed(hides)
    }

    /** The first folded row ending on [line] or after it. */
    private fun firstEndingFrom(line: Int): Int {
        var low = 0
        var high = rows.size
        while (low < high) {
            val middle = (low + high) ushr 1
            if (rows[middle].lastLine < line) low = middle + 1 else high = middle
        }
        return low
    }

    /** The last folded row beginning on [line] or before it, or -1. */
    private fun rowFrom(line: Int): Int {
        var low = 0
        var high = rows.size
        while (low < high) {
            val middle = (low + high) ushr 1
            if (rows[middle].line <= line) low = middle + 1 else high = middle
        }
        return low - 1
    }

    /**
     * [row]'s breaks where [base] wraps: its text as it shows (tabs as the spaces they take on their own line, each
     * placeholder as so many cells) broken at the base's width as a line of it would be, no break inside a placeholder.
     */
    private fun wrap(row: FoldedRow) {
        val wrapping = base as? WrapRows ?: return
        val shown = StringBuilder()
        val placeholders = ArrayList<IntRange>()
        for (piece in row.pieces) {
            val text = buffer.line(piece.line)
            for (column in piece.from until piece.to) {
                val c = text[column]
                if (c == '\t') repeat(CodeActions.visualColumn(text, column + 1) - CodeActions.visualColumn(text, column)) { shown.append(' ') } else shown.append(c)
            }
            piece.fold?.let { fold ->
                placeholders += shown.length until shown.length + fold.placeholder.length
                // As letters, which no row breaks inside.
                repeat(fold.placeholder.length) { shown.append('x') }
            }
        }
        val indent = base.indent(row.line)
        // A break inside a placeholder moves to its start, the whole placeholder going to the next row.
        row.breaks = WrapRows.wrap(shown.toString(), wrapping.width, indent)
            .map { at -> placeholders.firstOrNull { at > it.first && at <= it.last }?.first ?: at }
            .filter { it > 0 }.distinct().toIntArray()
        row.indent = indent
    }

    /** The folded row [line] begins, if one does. */
    fun folded(line: Int): FoldedRow? {
        ensure()
        if (through) return null
        val k = rowFrom(line)
        return if (k >= 0 && rows[k].line == line) rows[k] else null
    }

    /** The folded row [line] is part of, if it is. */
    fun foldedOf(line: Int): FoldedRow? {
        ensure()
        if (through) return null
        val k = rowFrom(line)
        return if (k >= 0 && line <= rows[k].lastLine) rows[k] else null
    }

    override fun hidden(line: Int): Boolean {
        ensure()
        if (through) return false
        val k = rowFrom(line)
        return k >= 0 && line > rows[k].line && line <= rows[k].lastLine
    }

    override val total: Int get() = ensure().let { if (through) base.total else base.total - hiddenBefore(rows.size) }

    override fun rowOf(line: Int): Int {
        ensure()
        if (through) return base.rowOf(line)
        val k = rowFrom(line)
        if (k < 0) return base.rowOf(line)
        if (line <= rows[k].lastLine) return shownAt(k)
        return (if (line < buffer.lineCount) base.rowOf(line) else base.total) - hiddenAfter(k)
    }

    override fun lineAt(row: Int): Int {
        ensure()
        if (through) return base.lineAt(row)
        // The last folded row showing at [row] or before it.
        var low = 0
        var high = rows.size
        while (low < high) {
            val middle = (low + high) ushr 1
            if (shownAt(middle) <= row) low = middle + 1 else high = middle
        }
        val k = low - 1
        if (k < 0) return base.lineAt(row)
        if (row < shownAt(k) + 1 + rows[k].breaks.size) return rows[k].line
        return base.lineAt(row + hiddenAfter(k))
    }

    override fun breaks(line: Int): IntArray = if (foldedOf(line) != null) NONE else base.breaks(line)

    override fun indent(line: Int): Int = base.indent(line)

    override fun segmentOf(place: Place): Int = foldedOf(place.line)?.let { it.segmentOf(cellsOn(it, place)) } ?: super.segmentOf(place)

    /** The cells [place] stands from its folded row's start: the text before it and each placeholder as so many cells. */
    fun cellsOn(row: FoldedRow, place: Place): Int {
        var cells = 0
        for (piece in row.pieces) {
            val text = buffer.line(piece.line)
            if (place.line == piece.line && place.column >= piece.from && place.column <= piece.to) {
                return cells + CodeActions.visualColumn(text, place.column) - CodeActions.visualColumn(text, piece.from)
            }
            cells += CodeActions.visualColumn(text, piece.to) - CodeActions.visualColumn(text, piece.from)
            piece.fold?.let { cells += it.placeholder.length }
        }
        return cells
    }

    /** The place on [row] nearest [x] cells from its start; on a placeholder, before or after it by the nearer side. */
    private fun placeOn(row: FoldedRow, x: Int): Place {
        var cells = 0
        for (piece in row.pieces) {
            val text = buffer.line(piece.line)
            val width = CodeActions.visualColumn(text, piece.to) - CodeActions.visualColumn(text, piece.from)
            if (x <= cells + width || piece.fold == null) {
                val column = CodeActions.columnAt(text, CodeActions.visualColumn(text, piece.from) + max0(x - cells))
                return Place(piece.line, column.coerceIn(piece.from, piece.to))
            }
            cells += width
            val fold = piece.fold
            if (x < cells + fold.placeholder.length) return if (x - cells < fold.placeholder.length / 2.0) fold.start else fold.end
            cells += fold.placeholder.length
        }
        return row.pieces.last().let { Place(it.line, it.to) }
    }

    private fun max0(v: Int) = if (v < 0) 0 else v

    override fun xOf(buffer: TextBuffer, place: Place): Int = foldedOf(place.line)?.let { row ->
        val cells = cellsOn(row, place)
        val segment = row.segmentOf(cells)
        cells - row.segmentStart(segment) + if (segment > 0) row.indent else 0
    } ?: super.xOf(buffer, place)

    override fun step(buffer: TextBuffer, place: Place, rows: Int, x: Int): Place {
        val target = rowOf(place.line) + segmentOf(place) + rows
        if (target < 0) return Place.START
        if (target >= total) return buffer.end
        val line = lineAt(target)
        folded(line)?.let { row ->
            val segment = target - rowOf(line)
            return placeOn(row, row.segmentStart(segment) + max0(x - if (segment > 0) row.indent else 0))
        }
        return super.step(buffer, place, rows, x)
    }

    override fun home(buffer: TextBuffer, place: Place): Place {
        val row = foldedOf(place.line) ?: return super.home(buffer, place)
        val code = buffer.line(row.line).takeWhile { it == ' ' || it == '\t' }.length
        return Place(row.line, if (place.line == row.line && place.column == code) 0 else code)
    }

    override fun end(buffer: TextBuffer, place: Place): Place {
        val row = foldedOf(place.line) ?: return super.end(buffer, place)
        return row.pieces.last().let { Place(it.line, it.to) }
    }

    /** Left and right step over a collapsed fold as over one character: from its start to its end, and back. */
    override fun horizontal(buffer: TextBuffer, place: Place, right: Boolean, word: Boolean): Place? {
        val row = foldedOf(place.line) ?: return null
        for (piece in row.pieces) {
            val fold = piece.fold ?: continue
            if (right && place == fold.start) return fold.end
            if (!right && place == fold.end) return fold.start
        }
        return null
    }

    private companion object {
        val NONE = IntArray(0)
        val EMPTY_ROWS = emptyArray<FoldedRow>()
        val EMPTY_TREE = IntArray(1)
    }
}
