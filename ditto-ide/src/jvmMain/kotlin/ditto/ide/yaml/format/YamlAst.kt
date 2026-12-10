// Ported from yaml-unist-parser 3.2.0 (src/parse.ts, src/transforms/*, src/factories/*, src/attach.ts and
// src/utils/*), MIT licence, Copyright Ika <ikatyang@gmail.com> (https://github.com/ikatyang).
// Notices: ditto/ide/licenses/THIRD-PARTY.txt.
package ditto.ide.yaml.format

/** A line, column (both 1-based) and offset. Compared by identity where yaml-unist-parser does. */
internal class YamlPoint(val line: Int, val column: Int, val offset: Int)

/** A node's span; shared by reference between nodes where yaml-unist-parser shares it. */
internal class YamlPosition(var start: YamlPoint, var end: YamlPoint)

/** A yaml-unist-parser node: a class for each of its node types, the comments each type takes its interfaces. */
internal sealed class YamlNode(var position: YamlPosition) {
    var parent: YamlNode? = null

    /** Its child nodes in order, as yaml-unist-parser's `children`; none for a node without them. */
    open val children: List<YamlNode> get() = emptyList()
}

/** A node the comments on the lines before it attach to. */
internal interface Leading {
    val leadingComments: MutableList<Comment>
}

/** A node a comment after it, on its last line, attaches to. */
internal interface Trailing {
    var trailingComment: Comment?
}

/** A node that owns the comments after what it holds. */
internal interface Ending {
    val endComments: MutableList<Comment>
}

/** What the comments before [this] are, where it takes them; none where it does not. */
internal val YamlNode.leading: List<Comment> get() = (this as? Leading)?.leadingComments.orEmpty()

/** The comment after [this] on its last line, where it takes one. */
internal val YamlNode.trailing: Comment? get() = (this as? Trailing)?.trailingComment

/** The comments [this] owns after what it holds, where it takes them; none where it does not. */
internal val YamlNode.ending: List<Comment> get() = (this as? Ending)?.endComments.orEmpty()

/** The comments between [this]'s properties and it, where it is content; none where it is not. */
internal val YamlNode.middle: List<Comment> get() = (this as? ContentNode)?.middleComments.orEmpty()

internal class Root(position: YamlPosition, val documents: List<Document>) : YamlNode(position) {
    override val children: List<YamlNode> get() = documents
}

internal class Document(position: YamlPosition, val head: DocumentHead, val body: DocumentBody) : YamlNode(position), Trailing {
    override var trailingComment: Comment? = null
    var directivesEndMarker = false
    var documentEndMarker = false
    override val children: List<YamlNode> = listOf(head, body)
}

internal class DocumentHead(position: YamlPosition, val directives: List<Directive>) : YamlNode(position), Trailing, Ending {
    override var trailingComment: Comment? = null
    override val endComments = ArrayList<Comment>()
    override val children: List<YamlNode> get() = directives
}

internal class Directive(position: YamlPosition, val name: String, val parameters: List<String>) : YamlNode(position), Leading, Trailing {
    override val leadingComments = ArrayList<Comment>()
    override var trailingComment: Comment? = null
}

internal class Comment(position: YamlPosition, val value: String) : YamlNode(position)

internal class Tag(position: YamlPosition, val value: String) : YamlNode(position)

internal class Anchor(position: YamlPosition, val value: String?) : YamlNode(position)

/** A node holding at most one content node: a document body, mapping key or value, or sequence item. */
internal sealed class Holder(position: YamlPosition, val content: ContentNode?) : YamlNode(position) {
    override val children: List<YamlNode> = listOfNotNull(content)
}

internal class DocumentBody(position: YamlPosition, content: ContentNode?) : Holder(position, content), Ending {
    override val endComments = ArrayList<Comment>()
}

internal class MappingKey(position: YamlPosition, content: ContentNode?) : Holder(position, content), Trailing, Ending {
    override var trailingComment: Comment? = null
    override val endComments = ArrayList<Comment>()
}

internal class MappingValue(position: YamlPosition, content: ContentNode?) : Holder(position, content), Leading, Trailing, Ending {
    override val leadingComments = ArrayList<Comment>()
    override var trailingComment: Comment? = null
    override val endComments = ArrayList<Comment>()
}

internal class SequenceItem(position: YamlPosition, content: ContentNode?) : Holder(position, content), Leading, Trailing, Ending {
    override val leadingComments = ArrayList<Comment>()
    override var trailingComment: Comment? = null
    override val endComments = ArrayList<Comment>()
}

/** What a flow sequence holds: an item, or a pair written in it (`[a: b]`). */
internal sealed interface FlowSequenceEntry

internal class FlowSequenceItem(position: YamlPosition, content: ContentNode) : Holder(position, content), FlowSequenceEntry

