// Ported from Prettier 3.9.9 (src/language-yaml: printer-yaml.js, print/*.js and utilities.js, with
// src/utilities/is-previous-line-empty.js), MIT licence, Copyright James Long and contributors.
// Notices: ditto/ide/licenses/THIRD-PARTY.txt.
package ditto.ide.yaml.format

import ditto.ide.yaml.format.Docs.EMPTY
import ditto.ide.yaml.format.Docs.alignWithSpaces
import ditto.ide.yaml.format.Docs.concat
import ditto.ide.yaml.format.Docs.hardline
import ditto.ide.yaml.format.Docs.join
import ditto.ide.yaml.format.Docs.line
import ditto.ide.yaml.format.Docs.softline
import ditto.ide.yaml.format.Docs.text

/** Prints a yaml-unist-parser tree to a doc with Prettier's YAML printer, `proseWrap: "preserve"`. */
internal class YamlPrinter(private val original: String, private val tabWidth: Int, private val bracketSpacing: Boolean) {
    /** A step of Prettier's AstPath: the node, and its index and list size when reached through an array. */
    private class Frame(val node: YamlNode, val index: Int, val size: Int)

    private val stack = ArrayList<Frame>()
    private val cache = java.util.IdentityHashMap<YamlNode, Doc>()
    private val printedEmptyLines = HashSet<Int>()

    fun print(root: Root): Doc = printChild(root)

    private val node get() = stack.last().node

    /** The node [level] steps above the one printing: its parent at 0, null above the root. */
    private fun parent(level: Int = 0): YamlNode? = stack.getOrNull(stack.size - 2 - level)?.node

    private inline fun <T> at(child: YamlNode, index: Int, size: Int, block: () -> T): T {
        stack.add(Frame(child, index, size))
        try {
            return block()
        } finally {
            stack.removeAt(stack.size - 1)
        }
    }

    private fun printChild(child: YamlNode?, index: Int = -1, size: Int = 0): Doc =
        if (child == null) EMPTY else at(child, index, size) { printCurrent() }

    private fun printList(list: List<YamlNode>): List<Doc> = list.mapIndexed { i, n -> printChild(n, i, list.size) }

    private fun printCurrent(): Doc = cache.getOrPut(node) { genericPrint() }

    private fun genericPrint(): Doc {
        val node = node
        val parts = ArrayList<Doc>()
        val leading = node.leading
        if (node !is MappingValue && leading.isNotEmpty()) parts.add(concat(join(hardline, printList(leading)), hardline))
        val tag = (node as? ContentNode)?.tag
        val anchor = (node as? ContentNode)?.anchor
        if (tag != null) parts.add(printChild(tag))
        if (tag != null && anchor != null) parts.add(text(" "))
        if (anchor != null) parts.add(printChild(anchor))
        var nextEmptyLine: Doc = EMPTY
        if (printsNextEmptyLine(node) && !isLastDescendant()) nextEmptyLine = printNextEmptyLine()
        val middle = node.middle
        if (tag != null || anchor != null) {
            parts.add(if ((node is Sequence || node is Mapping) && middle.isEmpty()) hardline else text(" "))
        }
        if (middle.isNotEmpty()) {
            parts.add(concat(if (middle.size == 1) EMPTY else hardline, join(hardline, printList(middle)), hardline))
        }
        if (hasPrettierIgnore()) {
            val source = original.substring(node.position.start.offset, node.position.end.offset).trimEnd { isJsWhitespace(it) }
            parts.add(Docs.replaceEndOfLine(source))
        } else {
            parts.add(Docs.group(printNode()))
        }
        val trailing = node.trailing
        if (trailing != null && node !is Document && node !is DocumentHead) {
            val inlineKey = parent() is MappingKey && parent(2) is Mapping && isInlineNode(node)
            parts.add(
                Docs.lineSuffix(
                    concat(
                        text(if (node is MappingValue && node.content == null) "" else " "),
                        if (inlineKey) EMPTY else DBreakParent,
                        printChild(trailing),
                    ),
                ),
            )
        }
        if (shouldPrintEndComments(node)) {
            val comments = node.ending
            val printed = comments.mapIndexed { i, comment ->
                at(comment, i, comments.size) {
                    concat(if (isPreviousLineEmpty(comment.position.start.offset)) hardline else EMPTY, printCurrent())
                }
            }
            parts.add(alignWithSpaces(if (node is SequenceItem) 2 else 0, concat(hardline, join(hardline, printed))))
        }
        parts.add(nextEmptyLine)
        return DConcat(parts)
    }

