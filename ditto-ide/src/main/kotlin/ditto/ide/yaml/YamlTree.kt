// Ported from IntelliJ IDEA's YAML plugin (YAMLParser, YAMLElementTypes) and platform (PsiBuilderImpl), intellij-community
// idea/253.30387.90 (Apache License 2.0, Copyright 2000-2025 JetBrains s.r.o. and contributors). Notices: ditto/ide/licenses/THIRD-PARTY.txt.
package ditto.ide.yaml

import ditto.ide.yaml.YamlTokenTypes.COLON
import ditto.ide.yaml.YamlTokenTypes.COMMENT
import ditto.ide.yaml.YamlTokenTypes.EOL
import ditto.ide.yaml.YamlTokenTypes.INDENT
import ditto.ide.yaml.YamlTokenTypes.SCALAR_EOL
import ditto.ide.yaml.YamlTokenTypes.TEXT
import ditto.ide.yaml.YamlTokenTypes.WHITESPACE

/** The kinds of node IntelliJ IDEA's YAML parser makes (its YAMLElementTypes, idea/253.30387.90). */
internal object YamlElements {
    val FILE = YamlType("FILE")
    val ERROR = YamlType("ERROR_ELEMENT")
    val DOCUMENT = YamlType("Document ---")
    val KEY_VALUE_PAIR = YamlType("Key value pair")
    val HASH = YamlType("Hash")
    val ARRAY = YamlType("Array")
    val SEQUENCE_ITEM = YamlType("Sequence item")
    val COMPOUND_VALUE = YamlType("Compound value")
    val MAPPING = YamlType("Mapping")
    val SEQUENCE = YamlType("Sequence")
    val SCALAR_LIST_VALUE = YamlType("Scalar list value")
    val SCALAR_TEXT_VALUE = YamlType("Scalar text value")
    val SCALAR_PLAIN_VALUE = YamlType("Scalar plain style")
    val SCALAR_QUOTED_STRING = YamlType("Scalar quoted string")
    val ANCHOR_NODE = YamlType("Anchor node")
    val ALIAS_NODE = YamlType("Alias node")

    val EOL_ELEMENTS = setOf(EOL, SCALAR_EOL)
    val SPACE_ELEMENTS = EOL_ELEMENTS + setOf(WHITESPACE, INDENT)
    val BLANK_ELEMENTS = SPACE_ELEMENTS + COMMENT
    val SCALAR_VALUES = setOf(YamlTokenTypes.SCALAR_LIST, YamlTokenTypes.SCALAR_TEXT, TEXT, YamlTokenTypes.SCALAR_STRING, YamlTokenTypes.SCALAR_DSTRING, SCALAR_LIST_VALUE)

    /** The values (IntelliJ's YAMLValue): compound ones and scalars, and aliases. */
    val COMPOUND = setOf(COMPOUND_VALUE, MAPPING, SEQUENCE, HASH, ARRAY)
    val SCALARS = setOf(SCALAR_LIST_VALUE, SCALAR_TEXT_VALUE, SCALAR_PLAIN_VALUE, SCALAR_QUOTED_STRING)
    val VALUES = COMPOUND + SCALARS + ALIAS_NODE
}

/** A node of the tree: a token, or a composite holding the nodes from [start] to [end]. */
internal class YamlNode(val type: YamlType, val start: Int, var end: Int, val token: Boolean) {
    var parent: YamlNode? = null
    val children = ArrayList<YamlNode>()

    val prev: YamlNode? get() = parent?.children?.let { siblings -> siblings.getOrNull(siblings.indexOf(this) - 1) }
    val next: YamlNode? get() = parent?.children?.let { siblings -> siblings.indexOf(this).let { if (it + 1 < siblings.size) siblings[it + 1] else null } }
    val first: YamlNode? get() = children.firstOrNull()
    val last: YamlNode? get() = children.lastOrNull()

    fun text(source: String): String = source.substring(start, end)