/** A key and its value, in a block mapping or a flow one. */
internal sealed class PairNode(position: YamlPosition, val key: MappingKey, val value: MappingValue) : YamlNode(position), Leading {
    override val leadingComments = ArrayList<Comment>()
    override val children: List<YamlNode> = listOf(key, value)
}

internal class MappingItem(position: YamlPosition, key: MappingKey, value: MappingValue) : PairNode(position, key, value)

internal class FlowMappingItem(position: YamlPosition, key: MappingKey, value: MappingValue) : PairNode(position, key, value), FlowSequenceEntry

/** What comes before a content node: its tag, its anchor, and the comments between them and it. */
internal class Properties(val tag: Tag?, val anchor: Anchor?, val middleComments: MutableList<Comment>)

/** Content: a scalar, alias or collection, with its properties. */
internal sealed class ContentNode(position: YamlPosition, properties: Properties) : YamlNode(position), Leading {
    val tag = properties.tag
    val anchor = properties.anchor
    val middleComments = properties.middleComments
    override val leadingComments = ArrayList<Comment>()
}

internal class Alias(position: YamlPosition, properties: Properties, val value: String) : ContentNode(position, properties), Trailing {
    override var trailingComment: Comment? = null
}

internal class Plain(position: YamlPosition, properties: Properties, val value: String) : ContentNode(position, properties), Trailing {
    override var trailingComment: Comment? = null
}

/** A quoted scalar; [value] is its source, quotes and all. */
internal sealed class QuoteValue(position: YamlPosition, properties: Properties, val value: String) : ContentNode(position, properties), Trailing {
    override var trailingComment: Comment? = null
}

internal class QuoteDouble(position: YamlPosition, properties: Properties, value: String) : QuoteValue(position, properties, value)

internal class QuoteSingle(position: YamlPosition, properties: Properties, value: String) : QuoteValue(position, properties, value)

/** What a block scalar does with its final line breaks: `|`, `|+` and `|-`. */
internal enum class Chomping { CLIP, KEEP, STRIP }

/** A block scalar, folded or literal: its header's chomping and indent, and the comment after its header. */
internal sealed class BlockValue(
    position: YamlPosition,
    properties: Properties,
    val chomping: Chomping,
    val indent: Int?,
    val value: String,
    val indicatorComment: Comment?,
) : ContentNode(position, properties)

internal class BlockFolded(position: YamlPosition, properties: Properties, chomping: Chomping, indent: Int?, value: String, indicatorComment: Comment?) :
    BlockValue(position, properties, chomping, indent, value, indicatorComment)

internal class BlockLiteral(position: YamlPosition, properties: Properties, chomping: Chomping, indent: Int?, value: String, indicatorComment: Comment?) :
    BlockValue(position, properties, chomping, indent, value, indicatorComment)

internal class Mapping(position: YamlPosition, properties: Properties, val items: List<MappingItem>) : ContentNode(position, properties) {
    override val children: List<YamlNode> get() = items
}

internal class Sequence(position: YamlPosition, properties: Properties, val items: List<SequenceItem>) : ContentNode(position, properties), Ending {
    override val endComments = ArrayList<Comment>()
    override val children: List<YamlNode> get() = items
}

internal class FlowMapping(position: YamlPosition, properties: Properties, val items: List<FlowMappingItem>) :
    ContentNode(position, properties), Trailing, Ending {
    override var trailingComment: Comment? = null
    override val endComments = ArrayList<Comment>()
    override val children: List<YamlNode> get() = items
}

internal class FlowSequence(position: YamlPosition, properties: Properties, val items: List<FlowSequenceEntry>) :
    ContentNode(position, properties), Trailing, Ending {
    override var trailingComment: Comment? = null
    override val endComments = ArrayList<Comment>()
    override val children: List<YamlNode> = items.map {
        when (it) {
            is FlowSequenceItem -> it
            is FlowMappingItem -> it
        }
    }
}

/** yaml-unist-parser's parse with `uniqueKeys: false`; throws [YamlSyntaxError] or, on unexpected tokens, another exception. */
internal fun parseYamlAst(text: String): Root {
    val lines = LineCounter()
    val tokens = YamlParser(lines).parse(text)
    val documents = YamlComposer().compose(tokens, text.length)
    val context = UnistContext(text, lines)
    val docs = context.transformDocuments(documents, tokens)
    val comments = context.comments.sortedBy { it.position.start.offset }
    val root = Root(context.transformRange(0, text.length), docs)
    attachComments(root, comments)
    updatePositions(root)
    return root
}

private class UnistContext(val text: String, val lines: LineCounter) {
    val comments = ArrayList<Comment>()

    fun transformOffset(offset: Int): YamlPoint {
        val pos = lines.linePos(offset)
        return YamlPoint((pos ushr 32).toInt(), pos.toInt(), offset)
    }

    fun transformRange(start: Int, end: Int) = YamlPosition(transformOffset(start), transformOffset(end))