    private fun printNode(): Doc = when (val node = node) {
        is Root -> printRoot(node)
        is Document -> printDocument(node)
        is DocumentHead -> join(hardline, printList(node.directives) + printList(node.endComments))
        is DocumentBody -> printDocumentBody(node)
        is Directive -> concat(text("%"), text((listOf(node.name) + node.parameters).joinToString(" ")))
        is Comment -> concat(text("#"), text(node.value))
        is Alias -> concat(text("*"), text(node.value))
        is Tag -> text(original.substring(node.position.start.offset, node.position.end.offset))
        is Anchor -> concat(text("&"), text(node.value ?: error("Unexpected doc 'null'")))
        is Plain -> printFlowScalarContent(original.substring(node.position.start.offset, node.position.end.offset))
        is QuoteValue -> printQuote(node)
        is BlockValue -> printBlock(node)
        is Mapping, is Sequence -> join(hardline, printList(node.children))
        is SequenceItem -> concat(text("- "), alignWithSpaces(2, printChild(node.content)))
        // A mapping key or value, or a flow sequence's item: the document body and sequence item came first.
        is Holder -> printChild(node.content)
        is PairNode -> printMappingItem(node)
        is FlowMapping -> printFlowCollection(node, node.items, isMapping = true)
        is FlowSequence -> printFlowCollection(node, node.children, isMapping = false)
    }

    private fun printRoot(root: Root): Doc {
        val last = lastDescendant(root)
        val shouldPrintHardline = !(last is BlockValue && last.chomping == Chomping.KEEP)
        val parts = ArrayList<Doc>()
        val documents = root.documents
        for ((i, document) in documents.withIndex()) {
            at(document, i, documents.size) {
                if (i > 0) parts.add(hardline)
                parts.add(printCurrent())
                if (shouldPrintDocumentEndMarker(document, documents.getOrNull(i + 1))) {
                    if (shouldPrintHardline) parts.add(hardline)
                    parts.add(text("..."))
                    document.trailingComment?.let { parts.add(concat(text(" "), printChild(it))) }
                }
            }
        }
        if (shouldPrintHardline) parts.add(hardline)
        return DConcat(parts)
    }

    private fun printDocument(document: Document): Doc {
        val head = document.head
        val body = document.body
        val parts = ArrayList<Doc>()
        if (shouldPrintDocumentHeadEndMarker(document)) {
            if (head.directives.isNotEmpty() || head.endComments.isNotEmpty()) parts.add(printChild(head))
            val headTrailing = head.trailingComment
            if (headTrailing != null) {
                parts.add(concat(text("---"), text(" "), at(head, -1, 0) { printChild(headTrailing) }))
            } else {
                parts.add(text("---"))
            }
        }
        if (body.content != null || body.endComments.isNotEmpty()) parts.add(printChild(body))
        return join(hardline, parts)
    }

    private fun printDocumentBody(body: DocumentBody): Doc {
        val endComments = body.endComments
        var separator: Doc = EMPTY
        val content = body.content
        if (content != null && endComments.isNotEmpty()) {
            val last = lastDescendant(body)
            if (last is BlockValue) {
                if (last.chomping != Chomping.KEEP) separator = concat(hardline, hardline)
            } else {
                val preserveEmptyLine = content is Mapping && isPreviousLineEmpty(endComments[0].position.start.offset)
                separator = if (preserveEmptyLine) concat(hardline, hardline) else hardline
            }
        }
        return concat(join(hardline, printList(body.children)), separator, join(hardline, printList(endComments)))
    }

    private fun printQuote(node: QuoteValue): Doc {
        val raw = original.substring(node.position.start.offset + 1, node.position.end.offset - 1)
        val double = node is QuoteDouble
        if ((!double && raw.contains('\\')) || (double && ESCAPE_NOT_QUOTE.containsMatchIn(raw))) {
            val quote = text(if (double) "\"" else "'")
            return concat(quote, printFlowScalarContent(raw), quote)
        }
        if (raw.contains('"')) {
            val content = if (double) raw.replace("\\\"", "\"").replace("'", "''") else raw
            return concat(text("'"), printFlowScalarContent(content), text("'"))
        }
        if (raw.contains('\'')) {
            val content = if (double) raw else raw.replace("''", "'")
            return concat(text("\""), printFlowScalarContent(content), text("\""))
        }
        return concat(text("\""), printFlowScalarContent(raw), text("\""))
    }

