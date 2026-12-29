// Ported from IntelliJ IDEA's YAML plugin (YAMLFoldingBuilder and the scalars' text values in psi/impl), intellij-community
// idea/253.30387.90 (Apache License 2.0, Copyright 2000-2025 JetBrains s.r.o. and contributors). Notices: ditto/ide/licenses/THIRD-PARTY.txt.
package ditto.ide.yaml

import ditto.ide.code.FoldRegion
import ditto.ide.code.FoldingProvider
import ditto.ide.code.parallelMap
import ditto.ide.yaml.YamlElements.COMPOUND
import ditto.ide.yaml.YamlElements.EOL_ELEMENTS
import ditto.ide.yaml.YamlElements.SCALARS
import ditto.ide.yaml.YamlElements.SPACE_ELEMENTS
import ditto.ide.yaml.YamlTokenTypes.COMMENT
import ditto.ide.yaml.YamlTokenTypes.EOL
import ditto.ide.yaml.YamlTokenTypes.INDENT
import ditto.ide.yaml.YamlTokenTypes.SCALAR_EOL
import ditto.ide.yaml.YamlTokenTypes.TEXT
import kotlinx.atomicfu.atomic

/**
 * YAML's fold regions as IntelliJ IDEA finds them (its YAMLFoldingBuilder, with its folding settings at their defaults,
 * read from idea/253.30387.90), over the tree its parser makes ([YamlParser]): each document, where there are several;
 * each scalar across lines; each key and each sequence item whose value is a mapping, a sequence or a compound value;
 * each run of three or more comments. Placeholders as IntelliJ's: `key: {N keys}`, `- <N items>`, a scalar's value
 * shortened to 20 characters, `# ...`, `---`.
 */
object YamlFolding : FoldingProvider {
    override fun regions(given: CharSequence): List<FoldRegion> = regions(given, SIDE_BY_SIDE)

    /**
     * The regions, a node of [sideBySide] composite children or more having them read side by side in parts of that many;
     * a text with a block collection of [minPart] characters or more read in up to [parts] parts side by side ([YamlParts]).
     */
    internal fun regions(given: CharSequence, sideBySide: Int, parts: Int = PARTS, minPart: Int = MIN_PART): List<FoldRegion> =
        try {
            read(given, sideBySide, parts, minPart)
        } catch (_: YamlTooDeep) {
            // Nested past what the parser reads (YamlParser.MAX_NESTING): no regions, as none of its tree is read.
            emptyList()
        }

    private fun read(given: CharSequence, sideBySide: Int, parts: Int, minPart: Int): List<FoldRegion> {
        // Read where it lies, with no copy: a huge file's copy would be one more of its size at each pass.
        val text = given
        // A pass over a text that has changed since stops where it is.
        val cancelled = (given as? ditto.ide.code.LinesText)?.let { lines -> { lines.ensureActive() } } ?: {}
        // The text around the parts is read on one thread: worth it only where the parts are most of the text.
        if (text.length >= 2 * minPart) YamlParts.cuts(text, parts, minPart)?.takeIf { it.span >= text.length / 4 * 3 }?.let { cuts -> inParts(text, cuts, cancelled, sideBySide)?.let { return it } }
        val root = YamlParser(YamlBuilder(text, cancelled)).parse() as YamlNode.Composite
        val walk = Walk(root.tree, text, cancelled, sideBySide)
        // Documents stand only under the file (YamlParser.parseFile).
        walk.documents = root.children.count { it.type === YamlElements.DOCUMENT }
        return walk.regions(0)
    }