    fun transformComment(token: CstToken): Comment {
        val comment = Comment(transformRange(token.offset, token.offset + token.source.length), token.source.substring(1))
        comments.add(comment)
        return comment
    }

    /** Transforms the comments among [tokens], skipping spaces and newlines, and returns the other tokens. */
    fun extractComments(tokens: List<CstToken>?): List<CstToken> {
        val rest = ArrayList<CstToken>()
        for (token in tokens(tokens)) if (token.type == CstType.COMMENT) transformComment(token) else rest.add(token)
        return rest
    }

    fun transformDocuments(parsed: List<YDocument>, cstTokens: List<CstToken>): List<Document> {
        if (parsed.isEmpty()) return emptyList()
        class DocumentData(val tokensBeforeBody: List<CstToken>, val cstNode: DocumentToken?, val node: YDocument) {
            var tokensAfterBody = ArrayList<CstToken>()
            var documentEnd: DocEndToken? = null
        }
        val documents = ArrayList<DocumentData>()
        val bufferComments = ArrayList<CstToken>()
        val tokensBeforeBody = ArrayList<CstToken>()
        var current: DocumentData? = null
        fun create(cstNode: DocumentToken?): DocumentData {
            if (documents.size >= parsed.size) error("Unexpected 'document' token")
            val data = DocumentData(tokensBeforeBody + bufferComments, cstNode, parsed[documents.size])
            documents.add(data)
            tokensBeforeBody.clear()
            bufferComments.clear()
            return data
        }
        for (token in tokens(cstTokens)) {
            when {
                token is DocumentToken -> current = create(token)
                token.type == CstType.COMMENT -> bufferComments.add(token)
                token.type == CstType.DIRECTIVE -> {
                    tokensBeforeBody.addAll(bufferComments)
                    tokensBeforeBody.add(token)
                    bufferComments.clear()
                }
                token is DocEndToken -> {
                    val c = current
                    if (c == null || c.documentEnd != null) error("Unexpected 'doc-end' token")
                    c.tokensAfterBody = ArrayList(bufferComments)
                    bufferComments.clear()
                    c.documentEnd = token
                }
            }
        }
        if (tokensBeforeBody.isNotEmpty()) error("Unexpected '${tokensBeforeBody[0].type}' token")
        if (bufferComments.isNotEmpty()) {
            val c = current ?: create(null)
            c.tokensAfterBody.addAll(bufferComments)
            bufferComments.clear()
        }
        return documents.map { transformDocument(it.tokensBeforeBody, it.cstNode, it.node, it.tokensAfterBody, it.documentEnd) }
    }

