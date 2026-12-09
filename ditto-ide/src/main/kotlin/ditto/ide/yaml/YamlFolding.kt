// Ported from IntelliJ IDEA's YAML plugin (YAMLFoldingBuilder and the scalars' text values in psi/impl), intellij-community
// idea/253.30387.90 (Apache License 2.0, Copyright 2000-2025 JetBrains s.r.o. and contributors). Notices: ditto/ide/licenses/THIRD-PARTY.txt.
package ditto.ide.yaml

import ditto.ide.code.FoldRegion
import ditto.ide.code.FoldingProvider
import ditto.ide.yaml.YamlElements.COMPOUND
import ditto.ide.yaml.YamlElements.EOL_ELEMENTS
import ditto.ide.yaml.YamlElements.SCALARS
import ditto.ide.yaml.YamlElements.SPACE_ELEMENTS
import ditto.ide.yaml.YamlTokenTypes.COMMENT
import ditto.ide.yaml.YamlTokenTypes.EOL
import ditto.ide.yaml.YamlTokenTypes.INDENT
import ditto.ide.yaml.YamlTokenTypes.SCALAR_EOL
import ditto.ide.yaml.YamlTokenTypes.TEXT

/**
 * YAML's fold regions as IntelliJ IDEA finds them (its YAMLFoldingBuilder, with its folding settings at their defaults,
 * read from idea/253.30387.90), over the tree its parser makes ([YamlParser]): each document, where there are several;
 * each scalar across lines; each key and each sequence item whose value is a mapping, a sequence or a compound value;
 * each run of three or more comments. Placeholders as IntelliJ's: `key: {N keys}`, `- <N items>`, a scalar's value
 * shortened to 20 characters, `# ...`, `---`.
 */
object YamlFolding : FoldingProvider {
    override fun regions(given: CharSequence): List<FoldRegion> = regions(given, SIDE_BY_SIDE)

    /** The regions, a node of [sideBySide] composite children or more having them read side by side in parts of that many. */
    internal fun regions(given: CharSequence, sideBySide: Int): List<FoldRegion> {
        // Read where it lies, with no copy: a huge file's copy would be one more of its size at each pass.
        val text = given
        // A pass over a text that has changed since stops where it is.
        val cancelled = (given as? ditto.ide.code.LinesText)?.let { lines -> { lines.ensureActive() } } ?: {}
        val root = YamlParser(YamlBuilder(text, cancelled)).parse() as YamlNode.Composite
        val walk = Walk(root.tree, text, cancelled, sideBySide)
        // Documents stand only under the file (YamlParser.parseFile).
        walk.documents = root.children.count { it.type === YamlElements.DOCUMENT }
        return walk.regions(0)
    }

    /**
     * The regions under the tree's composite nodes, read from its arrays with no node made but for a region's
     * placeholder; a node with many children has them read side by side on the common pool, in order.
     */
    private class Walk(val tree: YamlTree, val text: CharSequence, val cancelled: () -> Unit, val sideBySide: Int) {
        var documents = 0
        val tokens = tree.tokens
        val comment = YamlKinds.of(COMMENT)

        fun regions(node: Int): List<FoldRegion> = ArrayList<FoldRegion>().also { collect(node, it) }

        fun type(node: Int): YamlType = YamlKinds.type(tree.kinds[node].toInt())

        fun collect(node: Int, out: MutableList<FoldRegion>) {
            if (node and 0xFFFF == 0) cancelled()
            val start = tree.offset(tree.firstTokens[node])
            val end = tree.offset(tree.endTokens[node])
            if (end - start < 2) return
            val type = type(node)
            if (type === YamlElements.DOCUMENT) {
                if (documents > 1) out += FoldRegion(start, end, "---")
            } else if (type in SCALARS && multiline(node, type, start, end) ||
                type === YamlElements.KEY_VALUE_PAIR && valueOf(node).let { it >= 0 && type(it) in COMPOUND } ||
                type === YamlElements.SEQUENCE_ITEM && itemValueOf(node).let { it >= 0 && type(it) in COMPOUND }
            ) {
                out += FoldRegion(start, end, placeholder(nodeOf(node), text))
            }
            children(node, out)
        }

        /**
         * [node]'s children in order, as YamlFolding's walk takes them: each run of comments, and each composite child
         * collected. Where it has many composite children, they are collected side by side and their regions kept in order.
         */
        private fun children(node: Int, out: MutableList<FoldRegion>) {
            val c = Children(node)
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
                if (count > 2) order += FoldRegion(first, last, "# ...")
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
            val found = java.util.stream.IntStream.range(0, parts).parallel().mapToObj { p ->
                val part = ArrayList<FoldRegion>()
                // Each part reads the text through a reader of its own.
                val walk = Walk(tree, (text as? ditto.ide.code.LinesText)?.reader() ?: text, cancelled, sideBySide).also { it.documents = documents }
                for (i in cuts[p] until cuts[p + 1]) order[i].let { if (it is FoldRegion) part += it else walk.collect(it as Int, part) }
                part
            }.toList()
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
            YamlElements.SCALAR_QUOTED_STRING -> (start until end).any { text[it] == '\n' }
            else -> true
        }

