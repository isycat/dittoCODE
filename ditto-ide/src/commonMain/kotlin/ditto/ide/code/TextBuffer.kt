package ditto.ide.code

import kotlin.jvm.JvmInline
import kotlin.jvm.JvmField
import kotlin.concurrent.Volatile

/**
 * A place in text: its [line] and the [column] within it, both from 0, the column counted in UTF-16 units as Kotlin's
 * strings are. Places compare in reading order. Packed in one Long, so carets and spans cost nothing to make.
 */
@JvmInline
value class Place(private val packed: Long) : Comparable<Place> {
    constructor(line: Int, column: Int) : this((line.toLong() shl 32) or (column.toLong() and 0xFFFF_FFFFL))

    val line: Int get() = (packed ushr 32).toInt()
    val column: Int get() = packed.toInt()

    override fun compareTo(other: Place): Int = packed.compareTo(other.packed)

    override fun toString(): String = "${line + 1}:${column + 1}"

    companion object {
        val START = Place(0, 0)
    }
}

/**
 * One change to a [TextBuffer]: [removed] taken from [start] and [inserted] put there. It knows where the text it
 * touched ended before ([oldEnd]) and ends now ([newEnd]), so carets, highlighting and diagnostics move with it.
 */
class TextChange private constructor(val start: Place, private val taken: Side, private val put: Side, val oldEnd: Place, val newEnd: Place) {
    constructor(start: Place, removed: String, inserted: String) : this(start, Side(removed), Side(inserted), endOf(start, removed), endOf(start, inserted))

    /**
     * One side's text: as a string, or once [prepare]d, as its lines alone, so a change of a whole large file keeps one
     * copy of each side, not two. Its [length] is known either way.
     */
    private class Side(@Volatile var text: String?, @Volatile var lines: Array<String?>? = null, val length: Int = text!!.length) {
        // Its lines but the first and last, made into a buffer's blocks ahead ([prepare]), which a buffer takes as they are.
        @Volatile var middle: Array<TextBuffer.Block>? = null

        fun text(): String = text ?: lines!!.joinToString("\n")
        fun lines(): Array<String?> = lines ?: split(text!!).also { lines = it }
    }

    /** What it took out. Joined anew from its lines where it was [prepare]d: [removedLength] costs nothing. */
    val removed: String get() = taken.text()

    /** What it put in. Joined anew from its lines where it was [prepare]d: [insertedLength] costs nothing. */
    val inserted: String get() = put.text()

    val removedLength: Int get() = taken.length
    val insertedLength: Int get() = put.length

    /** How many lines it added, or took away when below nought. */
    val lineDelta: Int get() = newEnd.line - oldEnd.line

    /** The change that undoes this one, sharing its text as it is kept. */
    fun inverse(): TextChange = TextChange(start, put, taken, newEnd, oldEnd)

    /** [inserted] split at its line breaks. */
    fun insertedLines(): Array<String?> = put.lines()

    /**
     * Splits both sides into lines ahead, on any thread, and keeps only those: a change of a whole large file (a
     * table's column added to every record) then undoes and redoes without splitting megabytes on the interface's
     * thread, and holds each side once.
     */
    fun prepare() {
        for (side in arrayOf(taken, put)) {
            val lines = side.lines()
            if (lines.size > 2) side.middle = TextBuffer.blocksOf(lines, 1, lines.size - 1)
            side.text = null
        }
    }

    /** [insertedLines] but the first and last, as blocks made ahead; null where it was not [prepare]d. */
    internal fun insertedMiddle(): Array<TextBuffer.Block>? = put.middle

    /**
     * Where [place], in the text as it was, lies after this change: before it, it stays; after it, it moves by what was
     * put in and taken out; inside what was taken out, it goes to its start, or to the end of what was put in when
     * [after] (a caret typing at the place is left behind what it typed).
     */
    fun map(place: Place, after: Boolean = false): Place = when {
        place < start -> place
        place == start && removedLength == 0 -> if (after) newEnd else place
        place < oldEnd -> if (after) newEnd else start
        place.line == oldEnd.line -> Place(newEnd.line, newEnd.column + place.column - oldEnd.column)
        else -> Place(place.line + lineDelta, place.column)
    }

    override fun toString(): String = "at $start take \"$removed\" put \"$inserted\""