    private fun transformDocument(
        before: List<CstToken>,
        cstNode: DocumentToken?,
        document: YDocument,
        after: List<CstToken>,
        documentEnd: DocEndToken?,
    ): Document {
        // Document head.
        val directives = ArrayList<Directive>()
        var endCommentCandidates = ArrayList<Comment>()
        var lastDirective: Directive? = null
        for (token in before) {
            if (token.type == CstType.COMMENT) {
                val comment = transformComment(token)
                val ld = lastDirective
                if (ld != null && ld.position.end.line == comment.position.start.line && ld.trailingComment == null) {
                    ld.trailingComment = comment
                    ld.position.end = comment.position.end
                } else {
                    endCommentCandidates.add(comment)
                }
            } else {
                val parts = jsTrim(token.source).split(Regex("[\t ]+"))
                val directive = Directive(
                    transformRange(token.offset, token.offset + token.source.length),
                    parts[0].removePrefix("%"),
                    parts.drop(1),
                )
                directives.add(directive)
                lastDirective = directive
                endCommentCandidates = ArrayList()
            }
        }
        var between = ArrayList<CstToken>()
        var docStart: CstToken? = null
        if (cstNode != null) {
            for (token in tokens(cstNode.start)) {
                between.add(token)
                if (docStart == null && token.type == CstType.DOC_START) {
                    for (t in between) if (t.type == CstType.COMMENT) endCommentCandidates.add(transformComment(t))
                    between = ArrayList()
                    docStart = token
                }
            }
        }
        val contents = document.contents
        var headStart = docStart?.offset ?: contents?.range?.get(0) ?: document.range[0]
        val headEnd = if (docStart != null) docStart.offset + docStart.source.length else headStart
        if (directives.isNotEmpty()) headStart = directives[0].position.start.offset
        val headPosition = transformRange(headStart, headEnd)
        var headTrailing: Comment? = null
        if (docStart != null && between.isNotEmpty()) {
            val first = between[0]
            if (first.type == CstType.COMMENT && transformOffset(first.offset).line == headPosition.end.line) {
                headTrailing = transformComment(first)
                between.removeAt(0)
            }
        }
        val head = DocumentHead(headPosition, directives)
        if (docStart != null) head.endComments.addAll(endCommentCandidates)
        head.trailingComment = headTrailing

        // Document body.
        val endComments = ArrayList<Comment>()
        val trailingComments = ArrayList<Comment>()
        val propTokens = ArrayList<CstToken>()
        for (token in between) {
            if (token.type == CstType.COMMENT || token.type == CstType.TAG || token.type == CstType.ANCHOR) propTokens.add(token)
            else error("Unexpected token type: ${token.type}")
        }
        for (token in extractComments(after)) error("Unexpected token type: ${token.type}")
        val docEndPoint = documentEnd?.let { transformOffset(it.offset) }
        if (cstNode != null) {
            for (token in tokens(cstNode.end, documentEnd?.end)) {
                if (token.type != CstType.COMMENT) error("Unexpected token type: ${token.type}")
                val comment = transformComment(token)
                if (docEndPoint != null) {
                    if (docEndPoint.line == comment.position.start.line) trailingComments.add(comment)
                    else if (comment.position.start.line < docEndPoint.line) endComments.add(comment)
                } else {
                    endComments.add(comment)
                }
            }
        }
        if (trailingComments.size > 1) error("Unexpected multiple document trailing comments")
        val content = if (contents != null &&
            (contents.range[0] < contents.range[1] || propTokens.any { it.type == CstType.TAG || it.type == CstType.ANCHOR })
        ) {
            transformNode(contents, propTokens)
        } else {
            for (token in extractComments(propTokens)) error("Unexpected token type in empty document body: ${token.type}")
            null
        }
        var origEnd = if (documentEnd != null) maxOf(0, documentEnd.offset - 1)
        else (document.range[2] until text.length).firstOrNull { !isJsWhitespace(text[it]) } ?: text.length
        if (origEnd > 0 && text[origEnd - 1] == '\r') origEnd--
        var origStart = content?.position?.start?.offset ?: origEnd
        if (docStart != null) {
            val docStartEnd = docStart.offset + docStart.source.length + 1
            if (origStart < docStartEnd && docStartEnd <= origEnd) origStart = docStartEnd
        }
        val bodyPosition = transformRange(origStart, origEnd)
        val documentEndPoint = documentEnd?.let { transformOffset(it.offset + it.source.length) } ?: bodyPosition.end
        val body = DocumentBody(bodyPosition, content)
        body.endComments.addAll(endComments)

        val doc = Document(YamlPosition(head.position.start, documentEndPoint), head, body)
        doc.directivesEndMarker = docStart != null
        doc.documentEndMarker = documentEnd != null
        doc.trailingComment = trailingComments.lastOrNull()
        return doc
    }

    fun transformNode(node: YNode, props: List<CstToken>): ContentNode = when (node) {
        is YAlias -> transformAlias(node, props)
        is YCollection -> when {
            node.isMap && node.flow -> transformFlowMap(node, props)
            node.isMap -> transformMap(node, props)
            node.flow -> transformFlowSeq(node, props)
            else -> transformSeq(node, props)
        }
        is YScalar -> when (node.type) {
            ScalarType.BLOCK_FOLDED, ScalarType.BLOCK_LITERAL -> transformBlockValue(node, props)
            ScalarType.PLAIN -> transformPlain(node, props)
            ScalarType.QUOTE_DOUBLE, ScalarType.QUOTE_SINGLE -> transformQuoteValue(node, props)
            null -> error("Unexpected scalar type: null")
        }
    }

    private fun isEmptyNode(node: YNode?, props: List<CstToken>) =
        node == null || (node.range[0] == node.range[1] && props.all { it.type == CstType.COMMENT })

    /** [node]'s content, or null where it is empty, its comments taken. */
    private fun transformContent(node: YNode?, props: List<CstToken>): ContentNode? {
        if (node == null || isEmptyNode(node, props)) {
            extractComments(props)
            return null
        }
        return transformNode(node, props)
    }

    private fun transformContentProperties(node: YNode, tokens: List<CstToken>): Properties {
        val middleComments = ArrayList<Comment>()
        var firstTagOrAnchor: IntArray? = null
        var tag: Tag? = null
        var anchor: Anchor? = null
        for (token in tokens) {
            val start = token.offset
            val end = token.offset + token.source.length
            when (token.type) {
                CstType.TAG -> {
                    if (firstTagOrAnchor == null) firstTagOrAnchor = intArrayOf(start, end)
                    var resolved = node.tag ?: token.source.substring(if (token.source.startsWith("!!")) 2 else 1)
                    if (resolved == "!") resolved = "tag:yaml.org,2002:str"
                    tag = Tag(transformRange(start, end), resolved)
                }
                CstType.ANCHOR -> {
                    if (firstTagOrAnchor == null) firstTagOrAnchor = intArrayOf(start, end)
                    anchor = Anchor(transformRange(start, end), node.anchor)
                }
                CstType.COMMENT -> {
                    val comment = transformComment(token)
                    val first = firstTagOrAnchor
                    if (first != null && first[0] <= start && end <= node.range[0]) middleComments.add(comment)
                }
                else -> error("Unexpected content property token type: ${token.type}")
            }
        }
        return Properties(tag, anchor, middleComments)
    }