    /** The leaf before this node in the whole tree. */
    fun prevLeaf(): YamlNode? {
        var node: YamlNode = this
        while (true) {
            val before = node.prev
            if (before != null) {
                var leaf: YamlNode = before
                while (!leaf.token && leaf.children.isNotEmpty()) leaf = leaf.children.last()
                return leaf
            }
            node = node.parent ?: return null
        }
    }

    /** This node and those under it, depth first, as IntelliJ walks a PSI tree. */
    fun descendants(): Sequence<YamlNode> = sequence {
        yield(this@YamlNode)
        for (child in children) yieldAll(child.descendants())
    }
}

/** The tokens of [text] as IntelliJ's YAML lexer reads it (YAMLFlexLexer: runs of TEXT made one). */
internal fun yamlTokens(text: String): List<Triple<YamlType, Int, Int>> {
    val lexer = YamlLexer(null as java.io.Reader?)
    lexer.cleanMyState()
    lexer.reset(text, 0, text.length, 0)
    val out = ArrayList<Triple<YamlType, Int, Int>>()
    while (true) {
        val type = lexer.advance() ?: break
        val start = lexer.tokenStart
        val end = lexer.tokenEnd
        val last = out.lastOrNull()
        if (type === TEXT && last != null && last.first === TEXT && last.third == start) out[out.lastIndex] = Triple(TEXT, last.second, end)
        else out += Triple(type, start, end)
    }
    return out
}

/**
 * IntelliJ's PsiBuilder as the YAML parser uses it (PsiBuilderImpl, idea/253.30387.90): white space and comments are
 * passed by as tokens are asked for; markers start, are dropped, rolled back to or done; and as the tree is built each
 * marker's edges are moved over the white space and comments beside them by its binder (a start after them, an end
 * before them, unless told otherwise).
 */
internal class YamlBuilder(private val text: String) {
    private val tokens = yamlTokens(text)
    private val count = tokens.size
    private var current = 0

    private fun ignored(type: YamlType) = type === WHITESPACE || type === COMMENT

    /** Where a binder puts an edge among the [tokens] of white space and comment beside it. */
    fun interface Binder {
        fun edge(tokens: List<YamlType>): Int
    }

    private val leftDefault = Binder { it.size }
    private val rightDefault = Binder { 0 }

    open inner class Item(var lexeme: Int)

    inner class Marker(lexeme: Int) : Item(lexeme) {
        var type: YamlType? = null
        var done: Done? = null
        var left: Binder = leftDefault
        var right: Binder = rightDefault

        fun drop() {
            production.removeAt(production.lastIndexOf(this))
        }

        fun rollbackTo() {
            current = lexeme
            val at = production.lastIndexOf(this)
            while (production.size > at) production.removeAt(production.lastIndex)
        }

        fun done(type: YamlType) {
            this.type = type
            Done(this, current).also { done = it; production += it }
        }

        fun error() = done(YamlElements.ERROR)

        fun binders(left: Binder, right: Binder) {
            this.left = left
            this.right = right
        }
    }

    inner class Done(val marker: Marker, lexeme: Int) : Item(lexeme)

    private val production = ArrayList<Item>()

    private fun skip() {
        while (current < count && ignored(tokens[current].first)) current++
    }

    fun eof(): Boolean {
        skip()
        return current >= count
    }

    fun tokenType(): YamlType? = if (eof()) null else tokens[current].first

    fun advance() {
        if (eof()) return
        current++
    }

    fun mark(): Marker {
        if (production.isNotEmpty()) skip()
        return Marker(current).also { production += it }
    }

    fun lookAhead(steps: Int): YamlType? {
        var cur = forward(current)
        repeat(steps) { cur = forward(cur + 1) }
        return if (cur < count) tokens[cur].first else null
    }

    private fun forward(from: Int): Int {
        var i = from
        while (i < count && ignored(tokens[i].first)) i++
        return i
    }