    /**
     * The regions of [text] read in parts side by side, cut at [YamlParts.Cuts]: each part between the collection's
     * second child and its last cut read alone, with the line after it (so that its last child ends as it does in the
     * whole text: where the next child's line starts may end it); the text before the first cut read with that line,
     * for the regions that end there; and the text with the parts left out read as one, for the regions around them
     * and after them. Null where a cut does not hold (the lexer reads on from the part before it otherwise than it reads
     * from the cut), or a part does not read as the collection's children.
     */
    internal fun inParts(text: CharSequence, cuts: YamlParts.Cuts, cancelled: () -> Unit, sideBySide: Int): List<FoldRegion>? {
        val at = cuts.at
        val first = at.first()
        val last = at.last()
        // Regions ending in the indent of the first cut's line end before it, as its child starts after that.
        val indent = cuts.indent
        // Where the line at a cut ends, read through a part's own reader.
        fun lineEnd(base: CharSequence, cut: Int): Int {
            var i = cut
            while (i < base.length && base[i] != '\n') i++
            return minOf(i + 1, base.length)
        }
        class Part(val regions: List<FoldRegion>, val children: Int = 0)
        // Task 0 reads the text before the first cut, task 1 the text without the parts, task k > 1 the part from cut k-2 to cut k-1.
        var start: YamlNode.Composite? = null
        var startTokens: YamlTokens? = null
        var rest: YamlNode.Composite? = null
        var collection = -1
        // Once one part does not hold, the others stop.
        val given = cancelled
        val abandoned = Flag()
        val cancelled = {
            given()
            if (abandoned.raised) throw Abandoned()
        }
        fun part(task: Int): Part? {
            // Each part reads the text through a reader of its own.
            val base = ownReader(text)
            return when (task) {
                0 -> {
                    val view = YamlParts.From(base, 0)
                    val tokens = YamlTokens(view, cancelled, lineEnd(base, first), checkAt = first)
                    if (!tokens.readsOn) return null
                    startTokens = tokens
                    start = YamlParser(YamlBuilder(view, cancelled, tokens)).parse() as YamlNode.Composite
                    Part(emptyList())
                }
                1 -> {
                    // Read on from the first cut, the lexer reads as from the last; up to it, as the whole text's lexer.
                    val joined = YamlParts.Without(base, first, last)
                    val tokens = YamlTokens(joined, cancelled, checkAt = first)
                    val before = startTokens!!
                    if (!tokens.readsOn || !tokens.sameBefore(before, first) || !tokens.atCheck!!.sameState(before.atCheck!!)) return null
                    val root = YamlParser(YamlBuilder(joined, cancelled, tokens)).parse() as YamlNode.Composite
                    // The collection the cuts are between: the parent of the child that starts at the first cut.
                    collection = YamlParts.collectionAt(root.tree, first, cuts.child) ?: return null
                    rest = root
                    Part(emptyList())
                }
                else -> {
                    val from = at[task - 2]
                    val to = at[task - 1]
                    val view = YamlParts.From(base, from)
                    val tokens = YamlTokens(view, cancelled, lineEnd(base, to) - from, checkAt = to - from)
                    if (!tokens.readsOn) return null
                    val root = YamlParser(YamlBuilder(view, cancelled, tokens)).parse() as YamlNode.Composite
                    val children = YamlParts.children(root.tree, cuts.child, indent, to - from) ?: return null
                    // Its document is the whole text's, folded with the rest; the child after it, the next part's.
                    val regions = Walk(root.tree, view, cancelled, sideBySide, shift = from).regions(0)
                    while (regions.isNotEmpty() && regions.last().start >= to) regions.removeLast()
                    Part(regions, children)
                }
            }
        }
        // The text around the parts first: small, and where a cut most often does not hold (a change to the text's shape).
        part(0) ?: return null
        part(1) ?: return null
        val read = try {
            parallelMap(at.size - 1) { index ->
                try {
                    part(index + 2).also { if (it == null) abandoned.raise() }
                } catch (failure: Throwable) {
                    abandoned.raise()
                    throw failure
                }
            }
        } catch (_: Abandoned) {
            return null
        }
        if (read.any { it == null }) return null
        val tree = rest!!.tree
        val walk = Walk(tree, YamlParts.Without(text, first, last), cancelled, sideBySide)
        walk.documents = rest!!.children.count { it.type === YamlElements.DOCUMENT }
        walk.collection = collection
        walk.added = read.sumOf { it!!.children }
        val gap = last - first
        val around = walk.regions(0)
        // Before the first cut: those ending there, read with its line, and those around the parts, in the order they start.
        val before = Walk(start!!.tree, text, cancelled, sideBySide).also { it.documents = walk.documents }.regions(0).filter { it.start < first && it.end <= first + indent }
        val enclosing = around.filter { it.start < first && it.end > first + indent }.map { it.copy(end = it.end + gap) }
        val out = ArrayList<FoldRegion>()
        var i = 0
        var j = 0
        while (i < before.size || j < enclosing.size) {
            // An enclosing region goes before one that starts where it does: it holds it.
            if (j < enclosing.size && (i == before.size || enclosing[j].start <= before[i].start)) out += enclosing[j++] else out += before[i++]
        }
        for (part in read) out += part!!.regions
        for (region in around) if (region.start >= first) out += region.copy(start = region.start + gap, end = region.end + gap)
        return out
    }