    private fun printFlowScalarContent(content: String): Doc {
        val lines = content.split('\n')
        val contents = lines.mapIndexed { i, l ->
            when {
                lines.size == 1 -> l
                i != 0 && i != lines.size - 1 -> jsTrim(l)
                i == 0 -> l.trimEnd { isJsWhitespace(it) }
                else -> l.trimStart { isJsWhitespace(it) }
            }
        }
        return join(hardline, contents.map { fillWords(if (it.isEmpty()) emptyList() else listOf(it)) })
    }

    private fun fillWords(words: List<String>): Doc {
        val parts = ArrayList<Doc>(words.size * 2)
        for ((i, w) in words.withIndex()) {
            if (i > 0) parts.add(line)
            parts.add(text(w))
        }
        return Docs.fill(parts)
    }

    private fun printBlock(node: BlockValue): Doc {
        val parentIndent = (0 until stack.size - 1).count { stack[it].node.let { n -> n is Sequence || n is Mapping } }
        val isLastDescendant = isLastDescendant()
        val parts = ArrayList<Doc>()
        parts.add(text(if (node is BlockFolded) ">" else "|"))
        node.indent?.let { parts.add(text(it.toString())) }
        if (node.chomping != Chomping.CLIP) parts.add(text(if (node.chomping == Chomping.KEEP) "+" else "-"))
        node.indicatorComment?.let { parts.add(concat(text(" "), printChild(it))) }
        val lineContents = blockValueLineContents(node, parentIndent, isLastDescendant)
        val contents = ArrayList<Doc>()
        for ((i, words) in lineContents.withIndex()) {
            if (i == 0) contents.add(hardline)
            contents.add(fillWords(words))
            if (i != lineContents.size - 1) {
                contents.add(if (words.isEmpty()) hardline else Docs.markAsRoot(Docs.literalline))
            } else if (node.chomping == Chomping.KEEP && isLastDescendant) {
                contents.add(Docs.dedentToRoot(if (words.isEmpty()) hardline else Docs.literalline))
            }
        }
        val indent = node.indent
        parts.add(
            if (indent == null) Docs.dedent(alignWithSpaces(tabWidth, DConcat(contents)))
            else Docs.dedentToRoot(alignWithSpaces(indent - 1 + parentIndent, DConcat(contents))),
        )
        return DConcat(parts)
    }

    private fun blockValueLineContents(node: BlockValue, parentIndent: Int, isLastDescendant: Boolean): List<List<String>> {
        val content = if (node.position.start.line == node.position.end.line) ""
        else original.substring(node.position.start.offset, node.position.end.offset).substringAfter('\n')
        if (content.isEmpty()) return emptyList()
        val indent = node.indent
        val leadingSpaceCount = if (indent == null) {
            LEADING_SPACE.find(content)?.groupValues?.get(1)?.length ?: Int.MAX_VALUE
        } else {
            indent - 1 + parentIndent
        }
        val lines = content.split('\n').map { l ->
            val words = l.substring(minOf(leadingSpaceCount, l.length))
            if (words.isEmpty()) emptyList() else listOf(words)
        }
        if (node.chomping == Chomping.KEEP) {
            return if (content.endsWith("\n") && lines.last().isEmpty()) lines.dropLast(1) else lines
        }
        var trailing = 0
        for (i in lines.indices.reversed()) {
            if (lines[i].all { it.trimEnd(' ', '\t').isEmpty() }) trailing++ else break
        }
        return when {
            trailing == 0 -> lines
            trailing >= 2 && !isLastDescendant -> lines.dropLast(trailing - 1)
            else -> lines.dropLast(trailing)
        }
    }

