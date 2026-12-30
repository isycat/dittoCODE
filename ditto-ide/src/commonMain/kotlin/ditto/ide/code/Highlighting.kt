package ditto.ide.code

import kotlin.concurrent.Volatile
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized

/**
 * A kind of text a theme colours, named as JetBrains IDEs name theirs, so their schemes import as they are: a
 * language's own (`KOTLIN_KEYWORD`) falls back to a general one (`DEFAULT_KEYWORD`) where a theme says nothing of it.
 * Keys are made once each ([of]) and compared by identity; each has a small [id] that styles are looked up by.
 */
class HighlightKey private constructor(val name: String, val fallback: HighlightKey?, val id: Int, val layers: List<HighlightKey>? = null, val stacked: Boolean = false) {
    override fun toString(): String = name

    companion object {
        private val byName = SharedMap<String, HighlightKey>()
        private val lock = SynchronizedObject()

        // Keys by id, grown under the lock into a new array each time, so reading one takes no lock.
        @Volatile
        private var keys = arrayOfNulls<HighlightKey>(256)

        @Volatile
        private var made = 0

        private fun make(name: String, fallback: HighlightKey?, layers: List<HighlightKey>? = null, stacked: Boolean = false): HighlightKey {
            val key = HighlightKey(name, fallback, made, layers, stacked)
            if (made == keys.size) keys = keys.copyOf(made * 2)
            keys[made] = key
            made++
            return key
        }

        /** The key [name], made with [fallback] the first time it is asked for. */
        fun of(name: String, fallback: HighlightKey? = null): HighlightKey = byName[name] ?: synchronized(lock) {
            byName.getOrPut(name) { make(name, fallback) }
        }

        /**
         * Text of several kinds at once, as JetBrains layers a KDoc tag over its comment, or what analysis finds over what
         * the lexer read: each layer's colours over those beneath it.
         */
        fun layered(vararg layers: HighlightKey): HighlightKey {
            val name = layers.joinToString("+") { it.name }
            return byName[name] ?: synchronized(lock) {
                byName.getOrPut(name) { make(name, null, layers.toList()) }
            }
        }

        /**
         * Highlights painted over each other in the editor, as IntelliJ's IterationState combines them: for each
         * attribute, the topmost layer that sets it, and the topmost non-plain font style (not combined).
         */
        fun stacked(vararg layers: HighlightKey): HighlightKey {
            val name = layers.joinToString("/") { it.name }
            return byName[name] ?: synchronized(lock) {
                byName.getOrPut(name) { make(name, null, layers.toList(), stacked = true) }
            }
        }

        /** The key named [name], if one was made. */
        fun named(name: String): HighlightKey? = byName[name]

        /** The key whose [id] is [id]. */
        fun byId(id: Int): HighlightKey = keys[id]!!

        /** How many keys there are, so styles can be held in an array by id. */
        val count: Int get() = made
    }
}

/** Where a lexer writes the coloured spans of one line, in order: each from [start] to just before [end], of [key]. */
class LineTokens {
    var data = IntArray(48)
        private set
    var size = 0
        private set

    fun add(start: Int, end: Int, key: HighlightKey) = add(start, end, key.id)

    /** A span of [code]: a key's id, or what a [StyledLexer] styles spans by. */
    fun add(start: Int, end: Int, code: Int) {
        if (end <= start) return
        if (size > 0 && data[size - 1] == code && data[size - 2] == start) {
            data[size - 2] = end
            return
        }
        if (size + 3 > data.size) data = data.copyOf(data.size * 2)
        data[size] = start
        data[size + 1] = end
        data[size + 2] = code
        size += 3
    }

    fun clear() {
        size = 0
    }

    /** What was written, as `[start, end, key]` triples, kept. */
    fun toArray(): IntArray = data.copyOf(size)
}

/**
 * Reads code line by line, as code editors do so a key typed re-reads one line rather than the file: each line is read
 * from the state the line before left ([start] for the first), giving its coloured spans and the state the next begins
 * in. States are compared with `equals`: where a line re-read ends as it did before, the lines after it stand as they
 * were. A lexer keeps nothing between lines but what its state says.
 */
interface Lexer {
    val start: Any

    /** Whether a change can recolour lines before it (a lexer that reads the whole document): reading restarts at line 0. */
    val documentWide: Boolean get() = false

    /**
     * Whether [line] may be called on two threads at once, as a lexer that keeps nothing but its locals and immutable
     * states may: a very long line is then read on a thread of its own while the view draws on, as VS Code tokenizes
     * off its interface's thread. A lexer that keeps anything between calls says false, and every line is read where it
     * is asked for.
     */
    val concurrent: Boolean get() = false

    /**
     * Whether a very long line that changed may be read again on a thread of its own, the view showing its colours from
     * before the change meanwhile: for a lexer whose [line] may be called from any thread, but reads one line at a
     * time, as a TextMate grammar does. Lines never read before are read where they are asked for.
     */
    val rereadsApart: Boolean get() = concurrent

