package ditto.ide.yaml

/**
 * Where a big YAML text is cut to be read in parts side by side ([YamlFolding]): between children of its largest block
 * collection (a sequence's items or a mapping's keys, each starting a line at one indent), so that each part is a run of
 * its children. A child after a blank or comment line is not cut before, so that a run of comments stays in one part.
 */
internal object YamlParts {
    private const val NEUTRAL = 0
    private const val ITEM = 1
    private const val KEY = 2
    private const val OTHER = 3
    private const val DEEPEST = 64

    /** The cuts, in order, the kind of the children they start, and their indent. */
    class Cuts(val at: IntArray, val child: YamlType, val indent: Int) {
        /** The characters the parts between the cuts hold. */
        val span: Int get() = at.last() - at.first()
    }

    /** The cuts for [text] in up to [parts] parts of [minPart] characters or more; null where it has no collection that big. */
    fun cuts(text: CharSequence, parts: Int, minPart: Int): Cuts? {
        // The longest run of children at one indent: from its first child's line to its last's.
        val kinds = IntArray(DEEPEST)
        val firsts = IntArray(DEEPEST)
        val lasts = IntArray(DEEPEST)
        val counts = IntArray(DEEPEST)
        var active = 0L
        var best = -1
        var bestKind = 0
        var bestFirst = 0
        var bestLast = 0
        fun end(indent: Int) {
            if (counts[indent] >= 3 && (best < 0 || lasts[indent] - firsts[indent] > bestLast - bestFirst)) {
                best = indent
                bestKind = kinds[indent]
                bestFirst = firsts[indent]
                bestLast = lasts[indent]
            }
            active = active and (1L shl indent).inv()
        }
        lines(text) { at, line ->
            val kind = line and 3
            val indent = (line ushr 2) and 0xFFFF
            if (kind != NEUTRAL) {
                // A line ends the runs deeper than it.
                var deeper = if (indent >= DEEPEST - 1) 0L else active and (-1L shl (indent + 1))
                while (deeper != 0L) {
                    end(deeper.countTrailingZeroBits())
                    deeper = deeper and (deeper - 1)
                }
                if (indent < DEEPEST) {
                    val bit = 1L shl indent
                    if (active and bit != 0L && kinds[indent] == kind) {
                        lasts[indent] = at
                        counts[indent]++
                    } else {
                        if (active and bit != 0L) end(indent)
                        if (kind == ITEM || kind == KEY) {
                            active = active or bit
                            kinds[indent] = kind
                            firsts[indent] = at
                            lasts[indent] = at
                            counts[indent] = 1
                        }
                    }
                }
            }
        }
        while (active != 0L) end(active.countTrailingZeroBits())
        if (best < 0) return null
        val span = bestLast - bestFirst
        val count = minOf(parts, span / minPart)
        if (count < 2) return null
        // The first cut after the collection's first child; the others spread over the rest, the last at its last child.
        val cuts = ArrayList<Int>()
        fun add(from: Int) {
            val cut = cutFrom(text, from, bestLast, best, bestKind)
            if (cut >= 0 && (cuts.isEmpty() || cut > cuts.last())) cuts += cut
        }
        add(next(text, bestFirst))
        for (j in 1 until count) add(bestFirst + (span.toLong() * j / count).toInt())
        add(bestLast)
        if (cuts.size < 3) return null
        return Cuts(cuts.toIntArray(), if (bestKind == ITEM) YamlElements.SEQUENCE_ITEM else YamlElements.KEY_VALUE_PAIR, best)
    }

    /** The first line from [from] (or the next line's start) up to [until] that starts a child at [indent] of [kind], after a line of content. */
    private fun cutFrom(text: CharSequence, from: Int, until: Int, indent: Int, kind: Int): Int {
        var at = if (from == 0 || text[from - 1] == '\n') from else next(text, from)
        var before = if (at == 0) NEUTRAL else line(text, lineStart(text, at - 1)) and 3
        while (at <= until && at < text.length) {
            val line = line(text, at)
            if (line and 3 == kind && (line ushr 2) and 0xFFFF == indent && before != NEUTRAL) return at
            before = line and 3
            at = next(text, at)
        }
        return -1
    }