    private fun printFlowCollection(node: ContentNode, children: List<YamlNode>, isMapping: Boolean): Doc {
        val spacing = if (isMapping && children.isNotEmpty() && bracketSpacing) line else softline
        val last = children.lastOrNull()
        val lastIsEmptyItem = last is FlowMappingItem && isEmptyNode(last.key) && isEmptyNode(last.value)
        val printed = children.mapIndexed { i, child ->
            at(child, i, children.size) {
                val doc = printCurrent()
                if (i == children.size - 1) {
                    doc
                } else {
                    val emptyLine = if (child.position.start.line != children[i + 1].position.start.line) printNextEmptyLine() else EMPTY
                    concat(doc, concat(text(","), line, emptyLine))
                }
            }
        }
        val endComments = node.ending
        return concat(
            text(if (isMapping) "{" else "["),
            alignWithSpaces(
                tabWidth,
                concat(
                    spacing,
                    DConcat(printed),
                    Docs.ifBreak(text(",")),
                    if (endComments.isNotEmpty()) concat(hardline, join(hardline, printList(endComments))) else EMPTY,
                ),
            ),
            if (lastIsEmptyItem) EMPTY else spacing,
            text(if (isMapping) "}" else "]"),
        )
    }

    private fun printMappingItem(node: PairNode): Doc {
        val parent = parent()
        val key = node.key
        val value = node.value
        val emptyKey = isEmptyNode(key)
        val emptyValue = isEmptyNode(value)
        if (emptyKey && emptyValue) return text(": ")
        val printedKey = printChild(key)
        val keyContent = key.content
        val spaceBeforeColon = text(if (keyContent is Alias) " " else "")
        if (emptyValue) {
            if (node is FlowMappingItem && parent is FlowMapping) return printedKey
            if (node is MappingItem && isAbsolutelySingleLine(keyContent) && keyContent?.trailing == null &&
                (parent as? ContentNode)?.tag?.value != "tag:yaml.org,2002:set"
            ) {
                return concat(printedKey, spaceBeforeColon, text(":"))
            }
            return concat(text("? "), alignWithSpaces(2, printedKey))
        }
        val printedValue = printChild(value)
        if (emptyKey) return concat(text(": "), alignWithSpaces(2, printedValue))

        if (value.leadingComments.isNotEmpty() || !isInlineNode(keyContent)) {
            val parts = ArrayList<Doc>()
            parts.add(text("? "))
            parts.add(alignWithSpaces(2, printedKey))
            parts.add(hardline)
            at(value, -1, 0) {
                val comments = value.leadingComments
                for ((i, comment) in comments.withIndex()) parts.add(concat(printChild(comment, i, comments.size), hardline))
            }
            parts.add(text(": "))
            parts.add(alignWithSpaces(2, printedValue))
            return DConcat(parts)
        }

        val valueContent = value.content
        val keyIsPlain = (keyContent == null || (keyContent.leadingComments.isEmpty() && keyContent.middleComments.isEmpty() && keyContent.trailing == null)) &&
            key.endComments.isEmpty()
        if (isAbsolutelySingleLine(keyContent) && keyIsPlain &&
            valueContent?.leadingComments.isNullOrEmpty() && valueContent?.middleComments.isNullOrEmpty() &&
            value.endComments.isEmpty() && isAbsolutelySingleLine(valueContent) && isAbsolutelySingleLine(keyContent)
        ) {
            return concat(printedKey, spaceBeforeColon, text(": "), printedValue)
        }

        val groupId = GroupId()
        val groupedKey = Docs.group(concat(Docs.ifBreak(text("? ")), Docs.group(alignWithSpaces(2, printedKey), groupId)))
        val explicitValue = concat(hardline, text(": "), alignWithSpaces(2, printedValue))
        val implicitParts = ArrayList<Doc>()
        implicitParts.add(spaceBeforeColon)
        implicitParts.add(text(":"))
        val valueEndComments = value.endComments.isNotEmpty()
        if (valueEndComments && (valueContent is FlowMapping || valueContent is FlowSequence) && valueContent.children.isEmpty()) {
            implicitParts.add(text(" "))
        } else if (!valueContent?.leadingComments.isNullOrEmpty() ||
            (valueEndComments && valueContent != null && valueContent !is Mapping && valueContent !is Sequence) ||
            (parent is Mapping && keyContent?.trailing != null && isInlineNode(valueContent)) ||
            ((valueContent is Mapping || valueContent is Sequence) && valueContent.tag == null && valueContent.anchor == null)
        ) {
            implicitParts.add(hardline)
        } else if (valueContent != null) {
            implicitParts.add(line)
        } else if (value.trailingComment != null) {
            implicitParts.add(text(" "))
        }
        implicitParts.add(printedValue)
        val implicitValue = alignWithSpaces(tabWidth, DConcat(implicitParts))
        if (isAbsolutelySingleLine(keyContent) && keyIsPlain) {
            return Docs.conditionalGroup(listOf(concat(printedKey, implicitValue)))
        }
        return Docs.conditionalGroup(listOf(concat(groupedKey, Docs.ifBreak(explicitValue, implicitValue, groupId))))
    }