    companion object {
        /** [text] split at its line breaks. */
        fun linesOf(text: String): Array<String?> = split(text)

        private fun split(text: String): Array<String?> {
            var count = 1
            for (c in text) if (c == '\n') count++
            val out = arrayOfNulls<String>(count)
            var from = 0
            for (i in 0 until count - 1) {
                val at = text.indexOf('\n', from)
                out[i] = text.substring(from, at)
                from = at + 1
            }
            out[count - 1] = text.substring(from)
            return out
        }

        /**
         * The change at [start] taking out [removed] and putting in [inserted], each given as its lines, made ahead
         * ([prepare]d) on any thread: a change of a whole large file read as lines already, which neither joins nor
         * splits its text.
         */
        fun ofLines(start: Place, removed: Array<String?>, inserted: Array<String?>): TextChange {
            fun length(lines: Array<String?>): Int = lines.sumOf { it!!.length } + lines.size - 1
            fun end(lines: Array<String?>): Place =
                if (lines.size == 1) Place(start.line, start.column + lines[0]!!.length) else Place(start.line + lines.size - 1, lines.last()!!.length)
            return TextChange(start, Side(null, removed, length(removed)), Side(null, inserted, length(inserted)), end(removed), end(inserted)).also { it.prepare() }
        }

        /** Where [text] put at [start] ends. */
        fun endOf(start: Place, text: String): Place {
            val last = text.lastIndexOf('\n')
            if (last < 0) return Place(start.line, start.column + text.length)
            var lines = 0
            for (c in text) if (c == '\n') lines++
            return Place(start.line + lines, text.length - last - 1)
        }
    }
}

/**
 * The text a code editor holds, line by line: each line is its own string, so a key typed in a huge file remakes one
 * short line, and highlighting, drawing and diagnostics work line by line. Line breaks are `\n` within; the file's own
 * ([lineSeparator], `\r\n` for a file written so) comes back as it is [saved]. Changes go through [replace], which tells
 * each [listen]er; [revision] counts them.
 *
 * The lines are kept in blocks of about a thousand, each knowing how many characters it holds, so a change costs its
 * block and a pass over the blocks (a few thousand in a 100 MB file), never one over every line: a place's offset, an
 * offset's place and the text's [length] cost the same anywhere in a huge text. A [snapshot] shares the blocks, and a
 * block is copied only when it changes after.
 *
 * Read and changed on the interface's thread; a [snapshot] of its lines is what other threads read.
 */