    private fun transformAlias(alias: YAlias, props: List<CstToken>): Alias {
        for (token in extractComments((alias.srcToken ?: error("Expected alias srcToken")).end)) error("Unexpected token type in alias end: ${token.type}")
        return Alias(transformRange(alias.range[0], alias.range[1]), transformContentProperties(alias, props), alias.source)
    }

    private fun transformPlain(plain: YScalar, props: List<CstToken>): Plain {
        if (plain.range[0] == plain.range[1]) {
            var i = plain.range[0] - 1
            while (i >= 0 && isJsWhitespace(text[i])) i--
            return Plain(transformRange(i + 1, i + 1), transformContentProperties(plain, props), "")
        }
        val src = plain.srcToken
        if (src == null || src.type != CstType.SCALAR) error("Expected plain scalar srcToken")
        for (token in extractComments(src.end)) error("Unexpected token type in plain scalar end: ${token.type}")
        return Plain(transformRange(plain.range[0], plain.range[1]), transformContentProperties(plain, props), plain.source)
    }

    private fun transformQuoteValue(quote: YScalar, props: List<CstToken>): QuoteValue {
        val double = quote.type == ScalarType.QUOTE_DOUBLE
        val tokenType = if (double) CstType.DOUBLE_QUOTED_SCALAR else CstType.SINGLE_QUOTED_SCALAR
        val src = quote.srcToken
        if (src == null || src.type != tokenType) error("Expected $tokenType srcToken")
        for (token in extractComments(src.end)) error("Unexpected token type in quote value end: ${token.type}")
        val position = transformRange(quote.range[0], quote.range[1])
        val properties = transformContentProperties(quote, props)
        return if (double) QuoteDouble(position, properties, quote.source) else QuoteSingle(position, properties, quote.source)
    }

    private fun transformBlockValue(block: YScalar, props: List<CstToken>): BlockValue {
        val src = block.srcToken as? BlockScalarToken ?: error("Expected block scalar srcToken")
        var header: CstToken? = null
        var indicatorComment: Comment? = null
        for (token in tokens(src.props)) {
            when (token.type) {
                CstType.COMMENT -> indicatorComment = transformComment(token)
                CstType.BLOCK_SCALAR_HEADER -> header = token
                else -> error("Unexpected token type in block value end: ${token.type}")
            }
        }
        if (header == null) error("Expected block scalar header token")
        var indent: Int? = null
        var chomping = Chomping.CLIP
        val parsed = BLOCK_HEADER.find(header.source)
        if (parsed != null) {
            val digits = parsed.groupValues[2]
            indent = if (digits.isNotEmpty()) digits.toInt() else null
            val chomp = parsed.groupValues[3].ifEmpty { parsed.groupValues[1] }
            chomping = if (chomp == "+") Chomping.KEEP else if (chomp == "-") Chomping.STRIP else Chomping.CLIP
        }
        val position = transformRange(block.range[0], block.range[1])
        val properties = transformContentProperties(block, props)
        return if (block.type == ScalarType.BLOCK_FOLDED) BlockFolded(position, properties, chomping, indent, block.source, indicatorComment)
        else BlockLiteral(position, properties, chomping, indent, block.source, indicatorComment)
    }

    /** [collection]'s source token, of the shape its kind has. */
    private inline fun <reified T : CollectionToken> srcOf(collection: YCollection, what: String): T =
        collection.srcToken as? T ?: error("Expected $what")

    private fun transformMap(map: YCollection, props: List<CstToken>): Mapping {
        val srcItems = srcOf<BlockMapToken>(map, "block mapping srcToken").items
        val items = map.items.mapIndexed { i, pair -> transformPair(pair as? YPair ?: error("Expected a pair in a mapping"), srcItems.getOrNull(i), ::MappingItem) }
        for (i in map.items.size until srcItems.size) {
            for (token in extractComments(srcItems[i].start)) error("Unexpected token type in collection item start: ${token.type}")
        }
        return Mapping(YamlPosition(items.first().position.start, items.last().position.end), transformContentProperties(map, props), items)
    }

