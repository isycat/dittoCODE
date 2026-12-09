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
    override fun regions(given: CharSequence): List<FoldRegion> {
        // Read where it lies, with no copy: a huge file's copy would be one more of its size at each pass.
        val text = given
        // A pass over a text that has changed since stops where it is.
        val cancelled = (given as? ditto.ide.code.LinesText)?.let { lines -> { lines.ensureActive() } } ?: {}
        val root = YamlParser(YamlBuilder(text, cancelled)).parse()
        var visited = 0
        val out = ArrayList<FoldRegion>()
        // Documents stand only under the file (YamlParser.parseFile).
        val documents = root.children.count { it.type === YamlElements.DOCUMENT }
        fun collect(node: YamlNode) {
            if (++visited and 0xFFFF == 0) cancelled()
            if (node.end - node.start < 2) return
            val type = node.type
            if (type === YamlElements.DOCUMENT) {
                if (documents > 1) out += FoldRegion(node.start, node.end, "---")
            } else if (type in SCALARS && multiline(node, text) ||
                type === YamlElements.KEY_VALUE_PAIR && keyValueValue(node)?.type in COMPOUND ||
                type === YamlElements.SEQUENCE_ITEM && itemValue(node)?.type in COMPOUND
            ) {
                out += FoldRegion(node.start, node.end, placeholder(node, text))
            }
            var child = node.first
            while (child != null) {
                child = foldComments(child, out) ?: break
                collect(child)
                child = child.next
            }
        }
        collect(root)
        return out
    }

    /** A run of comments from [start], kept where there are more than two; the node after it. */
    private fun foldComments(start: YamlNode, out: MutableList<FoldRegion>): YamlNode? {
        var child: YamlNode? = start
        var first: YamlNode? = null
        var last: YamlNode? = null
        var count = 0
        while (child != null && child.type === COMMENT) {
            count++
            if (first == null) first = child
            last = child
            child = skipSpaceUpToLine(child.next)
        }
        if (count > 2) out += FoldRegion(first!!.start, last!!.end, "# ...")
        return child
    }

    /** Past white space, up to one line break: the second ends the run. */
    private fun skipSpaceUpToLine(from: YamlNode?): YamlNode? {
        var node = from
        var eol = 0
        while (node != null) {
            if (node.type in EOL_ELEMENTS) {
                if (eol > 0) break
                eol++
            }
            if (node.type !in SPACE_ELEMENTS) break
            node = node.next
        }
        return node
    }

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

    private fun multiline(node: YamlNode, text: CharSequence): Boolean = when (node.type) {
        YamlElements.SCALAR_PLAIN_VALUE -> node.children.any { it.type === EOL }
        YamlElements.SCALAR_QUOTED_STRING -> '\n' in node.text(text)
        else -> true
    }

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