class TextBuffer private constructor(
    initialBlocks: ArrayList<Block>?,
    initialLineCount: Int,
    initialLength: Int,
    initialSeparator: String,
    initialText: String?,
) {
    constructor(text: String = "") : this(null, 0, 0, "\n", text)
    /**
     * Lines 0 until [count]; [chars] their lengths summed. Held either packed, as one string of the lines joined by `\n`
     * ([packed], line i from [starts] i to [starts] i + 1 less its break), or as one string per line ([lines]), or both
     * while lines read from a packed block are kept. A 100 MB text packed costs its characters and an int per line, not
     * a string object per line. Its lines never change once [shared] (a change copies it); only how it holds them does,
     * on the interface's thread, publishing the new form before taking the old away, so another thread reads either.
     */
    internal class Block(@Volatile @JvmField var lines: Array<String?>?, @JvmField var count: Int, @JvmField var chars: Int) {
        @JvmField var shared = false

        // Where each line starts in the block, and one past the last's end: written before [packed], which publishes both,
        // or worked out by [starts] from the lines.
        @JvmField var starts: IntArray? = null
        @Volatile @JvmField var packed: String? = null

        // When the interface's thread last read its [lines]; for which to pack again.
        @JvmField var read = 0L

        /** Line [i]: a new string where the block is packed alone. */
        fun line(i: Int): String {
            val lines = lines
            if (lines != null) return lines[i]!!
            val text = packed!!
            val s = starts!!
            return text.substring(s[i], s[i + 1] - 1)
        }

        fun lengthOf(i: Int): Int {
            val lines = lines
            if (lines != null) return lines[i]!!.length
            packed!!
            val s = starts!!
            return s[i + 1] - s[i] - 1
        }

        /** Where each line starts in the block, and one past the last's end; worked out once after a change of its lines. */
        fun starts(): IntArray {
            starts?.let { return it }
            val lines = lines!!
            val made = IntArray(count + 1)
            for (i in 0 until count) made[i + 1] = made[i] + lines[i]!!.length + 1
            starts = made
            return made
        }

        /** Its lines as strings, made from [packed] where it holds none yet; [packed] is kept. */
        fun unpacked(): Array<String?> {
            lines?.let { return it }
            val text = packed!!
            val s = starts!!
            val made = arrayOfNulls<String>(count + count / 4)
            for (i in 0 until count) made[i] = text.substring(s[i], s[i + 1] - 1)
            lines = made
            return made
        }

        /** Its lines as strings to change in place: unpacked, the packed text dropped as it would go out of date. Never on a [shared] block. */
        fun changing(): Array<String?> {
            val made = unpacked()
            packed = null
            starts = null
            return made
        }

        /**
         * Holds its lines packed alone again, joining them first where it was changed since it was packed. A block
         * holding a long line keeps its strings: theirs is the text's own size, and what was laid out or read for a
         * long line is kept with its string.
         */
        fun pack() {
            val lines = lines ?: return
            for (i in 0 until count) if (lines[i]!!.length > LaidLine.LONG_LINE) return
            if (packed == null) {
                starts()
                val out = StringBuilder(chars + count)
                for (i in 0 until count) {
                    if (i > 0) out.append('\n')
                    out.append(lines[i])
                }
                packed = out.toString()
            }
            this.lines = null
        }

        /** Hands line [i]'s characters to [each] as a string and the range of it the line takes, making nothing. */
        inline fun <R> region(i: Int, each: (String, Int, Int) -> R): R {
            val lines = lines
            if (lines != null) {
                val line = lines[i]!!
                return each(line, 0, line.length)
            }
            val text = packed!!
            val s = starts!!
            return each(text, s[i], s[i + 1] - 1)
        }

        /** Copies [n] of its lines from [from] into [into] at [at], as strings; the block itself keeps how it holds them. */
        fun copyLines(from: Int, into: Array<String?>, at: Int, n: Int) {
            val lines = lines
            if (lines != null) {
                lines.copyInto(into, at, from, from + n)
                return
            }
            val text = packed!!
            val s = starts!!
            for (i in 0 until n) into[at + i] = text.substring(s[from + i], s[from + i + 1] - 1)
        }

        fun copy(capacity: Int = count + count / 4): Block = Block(arrayOfNulls<String>(maxOf(capacity, count)).also { copyLines(0, it, 0, count) }, count, chars)

        companion object {
            /** [count] lines packed: [text] their lines joined by `\n`, [starts] where each begins, and one past the last's end. */
            fun packed(text: String, starts: IntArray, count: Int, chars: Int): Block = Block(null, count, chars).also {
                it.starts = starts
                it.packed = text
            }
        }
    }

    private var blocks: Array<Block?> = arrayOfNulls(4)
    private var blockCount = 0

    // Each block's first line and first offset, worked out again after a change, before they are next read.
    private var firstLines = IntArray(4)
    private var firstOffsets = IntArray(4)
    private var known = false

    // The block found last: lines are mostly read near the one read before.
    private var lastBlock = 0

    var lineCount: Int = 0
        private set

    /** The line break its file used: `\r\n` where most of its lines ended so, else `\n`. */
    var lineSeparator: String = "\n"

    /** Counts the changes made, so what was worked out from the text knows when it is out of date. */
    var revision: Long = 0
        private set

    /** How long the whole text is, line breaks counted as one each; kept as it changes, so asking costs nothing. */
    var length: Int = 0
        private set

    private val listeners = ArrayList<(TextChange) -> Unit>()

    /** Line [index], without its line break. */
    fun line(index: Int): String {
        if (index < 0 || index >= lineCount) throw IndexOutOfBoundsException("line $index of $lineCount")
        val b = blockOf(index)
        val block = blocks[b]!!
        block.read = ++reads
        val lines = block.lines ?: unpack(block)
        return lines[index - firstLines[b]]!!
    }

    /** How long line [index] is, making nothing. */
    fun lineLength(index: Int): Int {
        if (index < 0 || index >= lineCount) throw IndexOutOfBoundsException("line $index of $lineCount")
        val b = blockOf(index)
        return blocks[b]!!.lengthOf(index - firstLines[b])
    }

    /** Where line [index]'s first character that is no space or tab stands, or -1 where it holds only those. */
    fun indentOf(index: Int): Int {
        if (index < 0 || index >= lineCount) throw IndexOutOfBoundsException("line $index of $lineCount")
        val b = blockOf(index)
        return blocks[b]!!.region(index - firstLines[b]) { line, start, end ->
            var i = start
            while (i < end && (line[i] == ' ' || line[i] == '\t')) i++
            if (i == end) -1 else i - start
        }
    }

    /**
     * The last line before [line], and no further up than [limit] lines, indented less than [indent] ([indentOf]), lines
     * of only spaces and tabs passed over; -1 where there is none. Read in place, a block at a time, each line only as
     * far as [indent].
     */
    fun lessIndented(line: Int, indent: Int, limit: Int = Int.MAX_VALUE): Int {
        var i = minOf(line, lineCount) - 1
        val top = maxOf(0, line - limit)
        while (i >= top) {
            val b = blockOf(i)
            val block = blocks[b]!!
            val first = firstLines[b]
            for (k in i - first downTo maxOf(0, top - first)) {
                val at = block.region(k) { text, start, end ->
                    var j = start
                    while (j < end && j - start < indent && (text[j] == ' ' || text[j] == '\t')) j++
                    if (j == end) -1 else j - start
                }
                if (at in 0 until indent) return first + k
            }
            i = first - 1
        }
        return -1
    }

    // Reads counted, for which blocks were read longest ago; the blocks holding a string per line, at most [UNPACKED].
    private var reads = 0L
    private val unpacked = ArrayList<Block>()

    /** How many blocks may hold a string per line at once; fewer in tests, to pack and unpack often. */
    internal var unpackedMost = UNPACKED

    init {
        if (initialBlocks != null) {
            blockCount = initialBlocks.size
            blocks = arrayOfNulls(maxOf(4, blockCount + blockCount / 4))
            for (i in initialBlocks.indices) blocks[i] = initialBlocks[i]
            lineCount = initialLineCount
            length = initialLength
            lineSeparator = initialSeparator
            known = false
            lastBlock = 0
        } else {
            setText(initialText ?: "")
        }
    }

    /** [block]'s lines as strings, the block read longest ago of those holding them packed alone again past [UNPACKED]. */
    private fun unpack(block: Block): Array<String?> {
        held(block)
        return block.unpacked()
    }

    /** Lets go of [block], taken out of the text: no longer counted as unpacked, and packed again where a [snapshot] still holds it. */
    private fun gone(block: Block) {
        if (!unpacked.remove(block)) return
        if (block.shared) block.pack()
    }

    /** Counts [block] among those holding a string per line, packing the one read longest ago where too many are. */
    private fun held(block: Block) {
        block.read = ++reads
        unpacked += block
        if (unpacked.size <= unpackedMost) return
        var oldest = 0
        for (i in 1 until unpacked.size) if (unpacked[i].read < unpacked[oldest].read) oldest = i
        val gone = unpacked[oldest]
        unpacked[oldest] = unpacked[unpacked.lastIndex]
        unpacked.removeAt(unpacked.lastIndex)
        gone.pack()
    }

    /** The last place in the text. */
    val end: Place get() = Place(lineCount - 1, lineLength(lineCount - 1))

    /** The whole text, lines joined by `\n`. */
    val text: String
        get() {
            val out = StringBuilder(length)
            var first = true
            forEachLine(0, lineCount - 1) { line, start, end ->
                if (!first) out.append('\n')
                first = false
                out.append(line, start, end)
            }
            return out.toString()
        }

    /** The text as its file holds it: its lines joined by its own [lineSeparator]. */
    val saved: String get() = if (lineSeparator == "\n") text else text.replace("\n", lineSeparator)

    /** The text between [from] and [to]. */
    fun text(from: Place, to: Place): String {
        val a = clamp(minOf(from, to))
        val b = clamp(maxOf(from, to))
        if (a.line == b.line) return line(a.line).substring(a.column, b.column)
        val out = StringBuilder()
        out.append(line(a.line), a.column, lineLength(a.line))
        if (b.line - 1 > a.line) forEachLine(a.line + 1, b.line - 1) { line, start, end -> out.append('\n').append(line, start, end) }
        out.append('\n').append(line(b.line), 0, b.column)
        return out.toString()
    }

    /** Hands lines [from] to [to] (both included), in order, to [each] as a string and the range of it the line takes, making nothing. */
    private inline fun forEachLine(from: Int, to: Int, each: (String, Int, Int) -> Unit) {
        if (from > to) return
        var b = blockOf(from)
        var i = from - firstLines[b]
        var left = to - from + 1
        while (left > 0) {
            val block = blocks[b]!!
            while (i < block.count && left > 0) {
                block.region(i, each)
                i++
                left--
            }
            b++
            i = 0
        }
    }

    /**
     * Whether lines [from] to [to] (both included), joined by `\n`, are what [other] holds from [at]: compared in place,
     * with nothing made, so a huge text compares at the speed of memory.
     */
    fun regionMatches(from: Int, to: Int, other: String, at: Int): Boolean {
        var o = at
        var first = true
        forEachLine(from, to) { line, start, end ->
            if (!first) {
                if (o >= other.length || other[o] != '\n') return false
                o++
            }
            first = false
            if (!other.regionMatches(o, line, start, end - start)) return false
            o += end - start
        }
        return true
    }

    /** Whether the whole text is [other], compared in place ([regionMatches]). */
    fun contentEquals(other: String): Boolean = other.length == length && regionMatches(0, lineCount - 1, other, 0)

    /** Whether the whole text is [other]'s lines, compared line by line: compared in place. */
    fun contentEquals(other: List<String>): Boolean = other.size == lineCount && linesMatch(0, lineCount - 1, other)

    /** Whether lines [from] to [to] are [other]'s lines of the same numbers. */
    fun linesMatch(from: Int, to: Int, other: List<String>): Boolean {
        if (to >= other.size) return false
        if (other is Lines) return linesMatch(from, to, other)
        var i = from
        forEachLine(from, to) { line, start, end ->
            val them = other[i++]
            if (line !== them && (them.length != end - start || !them.regionMatches(0, line, start, end - start))) return false
        }
        return true
    }

    /** [linesMatch] with a [snapshot]: a block it still shares at the same line is the same lines, and is passed over. */
    private fun linesMatch(from: Int, to: Int, other: Lines): Boolean {
        var i = from
        var theirs = 0
        while (i <= to) {
            val b = blockOf(i)
            val block = blocks[b]!!
            val first = firstLines[b]
            if (theirs >= other.blocks.size || i < other.firsts[theirs] || i >= other.firsts[theirs] + other.blocks[theirs].count) theirs = search(other.firsts, other.blocks.size, i)
            val them = other.blocks[theirs]
            val themFirst = other.firsts[theirs]
            if (block === them && first == themFirst) {
                i = first + block.count
                continue
            }
            // Line by line to the end of whichever block ends first, each compared in place.
            val end = minOf(to, first + block.count - 1, themFirst + them.count - 1)
            while (i <= end) {
                val same = block.region(i - first) { line, a, z -> them.region(i - themFirst) { other, c, y -> z - a == y - c && line.regionMatches(a, other, c, z - a) } }
                if (!same) return false
                i++
            }
        }
        return true
    }

    /** The lines as they stand, for another thread to read while this one goes on changing: made in a pass over the blocks, not the lines. */
    fun snapshot(): List<String> {
        know()
        for (b in 0 until blockCount) blocks[b]!!.shared = true
        @Suppress("UNCHECKED_CAST")
        return Lines(blocks.copyOf(blockCount) as Array<Block>, firstLines.copyOf(blockCount), lineCount)
    }

    /** Lines as a [snapshot] holds them: blocks no change touches again. */
    internal class Lines(val blocks: Array<Block>, val firsts: IntArray, override val size: Int) : AbstractList<String>(), RandomAccess {
        private var last = 0

        override fun get(index: Int): String {
            if (index < 0 || index >= size) throw IndexOutOfBoundsException("line $index of $size")
            var b = last
            if (index < firsts[b] || index >= firsts[b] + blocks[b].count) {
                b = search(firsts, blocks.size, index)
                last = b
            }
            // Never unpacks: a string made for this read alone where the block is packed.
            return blocks[b].line(index - firsts[b])
        }

        /** How long line [index] is, making nothing. */
        fun lengthOf(index: Int): Int {
            val b = blockOf(index)
            return blocks[b].lengthOf(index - firsts[b])
        }

        /** The block holding line [index], found from the one found last. */
        fun blockOf(index: Int): Int {
            if (index < 0 || index >= size) throw IndexOutOfBoundsException("line $index of $size")
            var b = last
            if (index < firsts[b] || index >= firsts[b] + blocks[b].count) {
                b = search(firsts, blocks.size, index)
                last = b
            }
            return b
        }

        /** Block [b]'s lines packed, joined by `\n`, or null where it holds a string per line. */
        fun packedText(b: Int): String? = blocks[b].packed
    }

    /** [place] brought inside the text: its line within the lines, its column within its line. */
    fun clamp(place: Place): Place {
        val line = place.line.coerceIn(0, lineCount - 1)
        return Place(line, place.column.coerceIn(0, lineLength(line)))
    }

    /** Where [place] is in [text], counted in UTF-16 units. */
    fun offsetOf(place: Place): Int {
        val at = clamp(place)
        val b = blockOf(at.line)
        return firstOffsets[b] + blocks[b]!!.starts()[at.line - firstLines[b]] + at.column
    }

    /** The place [offset] in [text] is at. */
    fun placeOf(offset: Int): Place {
        know()
        val at = offset.coerceIn(0, length)
        val b = search(firstOffsets, blockCount, at)
        val block = blocks[b]!!
        val starts = block.starts()
        val i = search(starts, block.count, at - firstOffsets[b])
        // At a line's break: the place at that line's end.
        return Place(firstLines[b] + i, (at - firstOffsets[b] - starts[i]).coerceAtMost(block.lengthOf(i)))
    }

    /** The block holding line [index], the blocks' starts worked out first where a change left them unknown. */
    private fun blockOf(index: Int): Int {
        know()
        val b = lastBlock
        if (b < blockCount && index >= firstLines[b] && index < firstLines[b] + blocks[b]!!.count) return b
        return search(firstLines, blockCount, index).also { lastBlock = it }
    }

    private fun know() {
        if (known) return
        if (firstLines.size < blockCount) {
            firstLines = IntArray(blockCount + blockCount / 2)
            firstOffsets = IntArray(firstLines.size)
        }
        var line = 0
        var offset = 0
        for (b in 0 until blockCount) {
            val block = blocks[b]!!
            firstLines[b] = line
            firstOffsets[b] = offset
            line += block.count
            offset += block.chars + block.count
        }
        known = true
    }

    /** Has [listener] told of every change from now on, after it is made; closing it stops that. */
    fun listen(listener: (TextChange) -> Unit): AutoCloseable {
        listeners += listener
        return AutoCloseable { listeners -= listener }
    }

    /** Takes what lies between [from] and [to] out and puts [inserted] there, telling the listeners. */
    fun replace(from: Place, to: Place, inserted: String): TextChange {
        val a = clamp(minOf(from, to))
        val b = clamp(maxOf(from, to))
        val clean = if ('\r' in inserted) normalise(inserted) else inserted
        val change = TextChange(a, text(a, b), clean)
        apply(change)
        return change
    }

    /** Makes [change], one made of this text as it stands, as [replace] does. */
    fun apply(change: TextChange) {
        val a = change.start
        val b = change.oldEnd
        val head = line(a.line).substring(0, a.column)
        val tail = line(b.line).substring(b.column)
        val removedLines = b.line - a.line + 1
        val middle = change.insertedMiddle()
        if (middle != null) {
            // Its lines were made into blocks ahead: taken as they are, so a change of a whole large file costs its blocks, not its lines.
            val parts = change.insertedLines()
            spliceBlocks(a.line, removedLines, head + parts[0]!!, middle, parts[parts.lastIndex]!! + tail)
            length += change.insertedLength - change.removedLength
            revision++
            for (listener in listeners.toTypedArray()) listener(change)
            return
        }
        val newLines: Array<String?> = if (change.newEnd.line == a.line) {
            arrayOf(head + change.inserted + tail)
        } else {
            val parts = change.insertedLines()
            Array(parts.size) { i ->
                when (i) {
                    0 -> head + parts[0]!!
                    parts.lastIndex -> parts[i]!! + tail
                    else -> parts[i]
                }
            }
        }
        splice(a.line, removedLines, newLines)
        length += change.insertedLength - change.removedLength
        revision++
        for (listener in listeners.toTypedArray()) listener(change)
    }

    /** Puts [text] in place of the whole text, as a file read anew does, telling the listeners. */
    fun reset(text: String): TextChange = replace(Place.START, end, text)

    private fun setText(text: String) {
        lineSeparator = separatorOf(text)
        val clean = normalise(text)
        // Packed a block at a time: no string per line is made until a line is read.
        val made = ArrayList<Block>(clean.length / (BLOCK * 16) + 1)
        var from = 0
        var lines = 0
        while (true) {
            val starts = IntArray(BLOCK + 1)
            var count = 0
            var at = from
            var last = false
            while (count < BLOCK) {
                starts[count++] = at - from
                val end = clean.indexOf('\n', at)
                if (end < 0) {
                    at = clean.length
                    last = true
                    break
                }
                at = end + 1
            }
            // The block's text runs to the break after its last line, which it leaves out.
            val end = if (last) clean.length else at - 1
            starts[count] = end - from + 1
            made += Block.packed(clean.substring(from, end), if (count == BLOCK) starts else starts.copyOf(count + 1), count, end - from - (count - 1))
            lines += count
            from = at
            if (last) break
        }
        blockCount = made.size
        blocks = arrayOfNulls(maxOf(4, blockCount + blockCount / 4))
        for (i in made.indices) blocks[i] = made[i]
        unpacked.clear()
        lineCount = lines
        length = clean.length
        known = false
        lastBlock = 0
    }

    /** Takes lines [at] until [at] + [remove] out and puts [insert] in their place. */
    private fun splice(at: Int, remove: Int, insert: Array<String?>) {
        val b = blockOf(at)
        val first = firstLines[b]
        var block = own(b)
        val local = at - first
        if (local + remove <= block.count) {
            // Within one block, as nearly every change is.
            if (block.lines == null) held(block)
            var lines = block.changing()
            var chars = block.chars
            for (i in local until local + remove) chars -= lines[i]!!.length
            for (line in insert) chars += line!!.length
            val count = block.count - remove + insert.size
            if (count > lines.size) {
                gone(block)
                block = Block(lines.copyOf(count + count / 2), block.count, block.chars).also { blocks[b] = it }
                held(block)
                lines = block.lines!!
            }
            lines.copyInto(lines, local + insert.size, local + remove, block.count)
            insert.copyInto(lines, local, 0, insert.size)
            if (count < block.count) lines.fill(null, count, block.count)
            block.count = count
            block.chars = chars
            lineCount += insert.size - remove
            known = false
            settle(b)
            return
        }
        // Across blocks: the lines kept before and after, with those put in, make the blocks anew from [b] to the last touched.
        val last = blockOf(at + remove - 1)
        val lastFirst = firstLines[last]
        val lastBlock = blocks[last]!!
        val keptAfter = lastBlock.count - (at + remove - lastFirst)
        val merged = arrayOfNulls<String>(local + insert.size + keptAfter)
        block.copyLines(0, merged, 0, local)
        insert.copyInto(merged, local, 0, insert.size)
        lastBlock.copyLines(lastBlock.count - keptAfter, merged, local + insert.size, keptAfter)
        var chars = 0
        for (line in merged) chars += line!!.length
        val made = Block(merged, merged.size, chars)
        held(made)
        replaceBlocks(b, last - b + 1, made)
        lineCount += insert.size - remove
        known = false
        settle(b)
    }

    /**
     * Puts [first], the lines of [middle] and [last] in place of [remove] lines from [at]: the blocks of [middle] go in
     * as they are, shared, so a later edit of one copies it first; only the blocks at the two ends are made anew.
     */
    private fun spliceBlocks(at: Int, remove: Int, firstLine: String, middle: Array<Block>, lastLine: String) {
        val b = blockOf(at)
        val local = at - firstLines[b]
        val lastB = blockOf(at + remove - 1)
        val lastBlock = blocks[lastB]!!
        val keptAfter = lastBlock.count - (at + remove - firstLines[lastB])
        val before = blocks[b]!!
        val head = arrayOfNulls<String>(local + 1 + BLOCK / 4)
        before.copyLines(0, head, 0, local)
        head[local] = firstLine
        var headChars = firstLine.length
        for (i in 0 until local) headChars += head[i]!!.length
        val tail = arrayOfNulls<String>(keptAfter + 1 + BLOCK / 4)
        tail[0] = lastLine
        lastBlock.copyLines(lastBlock.count - keptAfter, tail, 1, keptAfter)
        var tailChars = lastLine.length
        for (i in 1..keptAfter) tailChars += tail[i]!!.length
        for (block in middle) block.shared = true
        val first = Block(head, local + 1, headChars).also { held(it) }
        val end = Block(tail, keptAfter + 1, tailChars).also { held(it) }
        replaceBlocks(b, lastB - b + 1, first, *middle, end)
        lineCount += 2 + middle.sumOf { it.count } - remove
        settle(b + 1 + middle.size)
        settle(b)
    }

    /** Block [b], copied first where a snapshot shares it. */
    private fun own(b: Int): Block {
        val block = blocks[b]!!
        if (!block.shared) return block
        return block.copy().also {
            blocks[b] = it
            gone(block)
            held(it)
        }
    }

    /** Puts [with] in place of [count] blocks from [at]. */
    private fun replaceBlocks(at: Int, count: Int, vararg with: Block) {
        for (b in at until at + count) blocks[b]!!.let { old -> if (with.none { it === old }) gone(old) }
        val delta = with.size - count
        if (blockCount + delta > blocks.size) blocks = blocks.copyOf(blockCount + delta + blockCount / 2)
        blocks.copyInto(blocks, at + with.size, at + count, blockCount)
        for (i in with.indices) blocks[at + i] = with[i]
        if (delta < 0) blocks.fill(null, blockCount + delta, blockCount)
        blockCount += delta
        known = false
        lastBlock = 0
    }

    /** Keeps block [b] near [BLOCK] lines: split where it grew past twice that, dropped where empty, joined to a small neighbour. */
    private fun settle(b: Int) {
        val block = blocks[b]!!
        when {
            block.count > 2 * BLOCK -> {
                val parts = (block.count + BLOCK - 1) / BLOCK
                val made = Array(parts) { p ->
                    val from = p * block.count / parts
                    val to = (p + 1) * block.count / parts
                    val lines = arrayOfNulls<String>((to - from) + (to - from) / 4)
                    block.copyLines(from, lines, 0, to - from)
                    var chars = 0
                    for (i in 0 until to - from) chars += lines[i]!!.length
                    Block(lines, to - from, chars)
                }
                for (part in made) held(part)
                replaceBlocks(b, 1, *made)
            }
            block.count == 0 && blockCount > 1 -> replaceBlocks(b, 1)
            block.count < BLOCK / 4 && blockCount > 1 -> {
                val with = if (b + 1 < blockCount) b + 1 else b - 1
                val (left, right) = if (with > b) block to blocks[with]!! else blocks[with]!! to block
                if (left.count + right.count <= 2 * BLOCK) {
                    val lines = arrayOfNulls<String>(left.count + right.count + BLOCK / 4)
                    left.copyLines(0, lines, 0, left.count)
                    right.copyLines(0, lines, left.count, right.count)
                    val joined = Block(lines, left.count + right.count, left.chars + right.chars)
                    held(joined)
                    replaceBlocks(minOf(b, with), 2, joined)
                }
            }
        }
    }

    companion object {
        /** How many lines a block holds, about: a change copies at most twice this many references. */
        private const val BLOCK = 1024

        /** How many blocks hold a string per line at most (those read or changed last): about 64K lines' strings. */
        private const val UNPACKED = 64

        /** Lines [from] to before [to] of [lines] as blocks, on any thread: what a [TextChange] made ahead puts in at once. */
        internal fun blocksOf(lines: Array<String?>, from: Int, to: Int): Array<Block> {
            val count = to - from
            return Array((count + BLOCK - 1) / BLOCK) { b ->
                val start = from + b * BLOCK
                val n = minOf(BLOCK, to - start)
                var chars = 0
                for (i in start until start + n) chars += lines[i]!!.length
                Block(lines.copyOfRange(start, start + n), n, chars).also { it.shared = true }
            }
        }

        /** The last of the first [count] of [starts] (ascending) at or below [value]. */
        private fun search(starts: IntArray, count: Int, value: Int): Int {
            var low = 0
            var high = count - 1
            while (low < high) {
                val middle = (low + high + 1) ushr 1
                if (starts[middle] <= value) low = middle else high = middle - 1
            }
            return low
        }

        private fun normalise(text: String): String = if ('\r' !in text) text else text.replace("\r\n", "\n").replace('\r', '\n')

        /** The line break [text] is written with: `\r\n` where most of its lines end so, else `\n`. */
        fun separatorOf(text: String): String {
            if ('\r' !in text) return "\n"
            val breaks = text.count { it == '\n' }
            return if (breaks > 0 && countCrlf(text) * 2 > breaks) "\r\n" else "\n"
        }

        private fun countCrlf(text: String): Int {
            var count = 0
            var at = text.indexOf("\r\n")
            while (at >= 0) {
                count++
                at = text.indexOf("\r\n", at + 2)
            }
            return count
        }
    }

    /**
     * Builds a [TextBuffer] directly into packed [Block]s from streamed text chunks, normalising `\r\n` and `\r` across
     * chunk boundaries and detecting [lineSeparator] without ever holding the entire file in one flat [String].
     */
    class Builder {
        private val blocks = ArrayList<Block>()
        private val sb = StringBuilder()
        private var starts = IntArray(BLOCK + 1)
        private var count = 0
        private var totalLines = 0
        private var totalLength = 0
        private var lf = 0
        private var crlf = 0
        private var pendingCr = false

        fun append(chunk: String) {
            val n = chunk.length
            if (n == 0) return
            var i = 0
            if (pendingCr) {
                pendingCr = false
                if (chunk[0] == '\n') {
                    crlf++
                    lf++
                    i = 1
                }
                emitBreak()
            }
            var runStart = i
            while (i < n) {
                val c = chunk[i]
                if (c == '\n') {
                    if (i > runStart) sb.append(chunk, runStart, i)
                    lf++
                    emitBreak()
                    i++
                    runStart = i
                } else if (c == '\r') {
                    if (i > runStart) sb.append(chunk, runStart, i)
                    if (i + 1 < n) {
                        if (chunk[i + 1] == '\n') {
                            crlf++
                            lf++
                            i += 2
                        } else {
                            i++
                        }
                        emitBreak()
                        runStart = i
                    } else {
                        pendingCr = true
                        i++
                        runStart = i
                    }
                } else {
                    i++
                }
            }
            if (runStart < n) sb.append(chunk, runStart, n)
        }

        private fun emitBreak() {
            if (count + 1 == BLOCK) {
                starts[BLOCK] = sb.length + 1
                blocks += Block.packed(sb.toString(), starts, BLOCK, sb.length - (BLOCK - 1))
                totalLines += BLOCK
                totalLength += sb.length + 1
                sb.setLength(0)
                starts = IntArray(BLOCK + 1)
                count = 0
            } else {
                sb.append('\n')
                count++
                starts[count] = sb.length
            }
        }

        fun build(): TextBuffer {
            if (pendingCr) {
                pendingCr = false
                emitBreak()
            }
            val finalCount = count + 1
            starts[finalCount] = sb.length + 1
            val finalStarts = if (finalCount == BLOCK) starts else starts.copyOf(finalCount + 1)
            blocks += Block.packed(sb.toString(), finalStarts, finalCount, sb.length - (finalCount - 1))
            totalLines += finalCount
            totalLength += sb.length
            val separator = if (lf > 0 && crlf * 2 > lf) "\r\n" else "\n"
            return TextBuffer(blocks, totalLines, totalLength, separator, null)
        }
    }
}