    /** A part read side by side stopped, as another did not hold. */
    private class Abandoned : RuntimeException()

    /** A flag the parts' threads raise, to stop each other. */
    private class Flag {
        private val flag = atomic(false)
        val raised: Boolean get() = flag.value
        fun raise() {
            flag.value = true
        }
    }

    /**
     * The regions under the tree's composite nodes, read from its arrays with no node made but for a region's
     * placeholder; a node with many children has them read side by side on the common pool, in order.
     */
    private class Walk(val tree: YamlTree, val text: CharSequence, val cancelled: () -> Unit, val sideBySide: Int, val shift: Int = 0) {
        var documents = 0
        // A collection some of whose children were read apart ([inParts]), and how many: counted in its placeholder.
        var collection = -1
        var added = 0
        val tokens = tree.tokens
        val comment = YamlKinds.of(COMMENT)
        val colon = YamlKinds.of(YamlTokenTypes.COLON)
        val keyValueKind = YamlKinds.of(YamlElements.KEY_VALUE_PAIR).toByte()
        val sequenceItemKind = YamlKinds.of(YamlElements.SEQUENCE_ITEM).toByte()
        private val placeholders = HashMap<String, String>(128)

        private fun intern(text: String): String =
            placeholders[text] ?: text.also { if (placeholders.size < 4096) placeholders[it] = it }

        /** The regions under [node], each moved on by [shift]. */
        fun regions(node: Int): MutableList<FoldRegion> = ArrayList<FoldRegion>().also { collect(node, it) }

        fun type(node: Int): YamlType = YamlKinds.type(tree.kinds[node].toInt())

        fun collect(node: Int, out: MutableList<FoldRegion>) {
            if (node and 0xFFFF == 0) cancelled()
            val start = tree.offset(tree.firstTokens[node])
            val end = tree.offset(tree.endTokens[node])
            if (end - start < 2) return
            val type = type(node)
            when {
                type === YamlElements.DOCUMENT -> {
                    if (documents > 1) out += FoldRegion(start + shift, end + shift, "---")
                }
                type in SCALARS -> {
                    if (multiline(node, type, start, end)) {
                        out += FoldRegion(start + shift, end + shift, normalise(textValue(nodeOf(node), text)))
                    }
                }
                type === YamlElements.KEY_VALUE_PAIR -> {
                    val c = Children(node)
                    var sawColon = false
                    var keyComposite = false
                    var keyId = -1
                    var value = -1
                    while (c.at()) {
                        if (c.composite) {
                            val childType = type(c.child)
                            if (!sawColon && childType !in YamlElements.BLANK_ELEMENTS) {
                                keyComposite = true
                                keyId = c.child
                            }
                            if (childType in YamlElements.VALUES) value = c.child
                        } else if (tokens.kind(c.token) == colon) {
                            sawColon = true
                            value = -1
                        } else if (!sawColon && tokens.type(c.token) !in YamlElements.BLANK_ELEMENTS) {
                            keyComposite = false
                            keyId = c.token
                        }
                        c.next()
                    }
                    if (value >= 0 && type(value) in COMPOUND) {
                        val key = if (!sawColon || keyId < 0) "" else keyTextOf(keyComposite, keyId)
                        out += FoldRegion(start + shift, end + shift, intern(normalise(key) + ": " + compoundPlaceholder(value)))
                    }
                }
                type === YamlElements.SEQUENCE_ITEM -> {
                    val value = itemValueOf(node)
                    if (value >= 0 && type(value) in COMPOUND) {
                        out += FoldRegion(start + shift, end + shift, itemCompoundPlaceholder(value))
                    }
                }
            }
            children(node, out)
        }

        private fun countDirect(parent: Int, kindByte: Byte): Int {
            var count = 0
            var child = tree.firstChild(parent)
            while (child >= 0) {
                if (tree.kinds[child] == kindByte) count++
                child = tree.nextChild(parent, child)
            }
            return count
        }