    fun rawLookup(steps: Int): YamlType? = (current + steps).let { if (it in 0 until count) tokens[it].first else null }

    fun rawTokenTypeStart(steps: Int): Int {
        val cur = current + steps
        if (cur < 0) return -1
        if (cur >= count) return text.length
        return tokens[cur].second
    }

    fun currentOffset(): Int = if (eof()) text.length else tokens[current].second

    /** The tree the production makes, its edges balanced over white space and comments. */
    fun tree(): YamlNode {
        balance()
        val root = (production.first() as Marker)
        val stack = ArrayList<YamlNode>()
        var top: YamlNode? = null
        var token = 0
        fun offset(lexeme: Int) = if (lexeme < count) tokens[lexeme].second else text.length
        fun leavesTo(lexeme: Int) {
            val top = stack.last()
            while (token < lexeme && token < count) {
                val (type, start, end) = tokens[token++]
                top.children += YamlNode(type, start, end, true).also { it.parent = top }
            }
        }
        for ((i, item) in production.withIndex()) {
            when (item) {
                is Marker -> {
                    if (stack.isNotEmpty()) leavesTo(item.lexeme)
                    val node = YamlNode(item.type!!, offset(item.lexeme), offset(item.lexeme), false)
                    stack.lastOrNull()?.let { parent -> parent.children += node; node.parent = parent }
                    if (top == null) top = node
                    stack += node
                }
                is Done -> {
                    leavesTo(if (i == production.lastIndex) count else item.lexeme)
                    val node = stack.removeAt(stack.lastIndex)
                    node.end = offset(if (i == production.lastIndex) count else item.lexeme)
                }
            }
        }
        check(root.done != null && stack.isEmpty()) { "the YAML tree's markers do not balance" }
        return top ?: error("no tree")
    }

    /** PsiBuilderImpl.balanceWhiteSpaces: each edge but the root's, moved over the white space and comments by its binder. */
    private fun balance() {
        var last = 0
        for (i in 1 until production.size - 1) {
            val item = production[i]
            val done = item is Done
            val binder = if (item is Done) item.marker.right else (item as Marker).left
            val lexeme = item.lexeme
            val previous = production[i - 1].lexeme
            var wsStart = maxOf(lexeme, last)
            while (wsStart > previous && ignored(tokens[wsStart - 1].first)) wsStart--
            val wsEnd = forward(lexeme)
            if (wsStart != wsEnd) {
                item.lexeme = wsStart + binder.edge((wsStart until wsEnd).map { tokens[it].first })
            } else if (lexeme < wsStart) {
                item.lexeme = wsStart
            }
            last = item.lexeme
            check(done || item is Marker)
        }
    }

    companion object {
        /** IntelliJ's YAML parser's binder for a block node's start: before its first comment, else after the white space. */
        val BEFORE_COMMENT = Binder { tokens -> tokens.indexOf(COMMENT).let { if (it != -1) it else tokens.size } }
        val ALL = Binder { it.size }
    }
}

/** IntelliJ IDEA's YAML parser (YAMLParser, idea/253.30387.90), over [YamlBuilder]. */
internal class YamlParser(private val builder: YamlBuilder) {
    private var eolSeen = false
    private var indent = 0
    private var afterLastEol: YamlBuilder.Marker? = null
    private val stopTokens = ArrayList<Set<YamlType>>()

    fun parse(): YamlNode {
        val file = mark()
        parseFile()
        file.done(YamlElements.FILE)
        return builder.tree()
    }

    private fun parseFile() {
        val marker = mark()
        passJunk()
        if (builder.tokenType() !== YamlTokenTypes.DOCUMENT_MARKER) {
            dropEolMarker()
            marker.rollbackTo()
        } else {
            marker.drop()
        }
        do {
            parseDocument()
            passJunk()
        } while (!builder.eof())
        dropEolMarker()
    }

