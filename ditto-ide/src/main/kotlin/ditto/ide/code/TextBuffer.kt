package ditto.ide.code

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
class TextBuffer(text: String = "") {
    /** Lines [lines] 0 until [count]; [chars] their lengths summed. Never changed once [shared]: a change copies it. */
    internal class Block(@JvmField val lines: Array<String?>, @JvmField var count: Int, @JvmField var chars: Int) {
        @JvmField var shared = false

        fun copy(capacity: Int = lines.size): Block = Block(lines.copyOf(maxOf(capacity, count)), count, chars)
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

    init {
        setText(text)
    }

    /** Line [index], without its line break. */
    fun line(index: Int): String {
        if (index < 0 || index >= lineCount) throw IndexOutOfBoundsException("line $index of $lineCount")
        val b = blockOf(index)
        return blocks[b]!!.lines[index - firstLines[b]]!!
    }

    /** How long line [index] is. */
    fun lineLength(index: Int): Int = line(index).length

    /** The last place in the text. */
    val end: Place get() = Place(lineCount - 1, lineLength(lineCount - 1))

    /** The whole text, lines joined by `\n`. */
    val text: String
        get() {
            val out = StringBuilder(length)
            var first = true
            forEachLine(0, lineCount - 1) { line ->
                if (!first) out.append('\n')
                first = false
                out.append(line)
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
        if (b.line - 1 > a.line) forEachLine(a.line + 1, b.line - 1) { out.append('\n').append(it) }
        out.append('\n').append(line(b.line), 0, b.column)
        return out.toString()
    }

    /** Hands lines [from] to [to] (both included), in order, to [each], a block at a time. */
    private inline fun forEachLine(from: Int, to: Int, each: (String) -> Unit) {
        if (from > to) return
        var b = blockOf(from)
        var i = from - firstLines[b]
        var left = to - from + 1
        while (left > 0) {
            val block = blocks[b]!!
            val lines = block.lines
            while (i < block.count && left > 0) {
                each(lines[i]!!)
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
        forEachLine(from, to) { line ->
            if (!first) {
                if (o >= other.length || other[o] != '\n') return false
                o++
            }
            first = false
            if (!other.regionMatches(o, line, 0, line.length)) return false
            o += line.length
        }
        return true
    }

    /** Whether the whole text is [other], compared in place ([regionMatches]). */
    fun contentEquals(other: String): Boolean = other.length == length && regionMatches(0, lineCount - 1, other, 0)

    /** Whether the whole text is [other]'s lines, compared line by line: lines a [snapshot] still shares are the same object, so cost nothing. */
    fun contentEquals(other: List<String>): Boolean = other.size == lineCount && linesMatch(0, lineCount - 1, other)

    /** Whether lines [from] to [to] are [other]'s lines of the same numbers. */
    fun linesMatch(from: Int, to: Int, other: List<String>): Boolean {
        if (to >= other.size) return false
        var i = from
        forEachLine(from, to) { line ->
            val them = other[i++]
            if (line !== them && line != them) return false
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
    private class Lines(private val blocks: Array<Block>, private val firsts: IntArray, override val size: Int) : AbstractList<String>(), RandomAccess {
        private var last = 0

        override fun get(index: Int): String {
            if (index < 0 || index >= size) throw IndexOutOfBoundsException("line $index of $size")
            var b = last
            if (index < firsts[b] || index >= firsts[b] + blocks[b].count) {
                b = search(firsts, blocks.size, index)
                last = b
            }
            return blocks[b].lines[index - firsts[b]]!!
        }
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
        val block = blocks[b]!!
        var offset = firstOffsets[b]
        val lines = block.lines
        for (i in 0 until at.line - firstLines[b]) offset += lines[i]!!.length + 1
        return offset + at.column
    }

    /** The place [offset] in [text] is at. */
    fun placeOf(offset: Int): Place {
        know()
        val at = offset.coerceIn(0, length)
        val b = search(firstOffsets, blockCount, at)
        val block = blocks[b]!!
        val lines = block.lines
        var start = firstOffsets[b]
        var i = 0
        while (i < block.count - 1 && start + lines[i]!!.length < at) {
            start += lines[i]!!.length + 1
            i++
        }
        // At a line's break: the place at that line's end.
        val line = firstLines[b] + i
        return Place(line, (at - start).coerceAtMost(lines[i]!!.length))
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
        val parts = clean.split('\n')
        blockCount = (parts.size + BLOCK - 1) / BLOCK
        blocks = arrayOfNulls(maxOf(4, blockCount + blockCount / 4))
        for (b in 0 until blockCount) {
            val from = b * BLOCK
            val count = minOf(BLOCK, parts.size - from)
            val lines = arrayOfNulls<String>(count + count / 4)
            var chars = 0
            for (i in 0 until count) {
                val line = parts[from + i]
                lines[i] = line
                chars += line.length
            }
            blocks[b] = Block(lines, count, chars)
        }
        lineCount = parts.size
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
            var chars = block.chars
            for (i in local until local + remove) chars -= block.lines[i]!!.length
            for (line in insert) chars += line!!.length
            val count = block.count - remove + insert.size
            if (count > block.lines.size) block = Block(block.lines.copyOf(count + count / 2), block.count, block.chars).also { blocks[b] = it }
            val lines = block.lines
            System.arraycopy(lines, local + remove, lines, local + insert.size, block.count - local - remove)
            System.arraycopy(insert, 0, lines, local, insert.size)
            if (count < block.count) java.util.Arrays.fill(lines, count, block.count, null)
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
        System.arraycopy(block.lines, 0, merged, 0, local)
        System.arraycopy(insert, 0, merged, local, insert.size)
        System.arraycopy(lastBlock.lines, lastBlock.count - keptAfter, merged, local + insert.size, keptAfter)
        var chars = 0
        for (line in merged) chars += line!!.length
        val made = Block(merged, merged.size, chars)
        replaceBlocks(b, last - b + 1, made)
        lineCount += insert.size - remove
        known = false
        settle(b)
    }

    /**
     * Puts [first], the lines of [middle] and [last] in place of [remove] lines from [at]: the blocks of [middle] go in
     * as they are, shared, so a later edit of one copies it first; only the blocks at the two ends are made anew.
     */
    private fun spliceBlocks(at: Int, remove: Int, first: String, middle: Array<Block>, last: String) {
        val b = blockOf(at)
        val local = at - firstLines[b]
        val lastB = blockOf(at + remove - 1)
        val lastBlock = blocks[lastB]!!
        val keptAfter = lastBlock.count - (at + remove - firstLines[lastB])
        val before = blocks[b]!!
        val head = arrayOfNulls<String>(local + 1 + BLOCK / 4)
        System.arraycopy(before.lines, 0, head, 0, local)
        head[local] = first
        var headChars = first.length
        for (i in 0 until local) headChars += head[i]!!.length
        val tail = arrayOfNulls<String>(keptAfter + 1 + BLOCK / 4)
        tail[0] = last
        System.arraycopy(lastBlock.lines, lastBlock.count - keptAfter, tail, 1, keptAfter)
        var tailChars = last.length
        for (i in 1..keptAfter) tailChars += tail[i]!!.length
        for (block in middle) block.shared = true
        replaceBlocks(b, lastB - b + 1, Block(head, local + 1, headChars), *middle, Block(tail, keptAfter + 1, tailChars))
        lineCount += 2 + middle.sumOf { it.count } - remove
        settle(b + 1 + middle.size)
        settle(b)
    }

    /** Block [b], copied first where a snapshot shares it. */
    private fun own(b: Int): Block {
        val block = blocks[b]!!
        if (!block.shared) return block
        return block.copy().also { blocks[b] = it }
    }

    /** Puts [with] in place of [count] blocks from [at]. */
    private fun replaceBlocks(at: Int, count: Int, vararg with: Block) {
        val delta = with.size - count
        if (blockCount + delta > blocks.size) blocks = blocks.copyOf(blockCount + delta + blockCount / 2)
        System.arraycopy(blocks, at + count, blocks, at + with.size, blockCount - at - count)
        for (i in with.indices) blocks[at + i] = with[i]
        if (delta < 0) java.util.Arrays.fill(blocks, blockCount + delta, blockCount, null)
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
                    System.arraycopy(block.lines, from, lines, 0, to - from)
                    var chars = 0
                    for (i in 0 until to - from) chars += lines[i]!!.length
                    Block(lines, to - from, chars)
                }
                replaceBlocks(b, 1, *made)
            }
            block.count == 0 && blockCount > 1 -> replaceBlocks(b, 1)
            block.count < BLOCK / 4 && blockCount > 1 -> {
                val with = if (b + 1 < blockCount) b + 1 else b - 1
                val (left, right) = if (with > b) block to blocks[with]!! else blocks[with]!! to block
                if (left.count + right.count <= 2 * BLOCK) {
                    val lines = arrayOfNulls<String>(left.count + right.count + BLOCK / 4)
                    System.arraycopy(left.lines, 0, lines, 0, left.count)
                    System.arraycopy(right.lines, 0, lines, left.count, right.count)
                    replaceBlocks(minOf(b, with), 2, Block(lines, left.count + right.count, left.chars + right.chars))
                }
            }
        }
    }

    companion object {
        /** How many lines a block holds, about: a change copies at most twice this many references. */
        private const val BLOCK = 1024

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
}
