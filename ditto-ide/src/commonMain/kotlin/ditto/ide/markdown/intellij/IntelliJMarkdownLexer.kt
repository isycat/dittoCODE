package ditto.ide.markdown.intellij

import ditto.ide.code.Lexer
import ditto.ide.code.LineTokens
import ditto.ide.code.TextBuffer

/**
 * Markdown coloured as IntelliJ IDEA colours it ([IntelliJMarkdown]), as a line lexer for the code editor. IntelliJ's
 * Markdown highlighting is document-wide (one parse per change), so this parses the whole buffer when it changed and
 * hands out each line's spans. A line's state is its index plus a hash of every span from that line to the end, so
 * the highlighter stops re-reading exactly where the colouring is unchanged; [documentWide] makes it start at line 0,
 * since a change can recolour lines before it (a setext underline, a link definition).
 */
internal class IntelliJMarkdownLexer(private val buffer: TextBuffer) : Lexer {
    /** A line's state: its index, and the hash of the spans from it to the end. */
    data class State(val line: Int, val rest: Int)

    private var revision = -1L
    private var lines: Array<IntArray> = emptyArray()
    private var rests = IntArray(1)

    override val documentWide: Boolean get() = true

    override val start: Any
        get() {
            ensure()
            return State(0, rests[0])
        }

    override fun line(line: String, state: Any, out: LineTokens): Any {
        ensure()
        val index = (state as State).line
        val tokens = lines.getOrNull(index)
        if (tokens != null) {
            var i = 0
            while (i < tokens.size) {
                out.add(tokens[i], tokens[i + 1], tokens[i + 2])
                i += 3
            }
        }
        return State(index + 1, rests.getOrElse(index + 1) { 0 })
    }

    // The last parse: its text, spans and top-level blocks.
    private var text: String? = null
    private var reading: IntelliJMarkdown.Reading? = null

    /** How many times the whole text was parsed (for tests). */
    internal var wholeParses = 0
        private set

    /** The spans of the buffer's text as last parsed. */
    internal val spans: List<IntelliJMarkdown.Span> get() = reading?.spans.orEmpty()

    /**
     * Parses [now]: only the top-level blocks around the changed range when an earlier parse exists, else the whole.
     * The region runs from the block before the first changed one to the block after the last, widened until both
     * ends are blank lines, and past a trailing block that can continue (a list, an unclosed fence, HTML).
     */
    private fun parse(now: String): IntelliJMarkdown.Reading {
        val old = text
        val before = reading
        changedFrom = 0
        changedTo = now.length
        if (old == null || before == null || before.blocks.isEmpty()) {
            wholeParses++
            return IntelliJMarkdown.read(now)
        }
        val limit = minOf(old.length, now.length)
        var prefix = 0
        while (prefix < limit && old[prefix] == now[prefix]) prefix++
        var suffix = 0
        while (suffix < limit - prefix && old[old.length - 1 - suffix] == now[now.length - 1 - suffix]) suffix++
        val oldEnd = old.length - suffix
        val delta = now.length - old.length
        val blocks = before.blocks
        fun blankBefore(at: Int): Boolean {
            var i = at - 1
            if (i < 0) return true
            if (old[i] != '\n') return false
            i--
            while (i >= 0 && (old[i] == ' ' || old[i] == '\t')) i--
            return i < 0 || old[i] == '\n'
        }
        fun blankAfter(at: Int): Boolean {
            var i = at
            while (i < old.length && (old[i] == ' ' || old[i] == '\t')) i++
            if (i >= old.length) return true
            if (old[i] != '\n') return false
            i++
            while (i < old.length && (old[i] == ' ' || old[i] == '\t')) i++
            return i >= old.length || old[i] == '\n'
        }
        val first = blocks.indexOfFirst { it.end >= prefix - 1 }.let { if (it < 0) blocks.size else it }
        val last = blocks.indexOfLast { it.start <= oldEnd + 1 }
        var a = (minOf(first, last + 1) - 1).coerceIn(0, blocks.lastIndex)
        var b = (maxOf(last, first - 1) + 1).coerceIn(0, blocks.lastIndex)
        // A region must not start with a line front matter could open (only recognised at the text's start).
        fun delimiterAt(at: Int): Boolean {
            val lineEnd = old.indexOf('\n', at).let { if (it < 0) old.length else it }
            val line = old.substring(at, lineEnd)
            return line.length >= 3 && (line.all { it == '-' } || line.all { it == '+' })
        }
        while (a > 0 && (!blankBefore(blocks[a].start) || blocks[a - 1].open || delimiterAt(blocks[a].start))) a--
        repeat(4) {
            while (b < blocks.lastIndex && (!blankAfter(blocks[b].end) || blocks[b].open)) b++
            val start = if (a == 0) 0 else blocks[a].start
            val end = if (b == blocks.lastIndex) old.length else blocks[b].end
            if (start > prefix || end < oldEnd) {
                wholeParses++
                return IntelliJMarkdown.read(now)
            }
            val region = IntelliJMarkdown.read(now.substring(start, end + delta))
            if (region.blocks.lastOrNull()?.open == true && b < blocks.lastIndex) {
                b++
                return@repeat
            }
            val spans = ArrayList<IntelliJMarkdown.Span>(before.spans.size + 16)
            for (span in before.spans) if (span.end <= start) spans += span
            for (span in region.spans) spans += IntelliJMarkdown.Span(span.start + start, span.end + start, span.key)
            for (span in before.spans) if (span.start >= end) spans += IntelliJMarkdown.Span(span.start + delta, span.end + delta, span.key)
            val kept = ArrayList<IntelliJMarkdown.Block>(blocks.size + 4)
            for (index in 0 until a) kept += blocks[index]
            for (block in region.blocks) kept += IntelliJMarkdown.Block(block.start + start, block.end + start, block.open)
            for (index in b + 1..blocks.lastIndex) kept += IntelliJMarkdown.Block(blocks[index].start + delta, blocks[index].end + delta, blocks[index].open)
            changedFrom = start
            changedTo = end + delta
            return IntelliJMarkdown.Reading(spans, kept)
        }
        wholeParses++
        return IntelliJMarkdown.read(now)
    }