    /** Reads [line], begun in [state], writing its spans to [out]; returns the state the next line begins in. */
    fun line(line: String, state: Any, out: LineTokens): Any
}

/**
 * A lexer that styles its spans itself rather than through a theme's kinds of text, as a TextMate grammar read under a
 * VS Code theme does: each span's code is what [style] takes.
 */
interface StyledLexer : Lexer {
    fun style(code: Int): TokenStyle

    /** Whether a span is a comment's or a string's, where brackets do not pair. */
    fun quiet(code: Int): Boolean

    /** Whether a span is a string's. */
    fun string(code: Int): Boolean

    /** [code] with the semantic token class [semanticClass]'s style laid over it ([SemanticTokenClasses]); [code] where this lexer lays none. */
    fun over(code: Int, semanticClass: Int): Int = code
}

/**
 * [spans] (`[start, end, code]` triples) as they stand once columns [from] to [to] of their line became [from] to [end]:
 * those after the edit moved by what it added or took away, one it falls in or ends at growing or shrinking with it,
 * and one it took away left empty, so each keeps its index.
 */
internal fun movedSpans(spans: IntArray, from: Int, to: Int, end: Int): IntArray {
    val out = spans.copyOf()
    for (i in out.indices step 3) {
        val start = if (out[i] >= to) out[i] - to + end else minOf(out[i], from)
        out[i] = start
        out[i + 1] = maxOf(start, if (out[i + 1] >= to) out[i + 1] - to + end else minOf(out[i + 1], from))
    }
    return out
}

/**
 * The coloured spans of each line of [buffer], as [lexer] reads them, worked out as they are asked for and kept: a change
 * re-reads only from its line on, and only as far as the states lines begin in come out otherwise than they did; past
 * there, the lines read before the change stand without being looked at again.
 */
class Highlighter(private val buffer: TextBuffer, val lexer: Lexer) : AutoCloseable {
    // What is kept of each line, in chunks that hold values only where lines have them (LineTable): its spans, the
    // states it begins and ends in, what it showed before a change (shown until it is read again), the marks over it,
    // and its spans merged with them, with the lexed spans they were merged from.
    private val table = LineTable(COLUMNS).also { it.insert(0, buffer.lineCount) }

    /** One of [table]'s columns, read and set by line. */
    private inner class Column<T : Any>(private val column: Int) {
        @Suppress("UNCHECKED_CAST")
        operator fun get(line: Int): T? = table[column, line] as T?

        operator fun set(line: Int, value: T?) {
            table[column, line] = value
        }

        fun clear() = table.clear(column)

        fun clear(from: Int, to: Int) = table.clear(column, from, to)
    }

    private val tokens = Column<IntArray>(TOKENS)
    private val begins = Column<Any>(BEGINS)
    private val ends = Column<Any>(ENDS)
    private val stale = Column<IntArray>(STALE)

    /** Lines before this one stand as their text and the lines before them say. */
    private var clean = 0

    /**
     * Lines from [stableFrom] to just before [stableTo] were read, before the last change, from states that followed one
     * another: once reading reaches the first of them in the state it was read in, all of them stand.
     */
    private var stableFrom = 0
    private var stableTo = 0

    private val scratch = LineTokens()

    /** Counts the lines read, for tests and measures. */
    var linesRead = 0L
        private set

    /** What the lexer threw last, where a line would not read; the line then shows plain. */
    var failure: Throwable? = null
        private set

    private val subscription = buffer.listen(::changed)

    /**
     * Line [index]'s spans, as `[start, end, code]` triples, read as far as [budgetNanos] allows: a line not reached in
     * time shows what it last had, or nothing, and [caughtUp] says reading has more to do, as VS Code colours a huge
     * file a slice at a time without holding the interface. Where [guess], a line not reached shows colours guessed
     * ([guessed]), as a view drawing it wants; else nothing, so a reader of many lines (spelling) costs no reading.
     * With no budget at all such a view reads nothing here: it has read what shows ([readUpTo]) for as long as a frame
     * allows, and a few lines more for each line it draws would hold every frame while a huge file is caught up with.
     */
    fun tokens(index: Int, budgetNanos: Long = DEFAULT_BUDGET, guess: Boolean = false): IntArray {
        if (index in 0 until table.size) table.touch(index, ++used)
        val reads = !guess || budgetNanos > 0 || index < clean
        if (!reads && index > wanted) wanted = minOf(index, buffer.lineCount - 1)
        val lexed = if (reads && readUpTo(index, nanoTime() + budgetNanos)) read(index) ?: EMPTY else stale[index] ?: tokens[index] ?: if (guess) guessed(index) else EMPTY
        val kept = merged[index]
        if (kept != null && mergedFrom[index] === lexed) return kept
        val styled = lexer as? StyledLexer
        // Under a lexer that styles its own spans, the marks are semantic token classes, laid over by the lexer itself.
        val marked = if (styled != null) marks[index] ?: return lexed
        else stack(stack(stack(marks[index], overlay[index]), searched[index]), linked?.takeIf { it.first == index }?.second) ?: return lexed
        return merge(lexed, marked, styled).also {
            merged[index] = it
            mergedFrom[index] = lexed
        }
    }