        private fun compoundPlaceholder(node: Int): String {
            val extra = if (node == collection) added else 0
            return when (type(node)) {
                YamlElements.ARRAY -> {
                    val size = countDirect(node, sequenceItemKind) + extra
                    if (size in ARRAY_PLACEHOLDERS.indices) ARRAY_PLACEHOLDERS[size] else "[$size items]"
                }
                YamlElements.SEQUENCE -> {
                    val size = countDirect(node, sequenceItemKind) + extra
                    if (size in SEQUENCE_PLACEHOLDERS.indices) SEQUENCE_PLACEHOLDERS[size] else "<$size items>"
                }
                YamlElements.MAPPING, YamlElements.HASH -> {
                    val size = countDirect(node, keyValueKind) + extra
                    if (size in MAPPING_PLACEHOLDERS.indices) MAPPING_PLACEHOLDERS[size] else "{$size keys}"
                }
                else -> "..."
            }
        }

        private fun itemCompoundPlaceholder(node: Int): String {
            val extra = if (node == collection) added else 0
            return when (type(node)) {
                YamlElements.ARRAY -> {
                    val size = countDirect(node, sequenceItemKind) + extra
                    if (size in ITEM_ARRAY_PLACEHOLDERS.indices) ITEM_ARRAY_PLACEHOLDERS[size] else "- [$size items]"
                }
                YamlElements.SEQUENCE -> {
                    val size = countDirect(node, sequenceItemKind) + extra
                    if (size in ITEM_SEQUENCE_PLACEHOLDERS.indices) ITEM_SEQUENCE_PLACEHOLDERS[size] else "- <$size items>"
                }
                YamlElements.MAPPING, YamlElements.HASH -> {
                    val size = countDirect(node, keyValueKind) + extra
                    if (size in ITEM_MAPPING_PLACEHOLDERS.indices) ITEM_MAPPING_PLACEHOLDERS[size] else "- {$size keys}"
                }
                else -> "- ..."
            }
        }

        private fun keyTextOf(composite: Boolean, id: Int): String {
            if (!composite) return unquote(text.subSequence(tokens.start(id), tokens.end(id)).toString())
            val kType = type(id)
            if (kType in SCALARS) return textValue(nodeOf(id), text)
            if (kType in COMPOUND) return compoundTextValue(nodeOf(id), text)
            return unquote(text.subSequence(tree.offset(tree.firstTokens[id]), tree.offset(tree.endTokens[id])).toString())
        }

        /**
         * [node]'s children in order, as YamlFolding's walk takes them: each run of comments, and each composite child
         * collected. Where it has many composite children, they are collected side by side and their regions kept in order.
         */
        private fun children(node: Int, out: MutableList<FoldRegion>) {
            val c = Children(node)
            // When total composite descendants are below sideBySide, direct children cannot reach sideBySide: emit directly without boxing.
            if (tree.pasts[node] - node - 1 < sideBySide) {
                while (c.at()) {
                    var count = 0
                    var first = 0
                    var last = 0
                    while (c.at() && !c.composite && tokens.kind(c.token) == comment) {
                        if (count++ == 0) first = tokens.start(c.token)
                        last = tokens.end(c.token)
                        c.next()
                        var eol = 0
                        while (c.at()) {
                            val kind = c.type()
                            if (kind in EOL_ELEMENTS) {
                                if (eol > 0) break
                                eol++
                            }
                            if (kind !in SPACE_ELEMENTS) break
                            c.next()
                        }
                    }
                    if (count > 2) out += FoldRegion(first + shift, last + shift, "# ...")
                    if (!c.at()) break
                    if (c.composite) collect(c.child, out)
                    c.next()
                }
                return
            }
            // Each composite child to collect, and the comments' regions before it, in order.
            val order = ArrayList<Any>()
            var composites = 0
            while (c.at()) {
                // A run of comments: each comment, then past white space up to one line break.
                var count = 0
                var first = 0
                var last = 0
                while (c.at() && !c.composite && tokens.kind(c.token) == comment) {
                    if (count++ == 0) first = tokens.start(c.token)
                    last = tokens.end(c.token)
                    c.next()
                    var eol = 0
                    while (c.at()) {
                        val kind = c.type()
                        if (kind in EOL_ELEMENTS) {
                            if (eol > 0) break
                            eol++
                        }
                        if (kind !in SPACE_ELEMENTS) break
                        c.next()
                    }
                }
                if (count > 2) order += FoldRegion(first + shift, last + shift, "# ...")
                if (!c.at()) break
                if (c.composite) {
                    order += c.child
                    composites++
                }
                c.next()
            }
            if (composites < sideBySide) {
                for (each in order) if (each is FoldRegion) out += each else collect(each as Int, out)
                return
            }
            // Part p: from the end of the one before to after its last composite child; the last to the end.
            val parts = (composites + sideBySide - 1) / sideBySide
            val cuts = IntArray(parts + 1)
            var seen = 0
            for ((i, each) in order.withIndex()) if (each is Int && ++seen % sideBySide == 0 && seen / sideBySide < parts) cuts[seen / sideBySide] = i + 1
            cuts[parts] = order.size
            val found = parallelMap(parts) { p ->
                val part = ArrayList<FoldRegion>()
                // Each part reads the text through a reader of its own.
                val walk = Walk(tree, ownReader(text), cancelled, sideBySide, shift).also { it.documents = documents; it.collection = collection; it.added = added }
                for (i in cuts[p] until cuts[p + 1]) order[i].let { if (it is FoldRegion) part += it else walk.collect(it as Int, part) }
                part
            }
            for (part in found) out += part
        }