    private fun printNextEmptyLine(): Doc {
        val node = node
        val parent = parent() ?: return EMPTY
        if (printedEmptyLines.add(node.position.end.offset) && isNextLineEmpty(node) && !shouldPrintEndComments(parent)) {
            return softline
        }
        return EMPTY
    }

    private fun isNextLineEmpty(node: YamlNode): Boolean {
        var newlines = 0
        for (i in node.position.end.offset - 1 until original.length) {
            if (i < 0) continue
            val c = original[i]
            if (c == '\n') newlines++
            if (newlines == 1 && !isJsWhitespace(c)) return false
            if (newlines == 2) return true
        }
        return false
    }

    private fun isPreviousLineEmpty(start: Int): Boolean {
        var idx = skipSpacesBack(start - 1)
        idx = skipNewlineBack(idx)
        idx = skipSpacesBack(idx)
        return idx != skipNewlineBack(idx)
    }

    private fun skipSpacesBack(from: Int): Int {
        var i = from
        while (i >= 0 && i < original.length && (original[i] == ' ' || original[i] == '\t')) i--
        return i
    }

    private fun skipNewlineBack(from: Int): Int {
        if (from < 0 || from >= original.length) return from
        val c = original[from]
        if (c == '\n' && from > 0 && original[from - 1] == '\r') return from - 2
        return if (c == '\n' || c == '\r' || c == ' ' || c == ' ') from - 1 else from
    }

    private fun isLastDescendant(): Boolean {
        val node = node
        if (node is Tag || node is Anchor || node is Comment) return false
        return stack.all { it.index < 0 || it.index == it.size - 1 }
    }

    private fun hasPrettierIgnore(): Boolean {
        val node = node
        if (node is DocumentBody) {
            val document = parent() as? Document ?: return false
            return document.head.endComments.lastOrNull()?.let(::isPrettierIgnore) ?: false
        }
        return node.leading.lastOrNull()?.let(::isPrettierIgnore) ?: false
    }

    private fun isAbsolutelySingleLine(node: ContentNode?): Boolean = when (node) {
        null, is Alias -> true
        is Plain, is QuoteValue -> node.position.start.line == node.position.end.line
        else -> false
    }

    private companion object {
        val ESCAPE_NOT_QUOTE = Regex("\\\\[^\"]")
        val LEADING_SPACE = Regex("^( *)[^\\n\\r ]", RegexOption.MULTILINE)

        /** Whether an empty line after [node] is kept, as Prettier keeps one after these. */
        fun printsNextEmptyLine(node: YamlNode) =
            node is Mapping || node is Sequence || node is Comment || node is Directive || node is MappingItem || node is SequenceItem

        fun isPrettierIgnore(comment: Comment) = jsTrim(comment.value) == "prettier-ignore"

        fun lastDescendant(node: YamlNode): YamlNode = node.children.lastOrNull()?.let { lastDescendant(it) } ?: node

        fun isInlineNode(node: YamlNode?) = when (node) {
            null, is Plain, is QuoteValue, is Alias, is FlowMapping, is FlowSequence -> true
            else -> false
        }

        fun shouldPrintEndComments(node: YamlNode) = node.ending.isNotEmpty() &&
            node !is DocumentHead && node !is DocumentBody && node !is FlowMapping && node !is FlowSequence

        fun isEmptyNode(node: YamlNode) = node.children.isEmpty() && node.leading.isEmpty() && node.middle.isEmpty() &&
            (node as? BlockValue)?.indicatorComment == null && node.trailing == null && node.ending.isEmpty()

        fun shouldPrintDocumentEndMarker(document: Document, next: Document?): Boolean {
            if (document.documentEndMarker || document.trailingComment != null) return true
            if (next == null) return false
            return next.head.directives.isNotEmpty() || next.head.endComments.isNotEmpty()
        }

        fun shouldPrintDocumentHeadEndMarker(document: Document): Boolean {
            val head = document.head
            return document.directivesEndMarker || head.directives.isNotEmpty() || head.endComments.isNotEmpty() ||
                head.trailingComment != null
        }
    }
}