    /** Line [index]'s already-read lexer spans, without lexing unread lines, raising [wanted], or merging overlays. */
    internal fun lexedTokens(index: Int): IntArray {
        if (index !in 0 until table.size) return EMPTY
        if (index < clean) {
            table.touch(index, ++used)
            return read(index) ?: EMPTY
        }
        return stale[index] ?: tokens[index] ?: EMPTY
    }

    // Marks an analysis puts over the lexer's spans, by line, as `[start, end, key]` triples in the order they stack
    // (each painted over those before it), and each line's spans merged with them, with the lexed spans they were merged from.
    private val marks = Column<IntArray>(MARKS)
    private val merged = Column<IntArray>(MERGED)
    private val mergedFrom = Column<IntArray>(MERGED_FROM)

    /**
     * Paints [lineMarks] over the lexer's spans, replacing marks given before: for each line, `[start, end, key id]`
     * triples in columns of the line, each painted over those before it, as IntelliJ's analysis paints over its lexer.
     * The marks move with the text as it is edited; a line changed across its marks loses those, until marks are
     * given again.
     */
    fun mark(lineMarks: List<IntArray?>) {
        marks.clear()
        merged.clear()
        mergedFrom.clear()
        for (line in 0 until minOf(lineMarks.size, buffer.lineCount)) marks[line] = lineMarks[line]?.takeIf { it.isNotEmpty() }
        marksVersion++
    }

    // Marks over all the others, by line, as IntelliJ's element-under-caret layer lies over its errors: dropped at any edit.
    private var overlay = HashMap<Int, IntArray>()

    /**
     * Paints [lineMarks] (by line, `[start, end, key id]` triples) over every other mark, replacing those given before;
     * an edit takes them away, as they belong to the text they were found in.
     */
    fun overlay(lineMarks: Map<Int, IntArray>) {
        if (overlay.isEmpty() && lineMarks.isEmpty()) return
        for (line in overlay.keys + lineMarks.keys) if (line < table.size) {
            merged[line] = null
            mergedFrom[line] = null
        }
        overlay = HashMap(lineMarks)
        marksVersion++
    }

    // The find bar's matches, by line, over every other mark, as IntelliJ's search results lie over its caret's.
    private var searched = HashMap<Int, IntArray>()

    /** Paints [lineMarks] (as [overlay]'s) over every other mark: the find bar's matches. An edit takes them away. */
    fun searched(lineMarks: Map<Int, IntArray>) {
        if (searched.isEmpty() && lineMarks.isEmpty()) return
        for (line in searched.keys + lineMarks.keys) if (line < table.size) {
            merged[line] = null
            mergedFrom[line] = null
        }
        searched = HashMap(lineMarks)
        marksVersion++
    }

    // The name a Ctrl+click goes from, on its line, as `[start, end, key id]`: over every other mark, as IntelliJ's
    // hyperlink layer lies over its search results.
    private var linked: Pair<Int, IntArray>? = null

    /** Paints [key] over columns [start] to [end] of [line] alone, over every other mark; null takes it away. An edit takes it away. */
    fun link(line: Int, start: Int, end: Int, key: HighlightKey?) {
        val wanted = key?.let { line to intArrayOf(start, end, it.id) }
        val was = linked
        if (was?.first == wanted?.first && was?.second.contentEquals(wanted?.second)) return
        for (changed in listOfNotNull(was?.first, wanted?.first)) if (changed < table.size) {
            merged[changed] = null
            mergedFrom[changed] = null
        }
        linked = wanted
        marksVersion++
    }

    private fun stack(under: IntArray?, over: IntArray?): IntArray? = if (under == null) over else if (over == null) under else under + over

    /** Counts the times marks were given, so views know to redraw. */
    var marksVersion = 0
        private set

    /** The marks over all the others ([overlay]'s) as they stand: for a highlighter that takes this one's place. */
    fun overlaid(): Map<Int, IntArray> = HashMap(overlay)

    /** The marks as they stand now, moved with the edits since they were given: for a highlighter that takes this one's place. */
    fun marks(): List<IntArray?> = List(buffer.lineCount) { marks[it] }

    private val stacks = HashMap<List<Int>, HighlightKey>()
    private val mergeOut = LineTokens()
    private val mergeIds = ArrayList<Int>(4)