        /** The children of composite [parent]: its tokens and composite children in order, empty composites too. */
        inner class Children(private val parent: Int) {
            private val end = tree.endTokens[parent]
            var token = tree.firstTokens[parent]
            var child = tree.firstChild(parent)
            var composite = false

            init {
                place()
            }

            private fun place() {
                composite = child >= 0 && tree.firstTokens[child] == token
            }

            fun at(): Boolean = composite || token < end

            fun type(): YamlType = if (composite) type(child) else tokens.type(token)

            fun next() {
                if (composite) {
                    token = tree.endTokens[child]
                    child = tree.nextChild(parent, child)
                } else {
                    token++
                }
                place()
            }
        }

        /** YamlFolding's multiline for scalar [node]: a plain one holding a line break, a quoted one across lines, any other. */
        private fun multiline(node: Int, type: YamlType, start: Int, end: Int): Boolean = when (type) {
            YamlElements.SCALAR_PLAIN_VALUE -> {
                val c = Children(node)
                var found = false
                while (c.at() && !found) {
                    if (c.type() === EOL) found = true
                    c.next()
                }
                found
            }
            YamlElements.SCALAR_QUOTED_STRING -> {
                var i = start
                while (i < end) {
                    if (text[i] == '\n') return true
                    i++
                }
                false
            }
            else -> true
        }

        /** A sequence item's value (itemValue): the first composite under it, in the order they start, that is a value. */
        private fun itemValueOf(node: Int): Int {
            for (id in node + 1 until tree.pasts[node]) if (type(id) in YamlElements.VALUES) return id
            return -1
        }

        /** Composite [node] as a node, its parents with it. */
        fun nodeOf(node: Int): YamlNode.Composite = YamlNode.Composite(tree, node, tree.parents[node].let { if (it < 0) null else nodeOf(it) })
    }

    /** [text] read through a reader of its own, where it is read side by side. */
    private fun ownReader(text: CharSequence): CharSequence = when (text) {
        is ditto.ide.code.LinesText -> text.reader()
        is YamlParts.From -> text.reader(::ownReader)
        is YamlParts.Without -> text.reader(::ownReader)
        else -> text
    }

    // How many composite children a node has before they are collected side by side, in parts of this many.
    private const val SIDE_BY_SIDE = 4096

    // Parts a big text is read in side by side, and the fewest characters each holds.
    // One core reads nothing side by side.
    private val PARTS = availableProcessors().let { if (it < 2) 0 else 2 * it }
    private const val MIN_PART = 1 shl 20

    private const val CACHED_COUNTS = 65
    private val ARRAY_PLACEHOLDERS = Array(CACHED_COUNTS) { "[$it ${if (it == 1) "item" else "items"}]" }
    private val SEQUENCE_PLACEHOLDERS = Array(CACHED_COUNTS) { "<$it ${if (it == 1) "item" else "items"}>" }
    private val MAPPING_PLACEHOLDERS = Array(CACHED_COUNTS) { "{$it ${if (it == 1) "key" else "keys"}}" }
    private val ITEM_ARRAY_PLACEHOLDERS = Array(CACHED_COUNTS) { "- ${ARRAY_PLACEHOLDERS[it]}" }
    private val ITEM_SEQUENCE_PLACEHOLDERS = Array(CACHED_COUNTS) { "- ${SEQUENCE_PLACEHOLDERS[it]}" }
    private val ITEM_MAPPING_PLACEHOLDERS = Array(CACHED_COUNTS) { "- ${MAPPING_PLACEHOLDERS[it]}" }