    // The range of the text the last parse changed, in its offsets.
    private var changedFrom = 0
    private var changedTo = 0
    private var hashes = IntArray(0)

    /**
     * Parses the buffer if it changed since the last parse, and splits the spans by line: lines outside the changed
     * range keep their arrays (moved by the change in line count), the rest are split anew.
     */
    private fun ensure() {
        if (revision == buffer.revision) return
        val text = buffer.text
        val oldLines = lines
        val oldHashes = hashes
        val read = parse(text)
        this.text = text
        reading = read
        val spans = read.spans
        val count = buffer.lineCount
        val starts = IntArray(count + 1)
        var at = 0
        for (i in 0 until count) {
            starts[i] = at
            at += buffer.lineLength(i) + 1
        }
        starts[count] = at
        fun lineOf(offset: Int): Int {
            var low = 0
            var high = count - 1
            while (low < high) {
                val mid = (low + high + 1) ushr 1
                if (starts[mid] <= offset) low = mid else high = mid - 1
            }
            return low
        }
        val reuse = oldLines.isNotEmpty() && !(changedFrom == 0 && changedTo == text.length)
        val first = if (reuse) lineOf(changedFrom) else 0
        val last = if (reuse) lineOf(changedTo) else count - 1
        val shift = count - oldLines.size
        val next = arrayOfNulls<IntArray>(count)
        val nextHashes = IntArray(count)
        if (reuse) {
            for (i in 0 until first) {
                next[i] = oldLines[i]
                nextHashes[i] = oldHashes[i]
            }
            for (i in last + 1 until count) {
                next[i] = oldLines[i - shift]
                nextHashes[i] = oldHashes[i - shift]
            }
        }
        // Split the spans that reach the lines being rebuilt.
        val builders = Array(last - first + 1) { IntArrayBuilder() }
        val regionStart = starts[first]
        val regionEnd = starts[last] + buffer.lineLength(last)
        var low = 0
        var high = spans.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (spans[mid].end <= regionStart) low = mid + 1 else high = mid
        }
        var line = first
        for (index in low until spans.size) {
            val span = spans[index]
            if (span.start > regionEnd) break
            while (line + 1 <= last && starts[line + 1] <= span.start) line++
            var l = line
            while (l <= last && starts[l] < span.end) {
                val lineEnd = starts[l] + buffer.lineLength(l)
                val from = maxOf(span.start, starts[l])
                val to = minOf(span.end, lineEnd)
                if (to > from) builders[l - first].add(from - starts[l], to - starts[l], span.key.id)
                l++
            }
        }
        for (i in first..last) {
            next[i] = builders[i - first].toArray()
            nextHashes[i] = next[i]!!.contentHashCode()
        }
        @Suppress("UNCHECKED_CAST")
        lines = next as Array<IntArray>
        hashes = nextHashes
        rests = IntArray(count + 1)
        for (i in count - 1 downTo 0) rests[i] = 31 * rests[i + 1] + nextHashes[i]
        revision = buffer.revision
    }

    private class IntArrayBuilder {
        private var data = IntArray(0)
        private var size = 0

        fun add(start: Int, end: Int, code: Int) {
            if (size + 3 > data.size) data = data.copyOf(maxOf(12, data.size * 2))
            data[size++] = start
            data[size++] = end
            data[size++] = code
        }

        fun toArray(): IntArray = data.copyOf(size)
    }
}