    /**
     * The lexer's spans with the marks over them: each run between edges takes the lexer's key and the marks over it,
     * stacked. One pass over the edges in order, the lexer's spans (in order, apart) and the marks (by start) taken as
     * the edges reach them, so a long line's many spans merge in time with their number.
     */
    private fun merge(lexed: IntArray, marked: IntArray, styled: StyledLexer? = null): IntArray {
        val marks = marked.size / 3
        val edges = IntArray(lexed.size / 3 * 2 + marks * 2)
        var e = 0
        for (i in lexed.indices step 3) { edges[e++] = lexed[i]; edges[e++] = lexed[i + 1] }
        for (i in marked.indices step 3) { edges[e++] = marked[i]; edges[e++] = marked[i + 1] }
        edges.sort()
        // Marks ordered by start offset (tie-broken by index), without boxing.
        val byStart = IntArray(marks) { it }
        if (marks <= 32) {
            for (i in 1 until marks) {
                val m = byStart[i]
                val s = marked[m * 3]
                var j = i - 1
                while (j >= 0 && marked[byStart[j] * 3] > s) {
                    byStart[j + 1] = byStart[j]
                    j--
                }
                byStart[j + 1] = m
            }
        } else {
            val packed = LongArray(marks) { (marked[it * 3].toLong() shl 32) or (it.toLong() and 0xFFFF_FFFFL) }
            packed.sort()
            for (i in 0 until marks) byStart[i] = packed[i].toInt()
        }
        // Active marks covering the current run, kept sorted by mark index so they stack in creation order.
        val over = IntArray(marks)
        var overSize = 0
        var nextMark = 0
        var span = 0
        val out = mergeOut
        out.clear()
        val ids = mergeIds
        var from = -1
        for (k in 0 until e) {
            val edge = edges[k]
            if (edge == from) continue
            if (from >= 0) {
                while (span < lexed.size && lexed[span + 1] <= from) span += 3
                val lexer = if (span < lexed.size && lexed[span] <= from) lexed[span + 2] else -1
                while (nextMark < marks && marked[byStart[nextMark] * 3] <= from) {
                    val m = byStart[nextMark++]
                    var pos = overSize
                    while (pos > 0 && over[pos - 1] > m) {
                        over[pos] = over[pos - 1]
                        pos--
                    }
                    over[pos] = m
                    overSize++
                }
                if (overSize > 0) {
                    var w = 0
                    for (r in 0 until overSize) {
                        val m = over[r]
                        if (marked[m * 3 + 1] > from) over[w++] = m
                    }
                    overSize = w
                }
                if (styled != null) {
                    // The lexer's span with each semantic class over it laid on in turn; where it gave none, plain text's (0).
                    var code = if (lexer >= 0) lexer else 0
                    for (r in 0 until overSize) code = styled.over(code, marked[over[r] * 3 + 2])
                    if (lexer >= 0 || overSize > 0) out.add(from, edge, code)
                    from = edge
                    continue
                }
                val code = if (overSize == 0) {
                    lexer
                } else {
                    ids.clear()
                    // The lexer's key first, under the marks: where it gave none, plain text's, as every character of
                    // IntelliJ's has a lexer's token.
                    ids.add(if (lexer >= 0) lexer else DefaultKeys.TEXT.id)
                    for (r in 0 until overSize) ids.add(marked[over[r] * 3 + 2])
                    (stacks[ids] ?: HighlightKey.stacked(*Array(ids.size) { HighlightKey.byId(ids[it]) }).also { stacks[ArrayList(ids)] = it }).id
                }
                if (code >= 0) out.add(from, edge, code)
            }
            from = edge
        }
        return out.toArray()
    }

    /** The state line [index] begins in. */
    fun stateAt(index: Int): Any {
        if (index == 0) return lexer.start
        readUpTo(index - 1)
        if (ends[index - 1] == null) read(index - 1)
        return ends[index - 1]!!
    }

    /** Whether every line asked for has been read since the last change. */
    val caughtUp: Boolean get() = wanted < clean

    /** The first line not yet read from the start since the last change. */
    val cleanLine: Int get() = clean

    // The furthest line asked for, which reading goes on towards while it has not caught up.
    private var wanted = -1