    /**
     * Each line of [text]: its start and what [line] makes of it. A buffer's lines are read where they lie, a string's
     * found by its own search for line breaks.
     */
    private inline fun lines(text: CharSequence, each: (Int, Int) -> Unit) {
        if (text is ditto.ide.code.LinesText) {
            var at = 0
            for (line in text.lines) {
                if (at >= text.length) break
                each(at, line(line, 0, line.length))
                at += line.length + 1
            }
            return
        }
        val length = text.length
        var at = 0
        if (text is String) {
            while (at < length) {
                val nl = text.indexOf('\n', at)
                val end = if (nl >= 0) nl else length
                each(at, line(text, at, end))
                at = end + 1
            }
            return
        }
        while (at < length) {
            val end = lineEnd(text, at)
            each(at, line(text, at, end))
            at = end + 1
        }
    }

    /** Where the line at [at] ends: its line break, or the text's end. */
    private fun lineEnd(text: CharSequence, at: Int): Int {
        if (text is String) {
            val nl = text.indexOf('\n', at)
            return if (nl >= 0) nl else text.length
        }
        var i = at
        val length = text.length
        while (i < length && text[i] != '\n') i++
        return i
    }

    private fun lineStart(text: CharSequence, at: Int): Int {
        if (at <= 0) return 0
        if (text is String) return text.lastIndexOf('\n', at - 1) + 1
        var i = at
        while (i > 0 && text[i - 1] != '\n') i--
        return i
    }

    /** The start of the line after the one at [at]. */
    private fun next(text: CharSequence, at: Int): Int {
        if (text is String) {
            val nl = text.indexOf('\n', at)
            return if (nl < 0) text.length else nl + 1
        }
        var i = at
        val length = text.length
        while (i < length && text[i] != '\n') i++
        return minOf(i + 1, length)
    }

    /**
     * The line from [at] to [end] (its line break or the text's end): its indent (in spaces) shifted left by 2, with its
     * kind: blank or a comment, a sequence's item, a mapping's key (plain, its colon on the line), or other (a tab
     * before its content among them).
     */
    private fun line(text: CharSequence, at: Int, end: Int = lineEnd(text, at)): Int {
        var i = at
        while (i < end && text[i] == ' ') i++
        val indent = minOf(i - at, 0xFFFF)
        if (i == end) return indent shl 2 or NEUTRAL
        val c = text[i]
        val kind = when {
            c == '\r' || c == '#' -> NEUTRAL
            c == '-' -> if (i + 1 == end || text[i + 1].let { it == ' ' || it == '\r' }) ITEM else OTHER
            c.code < 128 && IS_INDICATOR[c.code] -> OTHER
            colonOnLine(text, i, end) -> KEY
            else -> OTHER
        }
        return indent shl 2 or kind
    }

    // Characters a plain key cannot start with: YAML's indicators, plus tab.
    private val IS_INDICATOR = BooleanArray(128).apply {
        for (c in "-?:,[]{}#&*!|>'\"%@`\t") this[c.code] = true
    }

    /** Whether a colon followed by a space or the line's end comes on the line from [from] to [end], before a comment. */
    private fun colonOnLine(text: CharSequence, from: Int, end: Int): Boolean {
        var i = from
        while (i < end) {
            val c = text[i]
            if (c == '#' && i > from && text[i - 1] == ' ') return false
            if (c == ':' && (i + 1 == end || text[i + 1].let { it == ' ' || it == '\r' })) return true
            i++
        }
        return false
    }