    private fun transformSeq(seq: YCollection, props: List<CstToken>): Sequence {
        val srcItems = srcOf<BlockSeqToken>(seq, "block sequence srcToken").items
        val items = seq.items.mapIndexed { i, itemNode ->
            val srcItem = srcItems.getOrNull(i) ?: error("Cannot read properties of undefined (reading 'start')")
            val propTokens = ArrayList<CstToken>()
            var seqItemInd: CstToken? = null
            for (token in tokens(srcItem.start)) {
                when (token.type) {
                    CstType.COMMENT, CstType.TAG, CstType.ANCHOR -> propTokens.add(token)
                    CstType.SEQ_ITEM_IND -> seqItemInd = token
                    else -> error("Unexpected token type in sequence item start: ${token.type}")
                }
            }
            val item = transformItemValue(itemNode, propTokens)
            val start = seqItemInd?.let { transformOffset(it.offset) } ?: item?.position?.start
                ?: error("Cannot read properties of null (reading 'position')")
            val end = item?.position?.end ?: seqItemInd?.let { transformOffset(it.offset + it.source.length) }
                ?: error("Cannot read properties of null (reading 'offset')")
            SequenceItem(YamlPosition(start, end), item)
        }
        for (i in seq.items.size until srcItems.size) {
            for (token in extractComments(srcItems[i].start)) error("Unexpected token type in collection item start: ${token.type}")
        }
        return Sequence(YamlPosition(items.first().position.start, items.last().position.end), transformContentProperties(seq, props), items)
    }

    private fun transformItemValue(itemNode: YItem, props: List<CstToken>): ContentNode? = when (itemNode) {
        is YNode -> transformContent(itemNode, props)
        is YPair -> {
            val mappingItem = transformPair(itemNode, itemNode.srcToken, ::MappingItem)
            Mapping(mappingItem.position, transformContentProperties(itemNode.key, props), listOf(mappingItem))
        }
    }

    private fun transformFlowMap(map: YCollection, props: List<CstToken>): FlowMapping {
        val src = srcOf<FlowCollectionToken>(map, "flow-collection CST node for flow map")
        val srcItems = src.items
        val items = map.items.mapIndexed { i, pair ->
            transformPair(pair as? YPair ?: error("Expected a pair in a flow mapping"), srcItems.getOrNull(i), ::FlowMappingItem)
        }
        for (i in map.items.size until srcItems.size) {
            for (token in extractComments(srcItems[i].start)) {
                if (token.type != CstType.COMMA) error("Unexpected token type in collection item start: ${token.type}")
            }
        }
        var endToken: CstToken? = null
        for (token in extractComments(src.end)) {
            if (token.type == CstType.FLOW_MAP_END) endToken = token else error("Unexpected token type in flow map end: ${token.type}")
        }
        if (endToken == null) error("Expected flow-map-end token")
        return FlowMapping(transformRange(src.open.offset, endToken.offset + endToken.source.length), transformContentProperties(map, props), items)
    }

    private fun transformFlowSeq(seq: YCollection, props: List<CstToken>): FlowSequence {
        val src = srcOf<FlowCollectionToken>(seq, "flow-collection CST node for flow sequence")
        val srcItems = src.items
        val items = seq.items.mapIndexed<YItem, FlowSequenceEntry> { i, item ->
            val srcItem = srcItems.getOrNull(i)
            // A pair written in the sequence (`[a: b]`), which yaml composes as a map of one pair with no source token.
            val written = (item as? YCollection)?.takeIf { it.srcToken == null && it.isMap }?.items?.singleOrNull() as? YPair
            when (item) {
                is YPair -> transformPair(item, srcItem, ::FlowMappingItem)
                is YNode -> if (written != null && written.srcToken === srcItem) transformPair(written, srcItem, ::FlowMappingItem) else {
                    val propTokens = ArrayList<CstToken>()
                    for (token in tokens((srcItem ?: error("Cannot read properties of undefined (reading 'start')")).start)) {
                        when (token.type) {
                            CstType.COMMENT, CstType.TAG, CstType.ANCHOR -> propTokens.add(token)
                            CstType.COMMA -> {}
                            else -> error("Unexpected token type in sequence item start: ${token.type}")
                        }
                    }
                    val n = transformNode(item, propTokens)
                    FlowSequenceItem(YamlPosition(n.position.start, n.position.end), n)
                }
            }
        }
        for (i in seq.items.size until srcItems.size) {
            for (token in extractComments(srcItems[i].start)) {
                if (token.type != CstType.COMMA) error("Unexpected token type in collection item start: ${token.type}")
            }
        }
        var endToken: CstToken? = null
        for (token in tokens(src.end)) {
            when (token.type) {
                CstType.COMMENT -> transformComment(token)
                CstType.FLOW_SEQ_END -> endToken = token
                else -> error("Unexpected token type in flow seq end: ${token.type}")
            }
        }
        if (endToken == null) error("Expected flow-seq-end token")
        return FlowSequence(transformRange(src.open.offset, endToken.offset + endToken.source.length), transformContentProperties(seq, props), items)
    }