    /** Reads every line up to [index] that needs it, until [deadline] (a [System.nanoTime]); whether it got there. */
    fun readUpTo(index: Int, deadline: Long = Long.MAX_VALUE): Boolean {
        val last = minOf(index, buffer.lineCount - 1)
        if (last > wanted) wanted = last
        if (last < clean) return true
        // The line reading goes on from may have let go of its end state ([letGo]): read again.
        if (clean > 0 && ends[clean - 1] == null) read(clean - 1)
        val keepFrom = if (lexer.documentWide) 0 else maxOf(0, last - KEEP_NEAR)
        var state: Any = if (clean == 0) lexer.start else ends[clean - 1]!!
        var i = clean
        var drained = 0
        while (i <= last) {
            val kept = tokens[i]
            if (kept != null && begins[i] == state) {
                // Past the change, the lines read before it stand as they were: no need to look at each.
                if (i >= stableFrom && i < stableTo && stableTo - 1 <= last && ends[stableTo - 1] != null) {
                    i = stableTo
                    state = ends[i - 1]!!
                    continue
                }
                state = ends[i]!!
                i++
                continue
            }
            // Many lines to read, by a lexer that may read away from the view: read on the long lines' thread, from
            // a copy-on-write snapshot, each taken as it is read without slicing or comparing buffer lines on the UI thread.
            if (deadline != Long.MAX_VALUE && (lexer.concurrent || lexer.rereadsApart) && !lexer.documentWide) {
                val run = run
                val k = if (run == null) -1 else i - run.first
                if (run != null && k >= 0 && k < run.count && (if (k == 0) run.begin else run.ends[k - 1]) == state) {
                    if (k >= run.done) {
                        if (i > 0 && ends[i - 1] == null) ends[i - 1] = state
                        clean = i
                        return false
                    }
                    if ((++drained and 255) == 0 && nanoTime() > deadline) {
                        if (i > 0 && ends[i - 1] == null) ends[i - 1] = state
                        clean = i
                        return false
                    }
                    run.thrown?.let { failure = it }
                    val was = ends[i]
                    val end = run.ends[k]!!
                    val runTokens = run.tokens[k]
                    if (runTokens != null) {
                        tokens[i] = runTokens
                        stale[i] = null
                        begins[i] = state
                        ends[i] = end
                    } else {
                        if (kept != null) {
                            tokens[i] = null
                            begins[i] = null
                            merged[i] = null
                            mergedFrom[i] = null
                        }
                        stale[i] = null
                        if ((i + 1) % KEPT_EVERY == 0 || i == last || i == stableTo - 1) ends[i] = end else ends[i] = null
                    }
                    state = end
                    i++
                    if (k + 1 == run.count) this.run = null
                    if (was != null && was == end && i >= stableFrom && i < stableTo && stableTo - 1 <= last && ends[stableTo - 1] != null) {
                        i = stableTo
                        state = ends[i - 1]!!
                        continue
                    }
                    if (i and LET_GO_EVERY.toInt() == 0) letGo()
                    continue
                }
                val minRun = if (lexer.concurrent) RUN_LINES else RUN_APART_LINES
                if (last - i >= minRun) {
                    run?.stopped = true
                    val count = minOf(last - i + 1, RUN_MOST)
                    val runKeepFrom = maxOf(0, keepFrom - i)
                    this.run = Run(i, i, count, buffer.snapshot(), state, runKeepFrom).also { job -> LongLines.reader.execute { job.read(lexer) } }
                    if (i > 0 && ends[i - 1] == null) ends[i - 1] = state
                    clean = i
                    return false
                }
            }
            // A slow lexer stops at its deadline, the lines read so far kept.
            if ((i - clean) and 7 == 7 && nanoTime() > deadline) {
                if (i > 0 && ends[i - 1] == null) ends[i - 1] = state
                clean = i
                return false
            }
            val text = buffer.line(i)
            // A line too long to read in a frame is read on a thread of its own: until it is, it shows what it last had,
            // and so do the lines after it, as they begin where it ends. Asked for with no deadline, it is read here,
            // or waited for where its reading has begun.
            val apart = lexer.concurrent || lexer.rereadsApart && stale[i] != null
            val long = text.length > LaidLine.LONG_LINE && apart && !lexer.documentWide
            val read = if (!long) null else reading?.takeIf { it.text === text && it.begin == state }
                ?: if (deadline == Long.MAX_VALUE) {
                    // Read here: what the reading thread was given for this line stands no longer.
                    reading?.future?.cancel()
                    reading = null
                    null
                } else LongRead(text, state).also { job ->
                    reading?.future?.cancel()
                    reading = job
                    job.future = LongLines.reader.submit { job.read(lexer) }
                }
            if (read != null) {
                if (!read.done && deadline != Long.MAX_VALUE) {
                    if (i > 0 && ends[i - 1] == null) ends[i - 1] = state
                    clean = i
                    return false
                }
                read.future?.await()
                reading = null
                read.thrown?.let { failure = it }
            }
            val end = if (read != null) read.end!! else {
                scratch.clear()
                try {
                    lexer.line(text, state, scratch)
                } catch (thrown: Exception) {
                    // A line the lexer cannot read shows plain and leaves the state as it found it, rather than the view failing.
                    failure = thrown
                    scratch.clear()
                    state
                }
            }
            linesRead++
            val was = ends[i]
            val keepLine = i >= keepFrom || long || kept != null
            if (keepLine) {
                tokens[i] = read?.tokens ?: scratch.toArray()
                stale[i] = null
                begins[i] = state
                ends[i] = end
                if (linesRead and LET_GO_EVERY == 0L) letGo()
            } else {
                // Catching up far behind the requested line: keep only periodic end-state checkpoints instead of
                // allocating per-line token arrays and LineTable chunks that letGo() would immediately discard.
                stale[i] = null
                if ((i + 1) % KEPT_EVERY == 0 || i == stableTo - 1) ends[i] = end else ends[i] = null
            }
            state = end
            i++
            // A line read again that ends as it did before, where the lines after it stood: they stand still, though
            // their spans were let go of (kept only near where lines were asked for).
            if (was != null && was == end && i >= stableFrom && i < stableTo && stableTo - 1 <= last && ends[stableTo - 1] != null) {
                i = stableTo
                state = ends[i - 1]!!
            }
        }
        if (last >= 0 && ends[last] == null) ends[last] = state
        clean = last + 1
        return true
    }