    private fun parseDocument() {
        val marker = mark()
        if (builder.tokenType() === YamlTokenTypes.DOCUMENT_MARKER) advance()
        parseBlockNode(indent, false)
        dropEolMarker()
        marker.done(YamlElements.DOCUMENT)
    }

    private fun parseBlockNode(indent: Int, insideSequence: Boolean) {
        if (tokenType() === EOL) {
            advance()
            if (tokenType() === INDENT) advance()
        }
        val marker = mark()
        passJunk()
        var endOfNode: YamlBuilder.Marker? = null
        var nodeType: YamlType? = null
        if (tokenType() === YamlTokenTypes.TAG && builder.lookAhead(1) === EOL) advance()
        var items = 0
        while (!eof() && (isJunk() || !eolSeen || this.indent + indentBonus(insideSequence) >= indent)) {
            if (isJunk()) {
                advance()
                continue
            }
            if (stopTokens.isNotEmpty() && tokenType() in stopTokens.last()) {
                rollBackToEol()
                break
            }
            items++
            val parsed = parseSingleStatement(if (eolSeen) this.indent else indent, indent)
            if (nodeType == null) {
                nodeType = when {
                    parsed === YamlElements.SEQUENCE_ITEM -> YamlElements.SEQUENCE
                    parsed === YamlElements.KEY_VALUE_PAIR -> YamlElements.MAPPING
                    items > 1 -> YamlElements.COMPOUND_VALUE
                    else -> null
                }
            }
            endOfNode?.drop()
            endOfNode = mark()
        }
        if (endOfNode != null) {
            dropEolMarker()
            endOfNode.rollbackTo()
        } else {
            rollBackToEol()
        }
        includeBlockEmptyTail(indent)
        if (nodeType != null) {
            marker.done(nodeType)
            marker.binders(YamlBuilder.BEFORE_COMMENT, YamlBuilder.ALL)
        } else {
            marker.drop()
        }
    }

    private fun includeBlockEmptyTail(indent: Int) {
        if (indent == 0) {
            while (isJunk()) {
                if (tokenType() === EOL && builder.lookAhead(1) !in YamlElements.BLANK_ELEMENTS) break
                advance()
                dropEolMarker()
            }
        } else {
            var endOfBlock = mark()
            while (isJunk()) {
                if (tokenType() === INDENT && currentTokenLength() >= indent) {
                    dropEolMarker()
                    endOfBlock.drop()
                    advance()
                    endOfBlock = mark()
                } else {
                    advance()
                    dropEolMarker()
                }
            }
            endOfBlock.rollbackTo()
        }
    }

    private fun indentBonus(insideSequence: Boolean) = if (!insideSequence && tokenType() === YamlTokenTypes.SEQUENCE_MARKER) 1 else 0

    private fun shorthandIndentAddition(): Int {
        val offset = builder.currentOffset()
        val next = builder.lookAhead(1)
        if (next !== YamlTokenTypes.SEQUENCE_MARKER && next !== YamlTokenTypes.SCALAR_KEY) return 1
        return if (builder.rawLookup(1) === WHITESPACE) builder.rawTokenTypeStart(2) - offset else 1
    }

    private fun parseSingleStatement(indent: Int, minIndent: Int): YamlType? {
        if (eof()) return null
        val marker = mark()
        parseNodeProperties()
        val type = tokenType()
        val nodeType: YamlType? = when {
            type === YamlTokenTypes.LBRACE -> parseHash()
            type === YamlTokenTypes.LBRACKET -> parseArray()
            type === YamlTokenTypes.SEQUENCE_MARKER -> parseSequenceItem(indent)
            type === YamlTokenTypes.QUESTION -> parseExplicitKeyValue(indent)
            type === YamlTokenTypes.SCALAR_KEY -> parseScalarKeyValue(indent)
            tokenType() in YamlElements.SCALAR_VALUES -> parseScalarValue(minIndent)
            type === YamlTokenTypes.STAR -> {
                val alias = mark()
                advance()
                if (tokenType() === YamlTokenTypes.ALIAS) {
                    advance()
                    alias.done(YamlElements.ALIAS_NODE)
                    if (tokenType() === COLON) {
                        eolSeen = false
                        parseSimpleScalarKeyValueFromColon(indent, shorthandIndentAddition())
                    } else {
                        marker.drop()
                        return YamlElements.ALIAS_NODE
                    }
                } else {
                    alias.drop()
                    null
                }
            }
            else -> {
                advance()
                null
            }
        }
        if (nodeType != null) marker.done(nodeType) else marker.drop()
        return nodeType
    }