    private fun <P : PairNode> transformPair(pair: YPair, srcItem: CstItem?, make: (YamlPosition, MappingKey, MappingValue) -> P): P {
        if (srcItem == null) error("Cannot read properties of undefined (reading 'start')")
        val keyPropTokens = ArrayList<CstToken>()
        var explicitKeyInd: CstToken? = null
        for (token in tokens(srcItem.start)) {
            when (token.type) {
                CstType.COMMENT, CstType.TAG, CstType.ANCHOR -> keyPropTokens.add(token)
                CstType.EXPLICIT_KEY_IND -> explicitKeyInd = token
                CstType.COMMA -> {}
                else -> error("Unexpected token type in collection item start: ${token.type}")
            }
        }
        val valuePropTokens = ArrayList<CstToken>()
        var mapValueInd: CstToken? = null
        for (token in tokens(srcItem.sep)) {
            when (token.type) {
                CstType.COMMENT, CstType.TAG, CstType.ANCHOR -> valuePropTokens.add(token)
                CstType.MAP_VALUE_IND -> mapValueInd = token
                else -> error("Unexpected token type in collection item sep: ${token.type}")
            }
        }
        val keyStart = explicitKeyInd?.offset ?: srcItem.key?.offset ?: mapValueInd?.offset
            ?: srcItem.value?.offset ?: error("Cannot read properties of undefined (reading 'offset')")
        val keyEnd = when {
            srcItem.key != null -> pair.key.range[1]
            explicitKeyInd != null -> explicitKeyInd.offset + explicitKeyInd.source.length
            else -> keyStart
        }
        val pairValue = pair.value
        val valueRange = pairValue?.let {
            val valueStart = mapValueInd?.offset ?: srcItem.value?.offset ?: it.range[0]
            val valueEnd = when {
                srcItem.value != null -> it.range[1]
                mapValueInd != null -> mapValueInd.offset + mapValueInd.source.length
                else -> valueStart
            }
            valueStart to valueEnd
        }

        val keyContent = transformContent(pair.key, keyPropTokens)
        val valueContent = transformContent(pairValue, valuePropTokens)
        val mappingKey = MappingKey(transformRange(keyStart, keyContent?.position?.end?.offset ?: keyEnd), keyContent)
        val mappingValue = when {
            valueRange != null -> MappingValue(transformRange(valueRange.first, valueContent?.position?.end?.offset ?: (valueRange.first + 1)), valueContent)
            valueContent != null -> MappingValue(transformRange(valueContent.position.start.offset, valueContent.position.end.offset), valueContent)
            else -> null
        }
        val position = YamlPosition(mappingKey.position.start, mappingValue?.position?.end ?: mappingKey.position.end)
        val end = mappingKey.position.end
        return make(position, mappingKey, mappingValue ?: MappingValue(YamlPosition(end, end), null))
    }

    companion object {
        val BLOCK_HEADER = Regex("([+-]?)(\\d*)([+-]?)$")

        /** The tokens of [lists] without spaces and newlines. */
        fun tokens(vararg lists: List<CstToken>?): List<CstToken> =
            lists.flatMap { it.orEmpty() }.filter { it.type != CstType.SPACE && it.type != CstType.NEWLINE }
    }
}

internal fun jsTrim(s: String) = s.trim { isJsWhitespace(it) }

private fun defineParents(node: YamlNode, parent: YamlNode?) {
    node.children.forEach { defineParents(it, node) }
    if (node is ContentNode) {
        node.anchor?.let { defineParents(it, node) }
        node.tag?.let { defineParents(it, node) }
    }
    node.leading.forEach { defineParents(it, node) }
    node.middle.forEach { defineParents(it, node) }
    if (node is BlockValue) node.indicatorComment?.let { defineParents(it, node) }
    node.trailing?.let { defineParents(it, node) }
    node.ending.forEach { defineParents(it, node) }
    node.parent = parent
}

private class NodeTableEntry {
    var comment: Comment? = null
    var leadingAttachableNode: YamlNode? = null
    var trailingAttachableNode: YamlNode? = null
    var trailingNode: YamlNode? = null
}

private fun attachComments(root: Root, comments: List<Comment>) {
    defineParents(root, null)
    val table = Array(root.position.end.line) { NodeTableEntry() }
    for (comment in comments) table[comment.position.start.line - 1].comment = comment
    initNodeTable(table, root)
    val restDocuments = ArrayDeque(root.documents)
    for (comment in comments.filter { it.parent == null }) {
        while (restDocuments.size > 1 && comment.position.start.line > restDocuments.first().position.end.line) restDocuments.removeFirst()
        attachComment(comment, table, restDocuments.first())
    }
}

private fun initNodeTable(table: Array<NodeTableEntry>, node: YamlNode) {
    if (node.position.start.offset == node.position.end.offset) return
    if (node is Leading) {
        val start = node.position.start
        val current = table[start.line - 1].leadingAttachableNode
        if (current == null || start.column < current.position.start.column) table[start.line - 1].leadingAttachableNode = node
    }
    if (node is Trailing && node.position.end.column > 1 && node !is Document && node !is DocumentHead) {
        val end = node.position.end
        val current = table[end.line - 1].trailingAttachableNode
        if (current == null || end.column >= current.position.end.column) table[end.line - 1].trailingAttachableNode = node
    }
    if (node !is Root && node !is Document && node !is DocumentHead && node !is DocumentBody) {
        val start = node.position.start
        val end = node.position.end
        val lines = if (start.line == end.line) listOf(end.line) else listOf(end.line, start.line)
        for (line in lines) {
            val current = table[line - 1].trailingNode
            if (current == null || end.column >= current.position.end.column) table[line - 1].trailingNode = node
        }
    }
    node.children.forEach { initNodeTable(table, it) }
}