    /** Counts the times lines were asked for, to stamp the chunks of the table they are in. */
    private var used = 0L

    /**
     * Line [index]'s spans, read before ([index] below [clean]): where they were let go of, read again from the
     * nearest line before it whose end state is kept, and kept again.
     */
    private fun read(index: Int): IntArray? {
        tokens[index]?.let { return it }
        if (index >= clean || lexer.documentWide) return null
        var from = index
        while (from > 0 && ends[from - 1] == null) from--
        var state: Any = if (from == 0) lexer.start else ends[from - 1]!!
        for (i in from..index) {
            val text = buffer.line(i)
            scratch.clear()
            val end = try {
                lexer.line(text, state, scratch)
            } catch (thrown: Exception) {
                failure = thrown
                scratch.clear()
                state
            }
            linesRead++
            tokens[i] = scratch.toArray()
            begins[i] = state
            ends[i] = end
            state = end
        }
        table.touch(index, ++used)
        return tokens[index]
    }

    /**
     * Keeps the spans of at most [KEPT_CHUNKS] chunks of lines, those asked for last: the others let go of theirs,
     * keeping the end state of every [KEPT_EVERY]th line (and those reading goes on from), so any line is read again
     * from at most that many lines before it. A long line's spans are kept: reading it again takes longer than a frame.
     */
    private fun letGo() {
        if (lexer.documentWide) return
        var held = 0
        for (c in 0 until table.chunkCount) if (table.holds(c, TOKENS)) held++
        while (held > KEPT_CHUNKS) {
            var oldest = -1
            for (c in 0 until table.chunkCount) if (table.holds(c, TOKENS) && (oldest < 0 || table.chunkStamp(c) < table.chunkStamp(oldest))) oldest = c
            val first = table.chunkFirst(oldest)
            val end = first + table.chunkSize(oldest)
            var long = false
            for (line in first until end) {
                if (buffer.lineLength(line) > LaidLine.LONG_LINE) {
                    long = true
                    continue
                }
                tokens[line] = null
                begins[line] = null
                merged[line] = null
                mergedFrom[line] = null
                if ((line + 1) % KEPT_EVERY != 0 && line != clean - 1 && line != stableTo - 1) ends[line] = null
            }
            if (long) {
                // Its long lines keep their spans: not looked at again until asked for.
                table.touch(first, Long.MAX_VALUE)
            } else {
                table.drop(oldest, TOKENS)
                table.drop(oldest, BEGINS)
                table.drop(oldest, MERGED)
                table.drop(oldest, MERGED_FROM)
            }
            held--
        }
    }

    /** A long line being read on [LongLines.reader]: its text, the state it begins in and, once [done], what it read. */
    private class LongRead(val text: String, val begin: Any) {
        var future: Work? = null
        var tokens: IntArray? = null
        var end: Any? = null
        var thrown: Throwable? = null

        @Volatile
        var done = false

        fun read(lexer: Lexer) {
            val out = LineTokens()
            end = try {
                lexer.line(text, begin, out)
            } catch (failed: Throwable) {
                // As on the view's thread, a line that will not read shows plain; a lexer too deep for a very long
                // line's stack too.
                thrown = failed
                out.clear()
                begin
            }
            tokens = out.toArray()
            done = true
        }
    }

    private var reading: LongRead? = null

    /**
     * [count] lines from [first] on, read from a copy-on-write [snapshot] starting at [snapshotFirst] on
     * [LongLines.reader] from the state [begin]: each line's spans and end state, [done] of them so far; [stopped]
     * where an edit or a later run made it of no more use.
     */
    private class Run(
        var first: Int,
        private val snapshotFirst: Int,
        val count: Int,
        private val snapshot: List<String>,
        val begin: Any,
        private val keepTokensFrom: Int = 0,
    ) {
        val tokens = arrayOfNulls<IntArray>(count)
        val ends = arrayOfNulls<Any>(count)
        @Volatile var thrown: Throwable? = null

        @Volatile
        var done = 0

        @Volatile
        var stopped = false

        fun read(lexer: Lexer) {
            var state = begin
            val out = LineTokens()
            for (k in 0 until count) {
                if (stopped) return
                val line = snapshot[snapshotFirst + k]
                out.clear()
                val end = try {
                    lexer.line(line, state, out)
                } catch (failed: Throwable) {
                    // As on the view's thread, a line that will not read shows plain and leaves the state as it was.
                    thrown = failed
                    out.clear()
                    state
                }
                if (k >= keepTokensFrom || line.length > LaidLine.LONG_LINE) tokens[k] = out.toArray()
                ends[k] = end
                state = end
                done = k + 1
            }
        }
    }