    /** YAMLFoldingBuilder.normalizePlaceHolderText at the settings' defaults: past 20 characters, its middle left out. */
    private fun normalise(text: String): String {
        if (text.length <= 20) return text
        // StringUtil.trimMiddle(text, 20): shortenTextWithEllipsis(text, 20, 10, "…").
        return text.substring(0, 20 - 10 - 1) + "…" + text.substring(text.length - 10)
    }

    /** IntelliJ's StringUtil.unquoteString: a pair of quotes alike taken off. */
    private fun unquote(s: String): String =
        if (s.length > 1 && (s[0] == '"' || s[0] == '\'') && s.last() == s[0]) s.substring(1, s.length - 1) else s

    /** A compound value's text (YAMLCompoundValueImpl and its kinds), as a key's is read. */
    private fun compoundTextValue(node: YamlNode, text: CharSequence): String {
        val hash = node.text(text).hashCode().toUInt().toString(16)
        return when (node.type) {
            YamlElements.SEQUENCE, YamlElements.ARRAY -> "<sequence:$hash>"
            YamlElements.MAPPING, YamlElements.HASH -> "<mapping:$hash>"
            else -> "<compoundValue:$hash>"
        }
    }

    // Scalars.

    /** The first child that is no tag, white space or comment (YAMLScalarImpl.getFirstContentNode). */
    private fun firstContent(node: YamlNode): YamlNode? =
        node.children.firstOrNull { it.type !== YamlTokenTypes.TAG && it.type !in YamlElements.BLANK_ELEMENTS }

    /** A scalar's value (YamlScalarTextEvaluator.getTextValue for each kind). */
    private fun textValue(node: YamlNode, text: CharSequence): String {
        val own = node.text(text)
        val (ranges, joiner, ending) = when (node.type) {
            YamlElements.SCALAR_PLAIN_VALUE -> Triple(plainRanges(node), ::plainJoiner, null)
            YamlElements.SCALAR_QUOTED_STRING -> Triple(quotedRanges(node, own), { t: String, r: List<IntRange>, i: Int -> quotedJoiner(t, r, i, single(node)) }, null)
            YamlElements.SCALAR_LIST_VALUE -> Triple(blockRanges(node, text, YamlTokenTypes.SCALAR_LIST), { _: String, _: List<IntRange>, _: Int -> "" }, YamlTokenTypes.SCALAR_LIST)
            else -> Triple(blockRanges(node, text, YamlTokenTypes.SCALAR_TEXT), { t: String, r: List<IntRange>, i: Int -> foldedJoiner(t, r, i, chomping(node, text, YamlTokenTypes.SCALAR_TEXT)) }, YamlTokenTypes.SCALAR_TEXT)
        }
        val builder = StringBuilder()
        for ((i, range) in ranges.withIndex()) {
            builder.append(own, range.first, range.last + 1)
            if (i + 1 != ranges.size) builder.append(joiner(own, ranges, i))
        }
        var value = if (node.type === YamlElements.SCALAR_QUOTED_STRING) decode(builder.toString(), single(node)) else builder.toString()
        if (ending != null && value.isNotBlank()) {
            val chomp = chomping(node, text, ending)
            // A literal block kept keeps its last line break; a folded one, but where stripped.
            if (ending === YamlTokenTypes.SCALAR_LIST && chomp == Chomping.KEEP || ending === YamlTokenTypes.SCALAR_TEXT && chomp != Chomping.STRIP) value += "\n"
        }
        return value
    }

    // Ranges are inclusive (first..last); an empty one is first..first-1.

    private fun plainRanges(node: YamlNode): List<IntRange> {
        val out = ArrayList<IntRange>()
        var seenText = false
        var child = firstContent(node)
        while (child != null) {
            if (child.type === TEXT) {
                seenText = true
                out += (child.start - node.start) until (child.end - node.start)
            } else if (child.type === EOL) {
                if (!seenText) out += (child.start - node.start) until (child.end - node.start)
                seenText = false
            }
            child = child.next
        }
        return out
    }