private fun attachComment(comment: Comment, table: Array<NodeTableEntry>, document: Document) {
    val commentLine = comment.position.start.line
    val trailingAttachable = table[commentLine - 1].trailingAttachableNode
    if (trailingAttachable is Trailing) {
        if (trailingAttachable.trailingComment != null) error("Unexpected multiple trailing comment")
        defineParents(comment, trailingAttachable)
        trailingAttachable.trailingComment = comment
        return
    }
    var line = commentLine
    while (line >= document.position.start.line) {
        val trailingNode = table[line - 1].trailingNode
        var current: YamlNode
        if (trailingNode == null) {
            val lineComment = table[line - 1].comment
            if (line != commentLine && lineComment != null) {
                current = lineComment.parent ?: error("Cannot read properties of undefined (reading 'type')")
            } else {
                line--
                continue
            }
        } else {
            current = trailingNode
        }
        if (current is Sequence) current = current.items[0]
        if (current is Mapping) current = current.items[0]
        if (current is MappingItem) current = if (isExplicitMappingKey(current.key)) current.key else current.value
        while (true) {
            if (current is Ending && shouldOwnEndComment(current, comment)) {
                defineParents(comment, current)
                current.endComments.add(comment)
                return
            }
            current = current.parent ?: break
        }
        break
    }
    for (l in commentLine + 1..document.position.end.line) {
        val leadingAttachable = table[l - 1].leadingAttachableNode
        if (leadingAttachable is Leading) {
            defineParents(comment, leadingAttachable)
            leadingAttachable.leadingComments.add(comment)
            return
        }
    }
    defineParents(comment, document.body)
    document.body.endComments.add(comment)
}

private fun shouldOwnEndComment(node: YamlNode, comment: Comment): Boolean {
    if (node.position.start.offset < comment.position.start.offset && node.position.end.offset > comment.position.end.offset) {
        if (node is FlowMapping || node is FlowSequence) {
            val children = node.children
            return children.isEmpty() || comment.position.start.line > children.last().position.end.line
        }
    }
    if (comment.position.end.offset < node.position.end.offset) return false
    return when (node) {
        is SequenceItem -> comment.position.start.column > node.position.start.column
        is MappingKey -> pairPartOwns(node, comment) && isExplicitMappingKey(node)
        is MappingValue -> pairPartOwns(node, comment)
        else -> false
    }
}

/** Whether a mapping key or value takes [comment] after it: indented past its pair, and holding no block scalar. */
private fun pairPartOwns(node: Holder, comment: Comment): Boolean {
    val pair = node.parent ?: error("Cannot read properties of undefined (reading 'position')")
    return comment.position.start.column > pair.position.start.column && node.content !is BlockValue
}

private fun isExplicitMappingKey(node: YamlNode): Boolean {
    val children = node.children
    return node.position.start !== node.position.end &&
        (children.isEmpty() || node.position.start.offset != children[0].position.start.offset)
}

private fun updatePositions(node: YamlNode) {
    val children = node.children
    children.forEach { updatePositions(it) }
    if (node is Document) {
        val head = node.head
        val body = node.body
        if (head.position.start.offset == head.position.end.offset) {
            head.position.start = body.position.start
            head.position.end = body.position.start
        } else if (body.position.start.offset == body.position.end.offset) {
            body.position.start = head.position.end
            body.position.end = head.position.end
        }
    }
    val position = node.position
    var reducedStart = position.start
    var reducedEnd = position.end
    fun updateStart(p: YamlPoint) {
        if (p.offset < reducedStart.offset) {
            reducedStart = p
            position.start = p
        }
    }
    fun updateEnd(p: YamlPoint) {
        if (p.offset > reducedEnd.offset) {
            reducedEnd = p
            position.end = p
        }
    }
    val endComments = node.ending
    if (endComments.isNotEmpty()) {
        updateStart(endComments[0].position.start)
        updateEnd(endComments.last().position.end)
    }
    if (children.isNotEmpty()) {
        val first = children[0]
        val last = children.last()
        updateStart(first.position.start)
        updateEnd(last.position.end)
        first.leading.firstOrNull()?.let { updateStart(it.position.start) }
        if (first is ContentNode) {
            first.tag?.let { updateStart(it.position.start) }
            first.anchor?.let { updateStart(it.position.start) }
        }
        last.trailing?.let { updateEnd(it.position.end) }
    }
}