    private var run: Run? = null

    /** Whether a line too long to read in a frame is being read on a thread of its own. */
    val readingLongLine: Boolean get() = reading?.done == false

    /** Reads on towards the furthest line asked for, until [deadline]; whether it has caught up. */
    fun readOn(deadline: Long): Boolean = wanted < 0 || readUpTo(wanted, deadline)

    // Lines reading has not reached, as guessed ([guessed]): each line's spans and the state it ends in.
    private class Guess(val tokens: IntArray, val end: Any)
    private val guesses = HashMap<Int, Guess>()

    /**
     * Line [index], not read yet, coloured as VS Code colours the lines in view ahead of its reading
     * (TokenizerWithStateStoreAndTextModel.tokenizeHeuristically): from a state guessed by its indentation, the line
     * after a guessed one from that one's end. Reading puts the lines' own spans in their place as it reaches them,
     * so a jump to the end of a huge file shows colours at once, as VS Code's do.
     */
    private fun guessed(index: Int): IntArray {
        // A long line is read on a thread of its own, never here.
        if (lexer.documentWide || index !in 0 until buffer.lineCount || buffer.lineLength(index) > LaidLine.LONG_LINE) return EMPTY
        guesses[index]?.let { return it.tokens }
        if (guesses.size >= GUESSES) guesses.clear()
        val state = guesses[index - 1]?.end ?: guessedStart(index)
        val out = LineTokens()
        val end = try {
            lexer.line(buffer.line(index), state, out)
        } catch (failed: Throwable) {
            out.clear()
            state
        }
        return out.toArray().also { guesses[index] = Guess(it, end) }
    }

    /**
     * The state VS Code guesses line [index] begins in: going up, each line less indented than the last found, to one
     * with no indent or whose state is known; those lines read in order from that state, else from the start. Each
     * look goes up [GUESS_LOOK_BACK] lines at most, so a jump into a huge file guesses within a frame.
     */
    private fun guessedStart(index: Int): Any {
        var indent = buffer.indentOf(index)
        val relevant = ArrayList<Int>()
        var state: Any? = null
        var from = index
        while (indent > 0) {
            val i = buffer.lessIndented(from, indent, GUESS_LOOK_BACK)
            if (i < 0) break
            relevant += i
            indent = buffer.indentOf(i)
            from = i
            state = if (i < clean) begins[i] else null
            if (state != null) break
        }
        var at = state ?: lexer.start
        val out = LineTokens()
        for (line in relevant.asReversed()) {
            if (buffer.lineLength(line) > LaidLine.LONG_LINE) continue
            out.clear()
            at = try {
                lexer.line(buffer.line(line), at, out)
            } catch (failed: Throwable) {
                at
            }
        }
        return at
    }

    private fun changed(change: TextChange) {
        val first = change.start.line
        // Lines strictly above the edit keep their guessed tokens and end states: typing near the end of a huge file
        // before background catch-up finishes then re-guesses only the edited line instead of the whole viewport.
        if (guesses.isNotEmpty()) guesses.keys.removeAll { it >= first }
        val removed = change.oldEnd.line - first + 1
        val added = change.newEnd.line - first + 1
        val delta = added - removed
        val count = buffer.lineCount
        val oldCount = count - delta
        val lastOld = first + removed - 1
        val firstMarks = marks[first]
        val lastMarks = if (lastOld != first) marks[lastOld] else null
        // The lines changed show what they showed before until they are read again, as near as their lines go.
        val before = Array(removed) { tokens[first + it] ?: stale[first + it] }
        // The lines after the change move with it.
        if (delta > 0) table.insert(first + removed, delta) else if (delta < 0) table.remove(first + added, -delta)
        check(table.size == count) { "the highlighter's lines and the text's do not agree" }
        for (column in CHANGED_COLUMNS) table.clear(column, first, first + added)
        if (removed == 1 && added == 1) stale[first] = before[0]?.let { moved(it, change) }
        else for (j in 0 until added) stale[first + j] = before[minOf(j, removed - 1)]
        moveMarks(change, first, firstMarks, lastMarks)
        if (overlay.isNotEmpty() || searched.isNotEmpty() || linked != null) {
            overlay = HashMap()
            searched = HashMap()
            linked = null
            merged.clear()
            mergedFrom.clear()
            marksVersion++
        }
        // The lines read before the change and after it stand among themselves, moved with it.
        val oldClean = clean
        if (oldClean > change.oldEnd.line + 1) {
            stableFrom = change.newEnd.line + 1
            stableTo = oldClean + delta
        } else if (stableTo > first) {
            // A change inside or before what stood shrinks or moves it.
            if (stableFrom > change.oldEnd.line) {
                stableFrom += delta
                stableTo += delta
            } else {
                stableTo = minOf(stableTo, first)
            }
        }
        clean = if (lexer.documentWide) 0 else minOf(clean, first)
        wanted = minOf(wanted, count - 1)
        // A run reading lines the change touched, or after them, reads what no longer stands; one wholly after them
        // moves with them.
        run?.let { job ->
            if (first < job.first + job.count) {
                if (change.oldEnd.line < job.first) job.first += delta else {
                    job.stopped = true
                    run = null
                }
            }
        }
    }