    private fun plainJoiner(text: String, ranges: List<IntRange>, i: Int): String {
        fun newline(r: IntRange) = r.last - r.first + 1 == 1 && text[r.first] == '\n'
        return if (newline(ranges[i]) || newline(ranges[i + 1])) "" else " "
    }

    private fun single(node: YamlNode) = firstContent(node)?.type === YamlTokenTypes.SCALAR_STRING

    private fun quotedRanges(node: YamlNode, own: String): List<IntRange> {
        val first = firstContent(node) ?: return emptyList()
        val contentStart = first.start - node.start
        val lines = own.substring(contentStart).split('\n')
        val out = ArrayList<IntRange>()
        var at = contentStart
        for ((i, line) in lines.withIndex()) {
            var start = 0
            var end = line.length
            if (i == 0) start++ else while (start < line.length && spaceLike(line[start])) start++
            if (i == lines.size - 1) end-- else while (end > start && spaceLike(line[end - 1])) end--
            out += (start + at) until (end + at)
            at += line.length + 1
        }
        return out
    }

    private fun spaceLike(c: Char) = c == ' ' || c == '\t'

    private fun quotedJoiner(text: String, ranges: List<IntRange>, i: Int, single: Boolean): String {
        val left = ranges[i]
        return when {
            left.isEmpty() || !single && text[left.last] == '\\' -> "\n"
            ranges[i + 1].isEmpty() -> ""
            else -> " "
        }
    }

    /** A quoted scalar's escapes undone (YAMLQuotedTextImpl.getDecodeReplacements). */
    private fun decode(input: String, single: Boolean): String {
        val out = StringBuilder()
        var i = 0
        while (i < input.length) {
            if (i + 1 < input.length && single && input[i] == '\'' && input[i + 1] == '\'') {
                out.append('\'')
                i += 2
            } else if (i + 1 < input.length && !single && input[i] == '\\') {
                if (input[i + 1] == '\n') {
                    if (!(i > 0 || input.length > i + 2)) out.append('\n')
                    i += 2
                    continue
                }
                val c = input[i + 1]
                val length = when (c) { 'x' -> 3; 'u' -> 5; 'U' -> 9; else -> 1 }
                val code = if (length > 1) {
                    input.substring(i + 2, minOf(input.length, i + length + 1)).toIntOrNull(16) ?: '?'.code
                } else {
                    ESCAPES[c] ?: c.code
                }
                out.append(code.toChar())
                i = minOf(i + length + 1, input.length)
            } else {
                out.append(input[i])
                i++
            }
        }
        return out.toString()
    }

    private val ESCAPES = mapOf('0' to 0, 'a' to 7, 'b' to 8, 't' to 9, '\t' to 9, 'n' to 10, 'v' to 11, 'f' to 12, 'r' to 13, 'e' to 27,
        ' ' to 32, '"' to 34, '/' to 47, '\\' to 92, 'N' to 133, '_' to 160, 'L' to 8232, 'P' to 8233)

    private enum class Chomping { CLIP, STRIP, KEEP }

    private fun chomping(node: YamlNode, text: CharSequence, content: YamlType): Chomping {
        val header = node.children.firstOrNull { it.type === content }?.text(text) ?: return Chomping.CLIP
        return when {
            '+' in header -> Chomping.KEEP
            '-' in header -> Chomping.STRIP
            else -> Chomping.CLIP
        }
    }

    /** YAMLBlockScalarImpl.locateIndent: the header's indentation indicator, else the first content line's indent. */
    private fun locateIndent(node: YamlNode, text: CharSequence, content: YamlType): Int {
        val header = node.children.firstOrNull { it.type === content }?.text(text)
        if (header != null) {
            for (i in header.indices) if (header[i].isDigit()) {
                if (i + 1 < header.length && header[i + 1].isDigit()) break
                val res = header.substring(i, i + 1).toInt()
                if (res != 0) return res
                break
            }
        }
        val firstLine = node.children.filter { it.type === content }.getOrNull(1)
        if (firstLine != null) {
            var leaf: YamlNode? = firstLine
            while (leaf != null) {
                if (leaf.type === EOL) return 0
                if (leaf.type === INDENT) return leaf.end - leaf.start
                leaf = leaf.prevLeaf()
            }
            return 0
        }
        val line = lines(node).getOrNull(1)
        return line?.firstOrNull { it.type === INDENT }?.let { it.end - it.start } ?: 0
    }