    private fun parseNodeProperties() {
        var anchorRead = false
        var tagRead = false
        while (tokenType() === YamlTokenTypes.TAG || tokenType() === YamlTokenTypes.AMPERSAND) {
            if (tokenType() === YamlTokenTypes.AMPERSAND) {
                val error = if (anchorRead) mark() else null
                anchorRead = true
                val anchor = mark()
                advance()
                if (tokenType() === YamlTokenTypes.ANCHOR) {
                    advance()
                    anchor.done(YamlElements.ANCHOR_NODE)
                } else {
                    anchor.drop()
                }
                error?.error()
            } else if (tagRead) {
                val error = mark()
                advance()
                error.error()
            } else {
                tagRead = true
                advance()
            }
        }
    }

    private fun parseScalarValue(indent: Int): YamlType? {
        val type = tokenType()
        return when {
            type === YamlTokenTypes.SCALAR_LIST || type === YamlTokenTypes.SCALAR_TEXT -> parseMultiLineScalar(type)
            type === TEXT -> parseMultiLinePlainScalar(indent)
            type === YamlTokenTypes.SCALAR_DSTRING || type === YamlTokenTypes.SCALAR_STRING -> {
                advance()
                YamlElements.SCALAR_QUOTED_STRING
            }
            else -> {
                advance()
                null
            }
        }
    }

    private fun parseMultiLineScalar(tokenType: YamlType): YamlType {
        advance()
        if (tokenType() === TEXT) {
            val error = builder.mark()
            advance()
            error.error()
        }
        if (tokenType() in YamlElements.EOL_ELEMENTS) advance()
        var endOfValue: YamlBuilder.Marker? = builder.mark()
        var type = tokenType()
        while (type === tokenType || type === INDENT || type === SCALAR_EOL) {
            advance()
            if (type === tokenType) {
                endOfValue?.drop()
                endOfValue = null
            }
            if (type === SCALAR_EOL) {
                endOfValue?.drop()
                endOfValue = builder.mark()
            }
            type = tokenType()
        }
        endOfValue?.rollbackTo()
        return if (tokenType === YamlTokenTypes.SCALAR_LIST) YamlElements.SCALAR_LIST_VALUE else YamlElements.SCALAR_TEXT_VALUE
    }

    private fun parseMultiLinePlainScalar(indent: Int): YamlType {
        var lastTextEnd: YamlBuilder.Marker? = null
        var type = tokenType()
        while (type === TEXT || type === INDENT || type === EOL) {
            advance()
            if (type === TEXT) {
                if (lastTextEnd != null && this.indent < indent) break
                lastTextEnd?.drop()
                lastTextEnd = mark()
            }
            type = tokenType()
        }
        rollBackToEol()
        lastTextEnd!!.rollbackTo()
        return YamlElements.SCALAR_PLAIN_VALUE
    }

    private fun parseExplicitKeyValue(indent: Int): YamlType {
        var addition = shorthandIndentAddition()
        advance()
        if (stopTokens.isNotEmpty() && stopTokens.last() === HASH_STOP && tokenType() === YamlTokenTypes.SCALAR_KEY) {
            parseScalarKeyValue(indent)
        } else {
            stopTokens += setOf(COLON)
            eolSeen = false
            parseBlockNode(indent + addition, false)
            stopTokens.removeAt(stopTokens.lastIndex)
            passJunk()
            if (tokenType() === COLON) {
                addition = shorthandIndentAddition()
                advance()
                eolSeen = false
                parseBlockNode(indent + addition, false)
            }
        }
        return YamlElements.KEY_VALUE_PAIR
    }