    /** A line's [spans] moved along with [change] inside it, without those it took away. */
    private fun moved(spans: IntArray, change: TextChange): IntArray {
        val moved = movedSpans(spans, change.start.column, change.oldEnd.column, change.newEnd.column)
        val out = LineTokens()
        for (i in moved.indices step 3) out.add(moved[i], moved[i + 1], moved[i + 2])
        return out.toArray()
    }

    /**
     * Moves the marks with [change], as IntelliJ's range markers move: lines after it move with their lines; a mark
     * outside the changed text keeps its place, moved along its line by what the change added or took away; a mark the
     * change falls inside grows or shrinks with it, and text put in at a mark's start or end goes outside the mark; a
     * mark the change takes away, or splits across lines, is dropped.
     */
    private fun moveMarks(change: TextChange, first: Int, firstMarks: IntArray?, lastMarks: IntArray?) {
        val lastOld = change.oldEnd.line
        val lastNew = change.newEnd.line
        val from = change.start.column
        val to = change.oldEnd.column
        val end = change.newEnd.column
        val onFirst = LineTokens()
        val onLast = if (lastNew != first) LineTokens() else onFirst
        // Each mark's start and end, as a line (first or last) and a column after the change.
        fun move(line: IntArray?, oldLine: Int) {
            if (line == null) return
            for (i in line.indices step 3) {
                val s = line[i]
                val e = line[i + 1]
                val startOnFirst = oldLine == first && s < from
                val startColumn = when {
                    startOnFirst -> s
                    oldLine == lastOld && s >= to -> s - to + end
                    else -> end
                }
                val endColumn = when {
                    oldLine == first && e <= from -> e
                    oldLine == lastOld && e > to -> e - to + end
                    else -> from
                }
                val endLine = if (oldLine == first && e <= from) first else if (oldLine == lastOld && e > to) lastNew else first
                val startLine = if (startOnFirst) first else lastNew
                if (startLine != endLine || endColumn <= startColumn) continue
                (if (startLine == first) onFirst else onLast).add(startColumn, endColumn, line[i + 2])
            }
        }
        move(firstMarks, first)
        move(lastMarks, lastOld)
        marks[first] = onFirst.toArray().takeIf { it.isNotEmpty() }
        if (onLast !== onFirst) marks[lastNew] = onLast.toArray().takeIf { it.isNotEmpty() }
    }

    private companion object {
        val EMPTY = IntArray(0)

        // The table's columns.
        const val TOKENS = 0
        const val BEGINS = 1
        const val ENDS = 2
        const val STALE = 3
        const val MARKS = 4
        const val MERGED = 5
        const val MERGED_FROM = 6
        const val COLUMNS = 7

        /** What a change's own lines let go of: all but what they showed before. */
        val CHANGED_COLUMNS = intArrayOf(TOKENS, BEGINS, ENDS, MARKS, MERGED, MERGED_FROM)

        /** How long asking for a line may spend reading the lines before it, in nanoseconds. */
        const val DEFAULT_BUDGET = 4_000_000L

        /** How many guessed lines are kept: a few views' worth. */
        private const val GUESSES = 1024

        /** How far up a guess looks for a line less indented: about a millisecond's reading. */
        private const val GUESS_LOOK_BACK = 50_000

        /** How many lines before the requested line keep their token arrays during a long catch-up pass. */
        const val KEEP_NEAR = 4 * LineTable.CHUNK

        /** How many chunks of lines keep their spans ([letGo]), how often an end state is kept past them, and how often reading lets go. */
        const val KEPT_CHUNKS = 32
        const val KEPT_EVERY = 64
        const val LET_GO_EVERY = 4095L

        /** The fewest lines left to read that go to the long lines' thread rather than being read in the frame. */
        const val RUN_LINES = 32

        /** For [Lexer.rereadsApart] lexers (TextMate), stay synchronous across a first viewport and offload long jumps. */
        const val RUN_APART_LINES = 256

        /** The most lines one background run reads per batch from a copy-on-write snapshot. */
        const val RUN_MOST = 32_768
    }

    override fun close() {
        subscription.close()
        run?.stopped = true
        reading?.future?.cancel()
        reading = null
    }
}