    private fun lines(node: YamlNode): List<List<YamlNode>> {
        val out = ArrayList<List<YamlNode>>()
        var current = ArrayList<YamlNode>()
        var child = firstContent(node)
        while (child != null) {
            current += child
            if (child.type in EOL_ELEMENTS) {
                out += current
                current = ArrayList()
            }
            child = child.next
        }
        if (current.isNotEmpty()) out += current
        return out
    }

    /** YAMLBlockScalarTextEvaluator.getContentRanges, with the shouldIncludeEolInRange of each kind. */
    private fun blockRanges(node: YamlNode, text: CharSequence, content: YamlType): List<IntRange> {
        val first = firstContent(node) ?: return emptyList()
        val myStart = node.start
        val chomping = chomping(node, text, content)
        val indent = locateIndent(node, text, content)
        val lineCount = lines(node).size
        fun isEol(n: YamlNode?) = n != null && n.type in EOL_ELEMENTS
        fun includeEol(child: YamlNode): Boolean {
            if (content === YamlTokenTypes.SCALAR_LIST) {
                if (chomping == Chomping.KEEP) return true
                if (isEol(child) && (child.next == null || isEol(child.next)) && !(child.prev?.type === INDENT && lineCount <= 2)) return false
                val nonSpace = YamlElements.SCALAR_VALUES + EOL_ELEMENTS
                fun findSibling(from: YamlNode?): YamlNode? {
                    var n = from
                    while (n != null && n.type !in nonSpace) n = n.next
                    return n
                }
                val next = findSibling(child.next)
                if (isEol(next) && findSibling(next!!.next).let { it == null || isEol(it) } && chomping == Chomping.STRIP) return false
                return true
            }
            return isEol(child) && child.next == null && chomping == Chomping.KEEP
        }
        var firstEol: YamlNode? = first
        while (firstEol != null && firstEol.type !in EOL_ELEMENTS) firstEol = firstEol.next
        if (firstEol == null) return emptyList()
        val out = ArrayList<IntRange>()
        var lineStart = firstEol.start + 1
        var child = firstEol.next
        while (child != null) {
            if (child.type === INDENT && isEol(child.prev)) {
                lineStart = child.start + minOf(indent, child.end - child.start)
            } else if (child.type === SCALAR_EOL) {
                if (lineStart != -1) {
                    val end = if (includeEol(child)) child.end else child.start
                    out += (lineStart - myStart) until (end - myStart)
                }
                lineStart = child.start + 1
            } else if (isEol(child.next)) {
                if (lineStart != -1) {
                    val end = if (includeEol(child)) child.next!!.end else child.end
                    out += (lineStart - myStart) until (end - myStart)
                    lineStart = -1
                }
            }
            child = child.next
        }
        if (lineStart != -1) out += (lineStart - myStart) until (node.end - myStart)
        if (chomping == Chomping.KEEP) return out
        val lastNonEmpty = out.indexOfLast { !it.isEmpty() }
        return if (lastNonEmpty == -1) emptyList() else out.subList(0, lastNonEmpty + 1)
    }

    /** YAMLScalarTextImpl's joiner: folded lines are joined by a space, but where blank or more indented. */
    private fun foldedJoiner(text: String, ranges: List<IntRange>, i: Int, chomping: Chomping): String {
        val left = ranges[i]
        val right = ranges[i + 1]
        fun startsWithSpace(r: IntRange) = !r.isEmpty() && (text[r.first] == ' ' || text[r.first] == '\t')
        if (left.isEmpty()) {
            if (right.last - right.first + 1 == 1 && text[right.first] == '\n' && chomping != Chomping.KEEP) return ""
            return "\n"
        }
        if (startsWithSpace(left) || startsWithSpace(right)) return "\n"
        if (right.isEmpty()) {
            var k = i + 2
            while (k < ranges.size && ranges[k].isEmpty()) k++
            if (k >= ranges.size) {
                if (chomping == Chomping.KEEP) return "\n"
            } else if (startsWithSpace(ranges[k])) {
                return "\n"
            }
            return ""
        }
        return " "
    }
}