    private fun parseScalarKeyValue(indent: Int): YamlType {
        eolSeen = false
        val addition = shorthandIndentAddition()
        advance()
        return parseSimpleScalarKeyValueFromColon(indent, addition)
    }

    private fun parseSimpleScalarKeyValueFromColon(indent: Int, addition: Int): YamlType {
        advance()
        val rollback = mark()
        passJunk()
        if (eolSeen && (eof() || this.indent + indentBonus(false) < indent + addition)) {
            dropEolMarker()
            rollback.rollbackTo()
        } else {
            dropEolMarker()
            rollback.rollbackTo()
            parseBlockNode(indent + addition, false)
        }
        return YamlElements.KEY_VALUE_PAIR
    }

    private fun parseSequenceItem(indent: Int): YamlType {
        val addition = shorthandIndentAddition()
        advance()
        eolSeen = false
        parseBlockNode(indent + addition, true)
        rollBackToEol()
        return YamlElements.SEQUENCE_ITEM
    }

    private fun parseHash(): YamlType {
        advance()
        stopTokens += HASH_STOP
        while (!eof()) {
            if (tokenType() === YamlTokenTypes.RBRACE) {
                advance()
                break
            }
            parseSingleStatement(0, 0)
        }
        stopTokens.removeAt(stopTokens.lastIndex)
        dropEolMarker()
        return YamlElements.HASH
    }

    private fun parseArray(): YamlType {
        advance()
        stopTokens += ARRAY_STOP
        while (!eof()) {
            if (tokenType() === YamlTokenTypes.RBRACKET) {
                advance()
                break
            }
            if (isJunk()) {
                advance()
                continue
            }
            val marker = mark()
            if (parseSingleStatement(0, 0) != null) marker.done(YamlElements.SEQUENCE_ITEM) else marker.error()
            if (tokenType() === YamlTokenTypes.COMMA) advance()
        }
        stopTokens.removeAt(stopTokens.lastIndex)
        dropEolMarker()
        return YamlElements.ARRAY
    }

    private fun eof() = builder.eof() || builder.tokenType() === YamlTokenTypes.DOCUMENT_MARKER

    private fun tokenType(): YamlType? = if (eof()) null else builder.tokenType()

    private fun dropEolMarker() {
        afterLastEol?.drop()
        afterLastEol = null
    }

    private fun rollBackToEol() {
        if (eolSeen && afterLastEol != null) {
            eolSeen = false
            afterLastEol!!.rollbackTo()
            afterLastEol = null
        }
    }

    private fun mark(): YamlBuilder.Marker {
        dropEolMarker()
        return builder.mark()
    }

    private fun advance() {
        if (builder.eof()) return
        val type = builder.tokenType()
        val eol = type in YamlElements.EOL_ELEMENTS
        eolSeen = eolSeen || eol
        if (eol) {
            afterLastEol = mark()
            indent = 0
        } else if (type === INDENT) {
            indent = currentTokenLength()
        } else {
            dropEolMarker()
        }
        builder.advance()
    }

    private fun currentTokenLength() = builder.rawTokenTypeStart(1) - builder.currentOffset()

    private fun passJunk() {
        while (!eof() && isJunk()) advance()
    }

    private fun isJunk(): Boolean {
        val type = tokenType()
        return type === INDENT || type === EOL
    }

    private companion object {
        val HASH_STOP = setOf(YamlTokenTypes.RBRACE, YamlTokenTypes.COMMA)
        val ARRAY_STOP = setOf(YamlTokenTypes.RBRACKET, YamlTokenTypes.COMMA)
    }
}