        /** A key-value's value (keyValueValue): its last child that is a value, where no colon comes after it. */
        private fun valueOf(node: Int): Int {
            val c = Children(node)
            var value = -1
            while (c.at()) {
                if (c.composite) {
                    if (type(c.child) in YamlElements.VALUES) value = c.child
                } else if (tokens.type(c.token) === YamlTokenTypes.COLON) {
                    value = -1
                }
                c.next()
            }
            return value
        }

        /** A sequence item's value (itemValue): the first composite under it, in the order they start, that is a value. */
        private fun itemValueOf(node: Int): Int {
            for (id in node + 1 until tree.pasts[node]) if (type(id) in YamlElements.VALUES) return id
            return -1
        }

        /** Composite [node] as a node, its parents with it. */
        fun nodeOf(node: Int): YamlNode.Composite = YamlNode.Composite(tree, node, tree.parents[node].let { if (it < 0) null else nodeOf(it) })
    }

    // How many composite children a node has before they are collected side by side, in parts of this many.
    private const val SIDE_BY_SIDE = 4096

    private fun isValue(node: YamlNode) = node.type in YamlElements.VALUES

    /** A key-value's value: its last child that is a value, after its colon (YAMLKeyValueImpl.getValue). */
    private fun keyValueValue(node: YamlNode): YamlNode? {
        for (child in node.children.asReversed()) {
            if (child.type === YamlTokenTypes.COLON) return null
            if (isValue(child)) return child
        }
        return null
    }

    /** A sequence item's value: the first value under it (PsiTreeUtil.findChildOfType, which looks at every depth). */
    private fun itemValue(node: YamlNode): YamlNode? = node.descendants().drop(1).firstOrNull(::isValue)

    private fun placeholder(node: YamlNode?, text: CharSequence): String = when {
        node == null -> "..."
        node.type === YamlElements.DOCUMENT -> "---"
        node.type === COMMENT -> "# ..."
        node.type in SCALARS -> normalise(textValue(node, text))
        node.type === YamlElements.ARRAY -> "[${items(node)}]"
        node.type === YamlElements.SEQUENCE -> "<${items(node)}>"
        node.type === YamlElements.MAPPING || node.type === YamlElements.HASH -> {
            val size = node.children.count { it.type === YamlElements.KEY_VALUE_PAIR }
            "{$size ${if (size == 1) "key" else "keys"}}"
        }
        node.type === YamlElements.KEY_VALUE_PAIR -> normalise(keyText(node, text)) + ": " + placeholder(keyValueValue(node), text)
        node.type === YamlElements.SEQUENCE_ITEM -> "- " + placeholder(itemValue(node), text)
        else -> "..."
    }

    private fun items(node: YamlNode): String {
        val size = node.children.count { it.type === YamlElements.SEQUENCE_ITEM }
        return "$size ${if (size == 1) "item" else "items"}"
    }

    /** YAMLFoldingBuilder.normalizePlaceHolderText at the settings' defaults: past 20 characters, its middle left out. */
    private fun normalise(text: String): String {
        if (text.length <= 20) return text
        // StringUtil.trimMiddle(text, 20): shortenTextWithEllipsis(text, 20, 10, "…").
        return text.substring(0, 20 - 10 - 1) + "…" + text.substring(text.length - 10)
    }

    /** A key-value's key, as its text says it (YAMLKeyValueImpl.getKeyText). */
    private fun keyText(node: YamlNode, text: CharSequence): String {
        val colon = node.children.firstOrNull { it.type === YamlTokenTypes.COLON } ?: return ""
        var key = colon.prev
        while (key != null && key.type in YamlElements.BLANK_ELEMENTS) key = key.prev
        key ?: return ""
        if (key.type in SCALARS) return textValue(key, text)
        if (key.type in COMPOUND) return compoundTextValue(key, text)
        return unquote(key.text(text))
    }

    /** IntelliJ's StringUtil.unquoteString: a pair of quotes alike taken off. */
    private fun unquote(s: String): String =
        if (s.length > 1 && (s[0] == '"' || s[0] == '\'') && s.last() == s[0]) s.substring(1, s.length - 1) else s

    /** A compound value's text (YAMLCompoundValueImpl and its kinds), as a key's is read. */
    private fun compoundTextValue(node: YamlNode, text: CharSequence): String {
        val hash = Integer.toHexString(node.text(text).hashCode())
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