    /**
     * How many children of [child]'s kind before [until] the collection a part reads as holds: one collection of such
     * children, all its document holds, its first at [indent] on the part's first line and one at [indent] on the line
     * at [until] (the next part's first child, read with this part). Null where it does not read so.
     */
    fun children(tree: YamlTree, child: YamlType, indent: Int, until: Int): Int? {
        var first = -1
        for (node in 0 until tree.size) if (tree.kinds[node].toInt() == YamlKinds.of(child)) { first = node; break }
        if (first < 0) return null
        val collection = tree.parents[first]
        if (collection < 0 || YamlKinds.type(tree.kinds[collection].toInt()) !== collectionOf(child)) return null
        val document = tree.parents[collection]
        if (document < 0 || YamlKinds.type(tree.kinds[document].toInt()) !== YamlElements.DOCUMENT || tree.parents[document] != 0) return null
        if (tree.firstChild(0) != document || tree.nextChild(0, document) >= 0) return null
        if (tree.firstChild(document) != collection || tree.nextChild(document, collection) >= 0) return null
        var count = 0
        var next = false
        var node = tree.firstChild(collection)
        while (node >= 0) {
            if (YamlKinds.type(tree.kinds[node].toInt()) !== child) return null
            val start = tree.offset(tree.firstTokens[node])
            if (count == 0 && start != indent) return null
            if (start < until) count++ else if (start == until + indent) next = true
            node = tree.nextChild(collection, node)
        }
        return count.takeIf { next }
    }

    /**
     * The collection whose child of [child]'s kind starts the line at [offset], where the collection is a value all the way up
     * (no key holds it, whose text its placeholder would read); null where there is none.
     */
    fun collectionAt(tree: YamlTree, offset: Int, child: YamlType): Int? {
        val kind = YamlKinds.of(child)
        // The first node of that kind from the line at [offset]: past its indent.
        val node = (0 until tree.size).firstOrNull { tree.kinds[it].toInt() == kind && tree.offset(tree.firstTokens[it]) >= offset } ?: return null
        val start = tree.offset(tree.firstTokens[node])
        if ((offset until start).any { tree.text[it] != ' ' }) return null
        val collection = tree.parents[node]
        if (collection < 0 || YamlKinds.type(tree.kinds[collection].toInt()) !== collectionOf(child)) return null
        var at = collection
        while (true) {
            val parent = tree.parents[at]
            if (parent < 0) return collection
            // A key-value holds it as its value: no colon after it.
            if (YamlKinds.type(tree.kinds[parent].toInt()) === YamlElements.KEY_VALUE_PAIR) {
                val tokens = tree.tokens
                for (token in tree.endTokens[at] until tree.endTokens[parent]) if (tokens.type(token) === YamlTokenTypes.COLON) return null
                if (tree.offset(tree.firstTokens[at]) == tree.offset(tree.firstTokens[parent])) return null
            }
            at = parent
        }
    }

    private fun collectionOf(child: YamlType) = if (child === YamlElements.SEQUENCE_ITEM) YamlElements.SEQUENCE else YamlElements.MAPPING

    /** [text] from [from] on. */
    class From(private val text: CharSequence, private val from: Int) : CharSequence {
        /** This, read through [own]'s reader of the text it shows. */
        fun reader(own: (CharSequence) -> CharSequence) = From(own(text), from)

        override val length: Int get() = text.length - from
        override fun get(index: Int): Char = text[from + index]
        override fun subSequence(startIndex: Int, endIndex: Int): CharSequence = text.subSequence(from + startIndex, from + endIndex)
        override fun toString(): String = text.subSequence(from, text.length).toString()
    }

    /** [text] without the characters from [cut] to before [resume]. */
    class Without(private val text: CharSequence, private val cut: Int, private val resume: Int) : CharSequence {
        private val gap = resume - cut

        /** This, read through [own]'s reader of the text it shows. */
        fun reader(own: (CharSequence) -> CharSequence) = Without(own(text), cut, resume)

        override val length: Int get() = text.length - gap
        override fun get(index: Int): Char = text[if (index < cut) index else index + gap]
        override fun subSequence(startIndex: Int, endIndex: Int): CharSequence = when {
            endIndex <= cut -> text.subSequence(startIndex, endIndex)
            startIndex >= cut -> text.subSequence(startIndex + gap, endIndex + gap)
            else -> StringBuilder(endIndex - startIndex).append(text, startIndex, cut).append(text, resume, endIndex + gap)
        }
        override fun toString(): String = subSequence(0, length).toString()
    }
}
