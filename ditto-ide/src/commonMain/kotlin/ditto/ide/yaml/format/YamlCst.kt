// Ported from yaml 2.9.0 (src/parse/lexer.ts, parser.ts, cst.ts, line-counter.ts), ISC licence,
// Copyright Eemeli Aro <eemeli@gmail.com>. Notices: ditto/ide/licenses/THIRD-PARTY.txt.
package ditto.ide.yaml.format

/** The kinds of [CstToken], as yaml names them in its CST, which [toString] gives: its source tokens, then what the
 * parser builds of them. */
internal enum class CstType(private val yaml: String) {
    BYTE_ORDER_MARK("byte-order-mark"),
    DOC_MODE("doc-mode"),
    DOC_START("doc-start"),
    SPACE("space"),
    COMMENT("comment"),
    NEWLINE("newline"),
    DIRECTIVE_LINE("directive-line"),
    ANCHOR("anchor"),
    TAG("tag"),
    SEQ_ITEM_IND("seq-item-ind"),
    EXPLICIT_KEY_IND("explicit-key-ind"),
    MAP_VALUE_IND("map-value-ind"),
    FLOW_MAP_START("flow-map-start"),
    FLOW_MAP_END("flow-map-end"),
    FLOW_SEQ_START("flow-seq-start"),
    FLOW_SEQ_END("flow-seq-end"),
    FLOW_ERROR_END("flow-error-end"),
    COMMA("comma"),
    BLOCK_SCALAR_HEADER("block-scalar-header"),
    ALIAS("alias"),
    SCALAR("scalar"),
    SINGLE_QUOTED_SCALAR("single-quoted-scalar"),
    DOUBLE_QUOTED_SCALAR("double-quoted-scalar"),
    DOC_END("doc-end"),
    DIRECTIVE("directive"),
    DOCUMENT("document"),
    BLOCK_MAP("block-map"),
    BLOCK_SEQ("block-seq"),
    FLOW_COLLECTION("flow-collection"),
    BLOCK_SCALAR("block-scalar"),
    ERROR("error"),
    ;

    override fun toString() = yaml
}

/**
 * A concrete syntax tree token, in yaml's shapes: a source token, or a document, collection, scalar or error built from
 * them. [end] is the tokens after it on its line, where its shape takes them.
 */
internal sealed class CstToken(val type: CstType, val offset: Int, var indent: Int) {
    abstract val source: String
    open val end: MutableList<CstToken>? get() = null

    /** Whether it is a flow scalar, alias or flow collection: what may be a key on one line. */
    val isFlowToken get() = this is FlowScalarToken || this is FlowCollectionToken
}

/** A token whose [end] yaml makes only as tokens come after it: a flow scalar or alias, a document, a document end. */
internal sealed interface OpenEnd {
    var end: MutableList<CstToken>?
}

/** Adds [token] to [this]'s end, making the end where it has none. */
internal fun OpenEnd.addToEnd(token: CstToken) {
    val end = end
    if (end != null) end.add(token) else this.end = arrayListOf(token)
}

/** A lexeme: an indicator, space, comment, newline, anchor, tag, document marker or directive. */
internal class SourceToken(type: CstType, offset: Int, indent: Int, override val source: String) : CstToken(type, offset, indent)

/** A token yaml could not place, or a lexeme it did not know, and why. */
internal class ErrorToken(offset: Int, override val source: String, val message: String) : CstToken(CstType.ERROR, offset, 0)

/** A plain, single- or double-quoted scalar, or an alias. */
internal class FlowScalarToken(type: CstType, offset: Int, indent: Int, override val source: String) : CstToken(type, offset, indent), OpenEnd {
    override var end: MutableList<CstToken>? = null
}

/** A document: the props before its value ([start]), its value, and what follows it. */
internal class DocumentToken(offset: Int) : CstToken(CstType.DOCUMENT, offset, 0), OpenEnd {
    override val source get() = ""
    val start = ArrayList<CstToken>()
    var value: CstToken? = null
    override var end: MutableList<CstToken>? = null
    var stream: Any? = null
}

internal class DocEndToken(offset: Int, override val source: String) : CstToken(CstType.DOC_END, offset, 0), OpenEnd {
    override var end: MutableList<CstToken>? = null
}

/** A block scalar: its header and the tokens after it ([props]), and its text. */
internal class BlockScalarToken(offset: Int, indent: Int, header: CstToken) : CstToken(CstType.BLOCK_SCALAR, offset, indent) {
    val props: MutableList<CstToken> = arrayListOf(header)
    override var source = ""
}

/** A block mapping, block sequence or flow collection, and its items. */
internal sealed class CollectionToken(type: CstType, offset: Int, indent: Int, val items: MutableList<CstItem>) : CstToken(type, offset, indent) {
    override val source get() = ""
    var stream: Any? = null
}

/** Placeholder replacing a streamed collection after its items have been composed and released. */
internal class StreamDoneToken(offset: Int, val range: IntArray) : CstToken(CstType.SCALAR, offset, 0) {
    override val source get() = ""
}

internal class BlockMapToken(offset: Int, indent: Int, items: MutableList<CstItem>) : CollectionToken(CstType.BLOCK_MAP, offset, indent, items)

internal class BlockSeqToken(offset: Int, indent: Int, items: MutableList<CstItem>) : CollectionToken(CstType.BLOCK_SEQ, offset, indent, items)

/** A flow mapping or sequence: its opening bracket, its items, and its closing bracket with what follows it. */
internal class FlowCollectionToken(offset: Int, indent: Int, val open: CstToken) : CollectionToken(CstType.FLOW_COLLECTION, offset, indent, ArrayList()) {
    override val end = ArrayList<CstToken>()
}

/** A collection item; `sep` is null where yaml leaves it out. */
internal class CstItem(
    var start: MutableList<CstToken>,
    var key: CstToken? = null,
    var sep: MutableList<CstToken>? = null,
    var value: CstToken? = null,
    var explicitKey: Boolean = false,
    var streamed: Boolean = false,
)

internal object Cst {
    const val BOM = "\uFEFF"
    const val DOCUMENT = "\u0002"
    const val FLOW_END = "\u0018"
    const val SCALAR = "\u001f"

    fun tokenType(source: String): CstType? = when (source) {
        BOM -> CstType.BYTE_ORDER_MARK
        DOCUMENT -> CstType.DOC_MODE
        FLOW_END -> CstType.FLOW_ERROR_END
        SCALAR -> CstType.SCALAR
        "---" -> CstType.DOC_START
        "..." -> CstType.DOC_END
        "", "\n", "\r\n" -> CstType.NEWLINE
        "-" -> CstType.SEQ_ITEM_IND
        "?" -> CstType.EXPLICIT_KEY_IND
        ":" -> CstType.MAP_VALUE_IND
        "{" -> CstType.FLOW_MAP_START
        "}" -> CstType.FLOW_MAP_END
        "[" -> CstType.FLOW_SEQ_START
        "]" -> CstType.FLOW_SEQ_END
        "," -> CstType.COMMA
        else -> when (source[0]) {
            ' ', '\t' -> CstType.SPACE
            '#' -> CstType.COMMENT
            '%' -> CstType.DIRECTIVE_LINE
            '*' -> CstType.ALIAS
            '&' -> CstType.ANCHOR
            '!' -> CstType.TAG
            '\'' -> CstType.SINGLE_QUOTED_SCALAR
            '"' -> CstType.DOUBLE_QUOTED_SCALAR
            '|', '>' -> CstType.BLOCK_SCALAR_HEADER
            else -> null
        }
    }
}

/** Line starts, as yaml's LineCounter records them while parsing. */
internal class LineCounter {
    private var starts = IntArray(64)
    private var size = 0

    fun addNewLine(offset: Int) {
        if (size == starts.size) starts = starts.copyOf(size * 2)
        starts[size++] = offset
    }

    /** The 1-based line and column of [offset]. */
    fun linePos(offset: Int): Long {
        var low = 0
        var high = size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (starts[mid] < offset) low = mid + 1 else high = mid
        }
        if (low < size && starts[low] == offset) return pack(low + 1, 1)
        if (low == 0) return pack(0, offset)
        return pack(low, offset - starts[low - 1] + 1)
    }

    private fun pack(line: Int, col: Int) = (line.toLong() shl 32) or (col.toLong() and 0xffffffffL)
}

private fun isEmpty(ch: Char?) = ch == null || ch == ' ' || ch == '\n' || ch == '\r' || ch == '\t'
private fun isFlowIndicator(ch: Char?) = ch == ',' || ch == '[' || ch == ']' || ch == '{' || ch == '}'
private fun isNotAnchorChar(ch: Char?) = ch == null || ch == ' ' || isFlowIndicator(ch) || ch == '\n' || ch == '\r' || ch == '\t'
private fun isHexDigit(ch: Char?) = ch != null && (ch in '0'..'9' || ch in 'A'..'F' || ch in 'a'..'f')
private fun isTagChar(ch: Char) = ch in '0'..'9' || ch in 'A'..'Z' || ch in 'a'..'z' || ch in "-#;/?:@&=+\$_.!~*'()"

/** yaml's lexer over a whole input, so it never waits for more text. Emits each lexeme to [emit]. */
internal class YamlLexer(private val buffer: CharSequence, private val emit: (String) -> Unit) {
    private enum class State { STREAM, LINE_START, BLOCK_START, DOC, FLOW, QUOTED_SCALAR, BLOCK_SCALAR, PLAIN_SCALAR }

    private var blockScalarIndent = -1
    private var blockScalarKeep = false
    private var flowKey = false
    private var flowLevel = 0
    private var indentNext = 0
    private var indentValue = 0
    private var pos = 0

    fun lex() {
        var next = State.STREAM
        while (pos < buffer.length) next = parseNext(next)
    }

    private fun at(i: Int): Char? = if (i >= 0 && i < buffer.length) buffer[i] else null
    private fun charAt(n: Int) = at(pos + n)
    private fun peek(n: Int) = buffer.subSequence(pos, minOf(buffer.length, pos + n)).toString()
    private fun substr(from: Int, n: Int) = if (from >= buffer.length) "" else buffer.subSequence(from, minOf(buffer.length, from + n)).toString()

    private fun atLineEnd(): Boolean {
        var i = pos
        var ch = at(i)
        while (ch == ' ' || ch == '\t') ch = at(++i)
        if (ch == null || ch == '#' || ch == '\n') return true
        if (ch == '\r') return at(i + 1) == '\n'
        return false
    }

    private fun continueScalar(offset: Int): Int {
        var ch = at(offset)
        if (indentNext > 0) {
            var indent = 0
            while (ch == ' ') ch = at(++indent + offset)
            if (ch == '\r') {
                if (at(indent + offset + 1) == '\n') return offset + indent + 1
            }
            return if (ch == '\n' || indent >= indentNext) offset + indent else -1
        }
        if (ch == '-' || ch == '.') {
            val dt = substr(offset, 3)
            if ((dt == "---" || dt == "...") && isEmpty(at(offset + 3))) return -1
        }
        return offset
    }

    // The first line break at or after pos, once found: -1 where there is none (none follows either).
    private var lineBreak = -2

    // The rest of the line from pos, read in place: a copy of it at every token made a long line quadratic (a 100 000-deep
    // flow collection on one line took a minute natively, IDE-131).
    private fun getLine(): CharSequence {
        // The line's break is found once, not again for each of its tokens.
        if (lineBreak != -1 && lineBreak < pos) lineBreak = buffer.indexOf('\n', pos)
        var end = lineBreak
        if (end == -1) return LineRest(buffer, pos, buffer.length)
        if (at(end - 1) == '\r') end -= 1
        return LineRest(buffer, pos, maxOf(pos, end))
    }

    /** [text] from [start] to [end], without a copy. */
    private class LineRest(private val text: CharSequence, private val start: Int, private val end: Int) : CharSequence {
        override val length: Int get() = end - start
        override fun get(index: Int): Char = text[start + index]
        override fun subSequence(startIndex: Int, endIndex: Int): CharSequence = LineRest(text, start + startIndex, start + endIndex)
        override fun toString(): String = text.subSequence(start, end).toString()
    }

    private fun parseNext(next: State): State = when (next) {
        State.STREAM -> parseStream()
        State.LINE_START -> parseLineStart()
        State.BLOCK_START -> parseBlockStart()
        State.DOC -> parseDocument()
        State.FLOW -> parseFlowCollection()
        State.QUOTED_SCALAR -> parseQuotedScalar()
        State.BLOCK_SCALAR -> parseBlockScalar()
        State.PLAIN_SCALAR -> parsePlainScalar()
    }

    private fun parseStream(): State {
        var line = getLine()
        if (line.startsWith(Cst.BOM)) {
            pushCount(1)
            line = line.subSequence(1, line.length)
        }
        if (line.startsWith("%")) {
            var dirEnd = line.length
            var cs = line.indexOf('#')
            while (cs != -1) {
                val ch = line.getOrNull(cs - 1)
                if (ch == ' ' || ch == '\t') {
                    dirEnd = cs - 1
                    break
                } else {
                    cs = line.indexOf('#', cs + 1)
                }
            }
            while (true) {
                val ch = line.getOrNull(dirEnd - 1)
                if (ch == ' ' || ch == '\t') dirEnd -= 1 else break
            }
            val n = pushCount(dirEnd) + pushSpaces(true)
            pushCount(line.length - n)
            // yaml calls pushNewline() here without draining it, so the newline is left to the next line.
            return State.STREAM
        }
        if (atLineEnd()) {
            val sp = pushSpaces(true)
            pushCount(line.length - sp)
            pushNewline()
            return State.STREAM
        }
        emit(Cst.DOCUMENT)
        return parseLineStart()
    }

    private fun parseLineStart(): State {
        val ch = charAt(0)
        if (ch == '-' || ch == '.') {
            val s = peek(3)
            if ((s == "---" || s == "...") && isEmpty(charAt(3))) {
                pushCount(3)
                indentValue = 0
                indentNext = 0
                return if (s == "---") State.DOC else State.STREAM
            }
        }
        indentValue = pushSpaces(false)
        if (indentNext > indentValue && !isEmpty(charAt(1))) indentNext = indentValue
        return parseBlockStart()
    }

    private fun parseBlockStart(): State {
        val ch0 = charAt(0)
        val ch1 = charAt(1)
        if ((ch0 == '-' || ch0 == '?' || ch0 == ':') && isEmpty(ch1)) {
            val n = pushCount(1) + pushSpaces(true)
            indentNext = indentValue + 1
            indentValue += n
            return State.BLOCK_START
        }
        return State.DOC
    }

    private fun parseDocument(): State {
        pushSpaces(true)
        val line = getLine()
        var n = pushIndicators()
        when (line.getOrNull(n)) {
            '#', null -> {
                if (line.getOrNull(n) == '#') pushCount(line.length - n)
                pushNewline()
                return parseLineStart()
            }
            '{', '[' -> {
                pushCount(1)
                flowKey = false
                flowLevel = 1
                return State.FLOW
            }
            '}', ']' -> {
                pushCount(1)
                return State.DOC
            }
            '*' -> {
                pushUntil(::isNotAnchorChar)
                return State.DOC
            }
            '"', '\'' -> return parseQuotedScalar()
            '|', '>' -> {
                n += parseBlockScalarHeader()
                n += pushSpaces(true)
                pushCount(line.length - n)
                pushNewline()
                return parseBlockScalar()
            }
            else -> return parsePlainScalar()
        }
    }

    private fun parseFlowCollection(): State {
        var nl: Int
        var sp: Int
        var indent = -1
        do {
            nl = pushNewline()
            if (nl > 0) {
                sp = pushSpaces(false)
                indent = sp
                indentValue = sp
            } else {
                sp = 0
            }
            sp += pushSpaces(true)
        } while (nl + sp > 0)
        val line = getLine()
        if ((indent != -1 && indent < indentNext && line.getOrNull(0) != '#') ||
            (indent == 0 && (line.startsWith("---") || line.startsWith("...")) && isEmpty(line.getOrNull(3)))
        ) {
            val atFlowEndMarker = indent == indentNext - 1 && flowLevel == 1 &&
                (line.getOrNull(0) == ']' || line.getOrNull(0) == '}')
            if (!atFlowEndMarker) {
                flowLevel = 0
                emit(Cst.FLOW_END)
                return parseLineStart()
            }
        }
        var n = 0
        while (line.getOrNull(n) == ',') {
            n += pushCount(1)
            n += pushSpaces(true)
            flowKey = false
        }
        n += pushIndicators()
        when (line.getOrNull(n)) {
            null -> return State.FLOW
            '#' -> {
                pushCount(line.length - n)
                return State.FLOW
            }
            '{', '[' -> {
                pushCount(1)
                flowKey = false
                flowLevel += 1
                return State.FLOW
            }
            '}', ']' -> {
                pushCount(1)
                flowKey = true
                flowLevel -= 1
                return if (flowLevel != 0) State.FLOW else State.DOC
            }
            '*' -> {
                pushUntil(::isNotAnchorChar)
                return State.FLOW
            }
            '"', '\'' -> {
                flowKey = true
                return parseQuotedScalar()
            }
            ':' -> {
                val next = charAt(1)
                if (flowKey || isEmpty(next) || next == ',') {
                    flowKey = false
                    pushCount(1)
                    pushSpaces(true)
                    return State.FLOW
                }
                flowKey = false
                return parsePlainScalar()
            }
            else -> {
                flowKey = false
                return parsePlainScalar()
            }
        }
    }

    private fun parseQuotedScalar(): State {
        val quote = buffer[pos]
        var end = buffer.indexOf(quote, pos + 1)
        if (quote == '\'') {
            while (end != -1 && at(end + 1) == '\'') end = buffer.indexOf('\'', end + 2)
        } else {
            while (end != -1) {
                var n = 0
                while (at(end - 1 - n) == '\\') n += 1
                if (n % 2 == 0) break
                end = buffer.indexOf('"', end + 1)
            }
        }
        // Line breaks are looked for before the closing quote only.
        val until = maxOf(0, end)
        fun breakFrom(from: Int): Int = buffer.indexOf('\n', from).let { if (it in 0 until until) it else -1 }
        var nl = breakFrom(pos)
        if (nl != -1) {
            while (nl != -1) {
                val cs = continueScalar(nl + 1)
                if (cs == -1) break
                nl = breakFrom(cs)
            }
            if (nl != -1) end = nl - (if (nl > 0 && buffer[nl - 1] == '\r') 2 else 1)
        }
        if (end == -1) end = buffer.length
        pushToIndex(end + 1, false)
        return if (flowLevel != 0) State.FLOW else State.DOC
    }

    private fun parseBlockScalarHeader(): Int {
        blockScalarIndent = -1
        blockScalarKeep = false
        var i = pos
        while (true) {
            val ch = at(++i)
            if (ch == '+') blockScalarKeep = true
            else if (ch != null && ch > '0' && ch <= '9') blockScalarIndent = ch - '0' - 1
            else if (ch != '-') break
        }
        return pushUntil { isEmpty(it) || it == '#' }
    }

    private fun parseBlockScalar(): State {
        var nl = pos - 1
        var indent = 0
        var ch: Char?
        var i = pos
        loop@ while (true) {
            ch = at(i)
            when (ch) {
                null -> break@loop
                ' ' -> indent += 1
                '\n' -> {
                    nl = i
                    indent = 0
                }
                '\r' -> if (at(i + 1) != '\n') break@loop
                else -> break@loop
            }
            i++
        }
        if (indent >= indentNext) {
            indentNext = if (blockScalarIndent == -1) indent
            else blockScalarIndent + (if (indentNext == 0) 1 else indentNext)
            do {
                val cs = continueScalar(nl + 1)
                if (cs == -1) break
                nl = buffer.indexOf('\n', cs)
            } while (nl != -1)
            if (nl == -1) nl = buffer.length
        }
        i = nl + 1
        ch = at(i)
        while (ch == ' ') ch = at(++i)
        if (ch == '\t') {
            while (ch == '\t' || ch == ' ' || ch == '\r' || ch == '\n') ch = at(++i)
            nl = i - 1
        } else if (!blockScalarKeep) {
            while (true) {
                var j = nl - 1
                var c = at(j)
                if (c == '\r') c = at(--j)
                val lastChar = j
                while (c == ' ') c = at(--j)
                if (c == '\n' && j >= pos && j + 1 + indent > lastChar) nl = j else break
            }
        }
        emit(Cst.SCALAR)
        pushToIndex(nl + 1, true)
        return parseLineStart()
    }

    private fun parsePlainScalar(): State {
        val inFlow = flowLevel > 0
        var end = pos - 1
        var i = pos - 1
        var ch: Char?
        while (true) {
            ch = at(++i) ?: break
            if (ch == ':') {
                val next = at(i + 1)
                if (isEmpty(next) || (inFlow && isFlowIndicator(next))) break
                end = i
            } else if (isEmpty(ch)) {
                var next = at(i + 1)
                if (ch == '\r') {
                    if (next == '\n') {
                        i += 1
                        ch = '\n'
                        next = at(i + 1)
                    } else {
                        end = i
                    }
                }
                if (next == '#' || (inFlow && isFlowIndicator(next))) break
                if (ch == '\n') {
                    val cs = continueScalar(i + 1)
                    if (cs == -1) break
                    i = maxOf(i, cs - 2)
                }
            } else {
                if (inFlow && isFlowIndicator(ch)) break
                end = i
            }
        }
        emit(Cst.SCALAR)
        pushToIndex(end + 1, true)
        return if (inFlow) State.FLOW else State.DOC
    }

    private fun pushCount(n: Int): Int {
        if (n > 0) {
            emit(substr(pos, n))
            pos += n
            return n
        }
        return 0
    }

    private fun pushToIndex(i: Int, allowEmpty: Boolean): Int {
        val to = minOf(i, buffer.length)
        if (to > pos) {
            val s = buffer.subSequence(pos, to).toString()
            emit(s)
            pos += s.length
            return s.length
        } else if (allowEmpty) emit("")
        return 0
    }

    private fun pushIndicators(): Int {
        var n = 0
        while (true) {
            when (charAt(0)) {
                '!' -> {
                    n += pushTag()
                    n += pushSpaces(true)
                    continue
                }
                '&' -> {
                    n += pushUntil(::isNotAnchorChar)
                    n += pushSpaces(true)
                    continue
                }
                '-', '?', ':' -> {
                    val inFlow = flowLevel > 0
                    val ch1 = charAt(1)
                    if (isEmpty(ch1) || (inFlow && isFlowIndicator(ch1))) {
                        if (!inFlow) indentNext = indentValue + 1
                        else if (flowKey) flowKey = false
                        n += pushCount(1)
                        n += pushSpaces(true)
                        continue
                    }
                }
            }
            break
        }
        return n
    }

    private fun pushTag(): Int {
        if (charAt(1) == '<') {
            var i = pos + 2
            var ch = at(i)
            while (!isEmpty(ch) && ch != '>') ch = at(++i)
            return pushToIndex(if (ch == '>') i + 1 else i, false)
        }
        var i = pos + 1
        var ch = at(i)
        while (ch != null) {
            if (isTagChar(ch)) ch = at(++i)
            else if (ch == '%' && isHexDigit(at(i + 1)) && isHexDigit(at(i + 2))) {
                i += 3
                ch = at(i)
            } else break
        }
        return pushToIndex(i, false)
    }

    private fun pushNewline(): Int {
        val ch = at(pos)
        return when {
            ch == '\n' -> pushCount(1)
            ch == '\r' && charAt(1) == '\n' -> pushCount(2)
            else -> 0
        }
    }

    private fun pushSpaces(allowTabs: Boolean): Int {
        var i = pos - 1
        var ch: Char?
        do {
            ch = at(++i)
        } while (ch == ' ' || (allowTabs && ch == '\t'))
        val n = i - pos
        if (n > 0) {
            emit(buffer.subSequence(pos, i).toString())
            pos = i
        }
        return n
    }

    private inline fun pushUntil(test: (Char?) -> Boolean): Int {
        var i = pos
        var ch = at(i)
        while (!test(ch)) ch = at(++i)
        return pushToIndex(i, false)
    }
}

/** yaml's CST parser: turns lexemes into documents, collections and scalars, recording line starts in [lines] when given. */
internal class YamlParser(private val lines: LineCounter? = null) {
    private var atNewLine = true
    private var atScalar = false
    private var indent = 0
    private var offset = 0
    private var onKeyLine = false
    private val stack = ArrayList<CstToken>()
    private var source = ""
    private var type = CstType.NEWLINE
    private val out = ArrayList<CstToken>()
    private var onTop: ((CstToken) -> Unit)? = null
    private var onFlush: ((List<CstToken>) -> Unit)? = null
    private var onFinish: ((CollectionToken, CstToken) -> Unit)? = null
    private var flushAt = Int.MAX_VALUE

    fun parse(text: String): List<CstToken> {
        lines?.addNewLine(0)
        YamlLexer(text, ::next).lex()
        while (stack.isNotEmpty()) pop()
        return out
    }

    /** Streams top-level tokens and completed block-collection items directly to the caller without retaining the full CST. */
    fun parseStream(
        text: CharSequence,
        flushAt: Int = 16,
        onTop: (CstToken) -> Unit,
        onFlush: (List<CstToken>) -> Unit,
        onFinish: (CollectionToken, CstToken) -> Unit,
    ) {
        this.onTop = onTop
        this.onFlush = onFlush
        this.onFinish = onFinish
        this.flushAt = maxOf(3, flushAt)
        lines?.addNewLine(0)
        YamlLexer(text, ::next).lex()
        while (stack.isNotEmpty()) pop()
    }

    private fun emitTop(token: CstToken) {
        val cb = onTop
        if (cb != null) cb(token) else out.add(token)
    }

    private fun maybeFlush(coll: CollectionToken) {
        if (onFlush != null && coll.items.size >= flushAt) onFlush!!.invoke(stack)
    }

    // One copy of each short lexeme that is not a scalar (spaces, line breaks, indicators): a text holds millions of each.
    private val lexemes = HashMap<String, String>()

    private fun next(lexeme: String) {
        val source = if (atScalar || lexeme.length > 8 || lexemes.size >= 4096) lexeme else lexemes.getOrPut(lexeme) { lexeme }
        this.source = source
        if (atScalar) {
            atScalar = false
            step()
            offset += source.length
            return
        }
        val type = Cst.tokenType(source)
        if (type == null) {
            pop(ErrorToken(offset, source, "Not a YAML token: $source"))
            offset += source.length
        } else if (type == CstType.SCALAR) {
            atNewLine = false
            atScalar = true
            this.type = CstType.SCALAR
        } else {
            this.type = type
            step()
            when (type) {
                CstType.NEWLINE -> {
                    atNewLine = true
                    indent = 0
                    lines?.addNewLine(offset + source.length)
                }
                CstType.SPACE -> if (atNewLine && source[0] == ' ') indent += source.length
                CstType.EXPLICIT_KEY_IND, CstType.MAP_VALUE_IND, CstType.SEQ_ITEM_IND -> if (atNewLine) indent += source.length
                CstType.DOC_MODE, CstType.FLOW_ERROR_END -> return
                else -> atNewLine = false
            }
            offset += source.length
        }
    }

    private val sourceToken get() = SourceToken(type, offset, indent, source)

    private fun error(message: String) = ErrorToken(offset, source, message)

    private fun peek(n: Int): CstToken? = stack.getOrNull(stack.size - n)

    private fun step() {
        val top = peek(1)
        if (type == CstType.DOC_END && top !is DocEndToken) {
            while (stack.isNotEmpty()) pop()
            stack.add(DocEndToken(offset, source))
            return
        }
        when (top) {
            null -> stream()
            is DocumentToken -> document(top)
            is FlowScalarToken -> scalar(top)
            is BlockScalarToken -> blockScalar(top)
            is BlockMapToken -> blockMap(top)
            is BlockSeqToken -> blockSequence(top)
            is FlowCollectionToken -> flowCollection(top)
            is DocEndToken -> documentEnd(top)
            is SourceToken, is ErrorToken, is StreamDoneToken -> pop()
        }
    }

    private fun pop(error: CstToken? = null) {
        val token = error ?: stack.removeLastOrNull()
        if (token == null) {
            emitTop(ErrorToken(offset, "", "Tried to pop an empty stack"))
            return
        }
        val top = peek(1)
        if (top == null) {
            emitTop(token)
            return
        }
        if (token is BlockScalarToken) {
            token.indent = if (top is DocumentToken || top is DocEndToken) 0 else top.indent
        } else if (token is FlowCollectionToken && top is DocumentToken) {
            token.indent = 0
        }
        if (token is FlowCollectionToken) fixFlowSeqItems(token)
        when (top) {
            is DocumentToken -> top.value = token
            is BlockScalarToken -> top.props.add(token)
            is BlockMapToken -> {
                val items = top.items
                val it = items.last()
                if (it.value != null) {
                    items.add(CstItem(ArrayList(), token, ArrayList()))
                    onKeyLine = true
                    maybeFlush(top)
                    return
                } else if (it.sep != null) {
                    it.value = token
                } else {
                    it.key = token
                    it.sep = ArrayList()
                    onKeyLine = !it.explicitKey
                    return
                }
            }
            is BlockSeqToken -> {
                val items = top.items
                val it = items.last()
                if (it.value != null) {
                    items.add(CstItem(ArrayList(), value = token))
                    maybeFlush(top)
                } else it.value = token
            }
            is FlowCollectionToken -> {
                val items = top.items
                val it = items.lastOrNull()
                if (it == null || it.value != null) items.add(CstItem(ArrayList(), token, ArrayList()))
                else if (it.sep != null) it.value = token
                else {
                    it.key = token
                    it.sep = ArrayList()
                }
                return
            }
            else -> {
                pop()
                pop(token)
                return
            }
        }
        // A block collection's last item holding only comments goes to what holds the collection, at its indent.
        if ((top is DocumentToken || top is BlockMapToken || top is BlockSeqToken) && token is CollectionToken && token !is FlowCollectionToken) {
            val items = token.items
            val last = items.lastOrNull()
            if (last != null && last.sep == null && last.value == null && last.start.isNotEmpty() &&
                findNonEmptyIndex(last.start) == -1 &&
                (token.indent == 0 || last.start.all { it.type != CstType.COMMENT || it.indent < token.indent })
            ) {
                when (top) {
                    is DocumentToken -> top.end = last.start
                    is CollectionToken -> top.items.add(CstItem(last.start))
                    else -> {}
                }
                items.removeAt(items.size - 1)
            }
            if (token.stream != null) onFinish?.invoke(token, top)
            if (top is CollectionToken) maybeFlush(top)
        }
    }

    private fun stream() {
        when (type) {
            CstType.DIRECTIVE_LINE -> {
                emitTop(SourceToken(CstType.DIRECTIVE, offset, 0, source))
                return
            }
            CstType.BYTE_ORDER_MARK, CstType.SPACE, CstType.COMMENT, CstType.NEWLINE -> {
                emitTop(sourceToken)
                return
            }
            CstType.DOC_MODE, CstType.DOC_START -> {
                val doc = DocumentToken(offset)
                if (type == CstType.DOC_START) doc.start.add(sourceToken)
                stack.add(doc)
                return
            }
            else -> {}
        }
        emitTop(error("Unexpected $type token in YAML stream"))
    }

    private fun document(doc: DocumentToken) {
        if (doc.value != null) return lineEnd(doc)
        when (type) {
            CstType.DOC_START -> {
                if (findNonEmptyIndex(doc.start) != -1) {
                    pop()
                    step()
                } else {
                    doc.start.add(sourceToken)
                }
                return
            }
            CstType.ANCHOR, CstType.TAG, CstType.SPACE, CstType.COMMENT, CstType.NEWLINE -> {
                doc.start.add(sourceToken)
                return
            }
            else -> {}
        }
        val bv = startBlockValue(doc)
        if (bv != null) stack.add(bv) else emitTop(error("Unexpected $type token in YAML document"))
    }

    private fun scalar(scalar: FlowScalarToken) {
        if (type == CstType.MAP_VALUE_IND) {
            val prev = getPrevProps(peek(2))
            val start = getFirstKeyStartProps(prev)
            val sep: MutableList<CstToken>
            val end = scalar.end
            if (end != null) {
                sep = end
                sep.add(sourceToken)
                scalar.end = null
            } else {
                sep = arrayListOf(sourceToken)
            }
            val map = BlockMapToken(scalar.offset, scalar.indent, arrayListOf(CstItem(start, scalar, sep)))
            onKeyLine = true
            stack[stack.size - 1] = map
        } else {
            lineEnd(scalar)
        }
    }

    private fun blockScalar(scalar: BlockScalarToken) {
        when (type) {
            CstType.SPACE, CstType.COMMENT, CstType.NEWLINE -> scalar.props.add(sourceToken)
            CstType.SCALAR -> {
                scalar.source = source
                atNewLine = true
                indent = 0
                addNewLines()
                pop()
            }
            else -> {
                pop()
                step()
            }
        }
    }

    private fun blockMap(map: BlockMapToken) {
        val items = map.items
        val it = items.last()
        when (type) {
            CstType.NEWLINE -> {
                onKeyLine = false
                val value = it.value
                val sep = it.sep
                if (value != null) {
                    val end = value.end
                    if (end?.lastOrNull()?.type == CstType.COMMENT) end.add(sourceToken)
                    else {
                        items.add(CstItem(arrayListOf(sourceToken)))
                        maybeFlush(map)
                    }
                } else if (sep != null) {
                    sep.add(sourceToken)
                } else {
                    it.start.add(sourceToken)
                }
                return
            }
            CstType.SPACE, CstType.COMMENT -> {
                val sep = it.sep
                if (it.value != null) {
                    items.add(CstItem(arrayListOf(sourceToken)))
                    maybeFlush(map)
                } else if (sep != null) {
                    sep.add(sourceToken)
                } else {
                    if (atIndentedComment(it.start, map.indent)) {
                        val end = items.getOrNull(items.size - 2)?.value?.end
                        if (end != null) {
                            end.addAll(it.start)
                            end.add(sourceToken)
                            items.removeAt(items.size - 1)
                            return
                        }
                    }
                    it.start.add(sourceToken)
                }
                return
            }
            else -> {}
        }
        if (indent >= map.indent) {
            val atMapIndent = !onKeyLine && indent == map.indent
            val atNextItem = atMapIndent && (it.sep != null || it.explicitKey) && type != CstType.SEQ_ITEM_IND
            var start: MutableList<CstToken> = ArrayList()
            val sep = it.sep
            if (atNextItem && sep != null && it.value == null) {
                val nl = ArrayList<Int>()
                for (i in sep.indices) {
                    val st = sep[i]
                    when (st.type) {
                        CstType.NEWLINE -> nl.add(i)
                        CstType.SPACE -> {}
                        CstType.COMMENT -> if (st.indent > map.indent) nl.clear()
                        else -> nl.clear()
                    }
                }
                if (nl.size >= 2) {
                    val tail = sep.subList(nl[1], sep.size)
                    start = ArrayList(tail)
                    tail.clear()
                }
            }
            when (type) {
                CstType.ANCHOR, CstType.TAG -> {
                    val itemSep = it.sep
                    if (atNextItem || it.value != null) {
                        start.add(sourceToken)
                        items.add(CstItem(start))
                        onKeyLine = true
                        maybeFlush(map)
                    } else if (itemSep != null) {
                        itemSep.add(sourceToken)
                    } else {
                        it.start.add(sourceToken)
                    }
                    return
                }
                CstType.EXPLICIT_KEY_IND -> {
                    if (it.sep == null && !it.explicitKey) {
                        it.start.add(sourceToken)
                        it.explicitKey = true
                    } else if (atNextItem || it.value != null) {
                        start.add(sourceToken)
                        items.add(CstItem(start, explicitKey = true))
                        maybeFlush(map)
                    } else {
                        stack.add(BlockMapToken(offset, indent, arrayListOf(CstItem(arrayListOf(sourceToken), explicitKey = true))))
                    }
                    onKeyLine = true
                    return
                }
                CstType.MAP_VALUE_IND -> {
                    val itemSep = it.sep
                    if (it.explicitKey) {
                        if (itemSep == null) {
                            if (includesToken(it.start, CstType.NEWLINE)) {
                                it.key = null
                                it.sep = arrayListOf(sourceToken)
                            } else {
                                val start2 = getFirstKeyStartProps(it.start)
                                stack.add(blockMapOf(CstItem(start2, null, arrayListOf(sourceToken))))
                            }
                        } else if (it.value != null) {
                            items.add(CstItem(ArrayList(), null, arrayListOf(sourceToken)))
                            maybeFlush(map)
                        } else if (includesToken(itemSep, CstType.MAP_VALUE_IND)) {
                            stack.add(blockMapOf(CstItem(start, null, arrayListOf(sourceToken))))
                        } else if (it.key?.isFlowToken == true && !includesToken(itemSep, CstType.NEWLINE)) {
                            val start2 = getFirstKeyStartProps(it.start)
                            val key = it.key
                            itemSep.add(sourceToken)
                            it.key = null
                            it.sep = null
                            stack.add(blockMapOf(CstItem(start2, key, itemSep)))
                        } else if (start.isNotEmpty()) {
                            it.sep = ArrayList<CstToken>(itemSep).also { s ->
                                s.addAll(start)
                                s.add(sourceToken)
                            }
                        } else {
                            itemSep.add(sourceToken)
                        }
                    } else {
                        if (itemSep == null) {
                            it.key = null
                            it.sep = arrayListOf(sourceToken)
                        } else if (it.value != null || atNextItem) {
                            items.add(CstItem(start, null, arrayListOf(sourceToken)))
                            maybeFlush(map)
                        } else if (includesToken(itemSep, CstType.MAP_VALUE_IND)) {
                            stack.add(blockMapOf(CstItem(ArrayList(), null, arrayListOf(sourceToken))))
                        } else {
                            itemSep.add(sourceToken)
                        }
                    }
                    onKeyLine = true
                    return
                }
                CstType.ALIAS, CstType.SCALAR, CstType.SINGLE_QUOTED_SCALAR, CstType.DOUBLE_QUOTED_SCALAR -> {
                    val fs = flowScalar(type)
                    if (atNextItem || it.value != null) {
                        items.add(CstItem(start, fs, ArrayList()))
                        onKeyLine = true
                        maybeFlush(map)
                    } else if (it.sep != null) {
                        stack.add(fs)
                    } else {
                        it.key = fs
                        it.sep = ArrayList()
                        onKeyLine = true
                    }
                    return
                }
                else -> {
                    val bv = startBlockValue(map)
                    if (bv != null) {
                        if (bv is BlockSeqToken) {
                            val itemSep = it.sep
                            if (!it.explicitKey && itemSep != null && !includesToken(itemSep, CstType.NEWLINE)) {
                                pop(error("Unexpected block-seq-ind on same line with key"))
                                return
                            }
                        } else if (atMapIndent) {
                            items.add(CstItem(start))
                            maybeFlush(map)
                        }
                        stack.add(bv)
                        return
                    }
                }
            }
        }
        pop()
        step()
    }

    private fun blockMapOf(item: CstItem) = BlockMapToken(offset, indent, arrayListOf(item))

    private fun blockSequence(seq: BlockSeqToken) {
        val items = seq.items
        val it = items.last()
        when (type) {
            CstType.NEWLINE -> {
                val value = it.value
                if (value != null) {
                    val end = value.end
                    if (end?.lastOrNull()?.type == CstType.COMMENT) end.add(sourceToken)
                    else {
                        items.add(CstItem(arrayListOf(sourceToken)))
                        maybeFlush(seq)
                    }
                } else {
                    it.start.add(sourceToken)
                }
                return
            }
            CstType.SPACE, CstType.COMMENT -> {
                if (it.value != null) {
                    items.add(CstItem(arrayListOf(sourceToken)))
                    maybeFlush(seq)
                } else {
                    if (atIndentedComment(it.start, seq.indent)) {
                        val end = items.getOrNull(items.size - 2)?.value?.end
                        if (end != null) {
                            end.addAll(it.start)
                            end.add(sourceToken)
                            items.removeAt(items.size - 1)
                            return
                        }
                    }
                    it.start.add(sourceToken)
                }
                return
            }
            CstType.ANCHOR, CstType.TAG -> if (it.value == null && indent > seq.indent) {
                it.start.add(sourceToken)
                return
            }
            CstType.SEQ_ITEM_IND -> if (indent == seq.indent) {
                if (it.value != null || includesToken(it.start, CstType.SEQ_ITEM_IND)) {
                    items.add(CstItem(arrayListOf(sourceToken)))
                    maybeFlush(seq)
                } else it.start.add(sourceToken)
                return
            }
            else -> {}
        }
        if (indent > seq.indent) {
            val bv = startBlockValue(seq)
            if (bv != null) {
                stack.add(bv)
                return
            }
        }
        pop()
        step()
    }

    private fun flowCollection(fc: FlowCollectionToken) {
        val items = fc.items
        val it = items.lastOrNull()
        if (type == CstType.FLOW_ERROR_END) {
            var top: CstToken?
            do {
                pop()
                top = peek(1)
            } while (top is FlowCollectionToken)
        } else if (fc.end.isEmpty()) {
            when (type) {
                CstType.COMMA, CstType.EXPLICIT_KEY_IND -> {
                    if (it == null || it.sep != null) items.add(CstItem(arrayListOf(sourceToken)))
                    else it.start.add(sourceToken)
                    return
                }
                CstType.MAP_VALUE_IND -> {
                    val sep = it?.sep
                    if (it == null || it.value != null) items.add(CstItem(ArrayList(), null, arrayListOf(sourceToken)))
                    else if (sep != null) sep.add(sourceToken)
                    else {
                        it.key = null
                        it.sep = arrayListOf(sourceToken)
                    }
                    return
                }
                CstType.SPACE, CstType.COMMENT, CstType.NEWLINE, CstType.ANCHOR, CstType.TAG -> {
                    val sep = it?.sep
                    if (it == null || it.value != null) items.add(CstItem(arrayListOf(sourceToken)))
                    else if (sep != null) sep.add(sourceToken)
                    else it.start.add(sourceToken)
                    return
                }
                CstType.ALIAS, CstType.SCALAR, CstType.SINGLE_QUOTED_SCALAR, CstType.DOUBLE_QUOTED_SCALAR -> {
                    val fs = flowScalar(type)
                    if (it == null || it.value != null) items.add(CstItem(ArrayList(), fs, ArrayList()))
                    else if (it.sep != null) stack.add(fs)
                    else {
                        it.key = fs
                        it.sep = ArrayList()
                    }
                    return
                }
                CstType.FLOW_MAP_END, CstType.FLOW_SEQ_END -> {
                    fc.end.add(sourceToken)
                    return
                }
                else -> {}
            }
            val bv = startBlockValue(fc)
            if (bv != null) stack.add(bv) else {
                pop()
                step()
            }
        } else {
            val parent = peek(2)
            if (parent is BlockMapToken &&
                ((type == CstType.MAP_VALUE_IND && parent.indent == fc.indent) ||
                    (type == CstType.NEWLINE && parent.items.last().sep == null))
            ) {
                pop()
                step()
            } else if (type == CstType.MAP_VALUE_IND && parent !is FlowCollectionToken) {
                val prev = getPrevProps(parent)
                val start = getFirstKeyStartProps(prev)
                fixFlowSeqItems(fc)
                val end = fc.end
                val sep = ArrayList(end.subList(1, end.size))
                while (end.size > 1) end.removeAt(end.size - 1)
                sep.add(sourceToken)
                val map = BlockMapToken(fc.offset, fc.indent, arrayListOf(CstItem(start, fc, sep)))
                onKeyLine = true
                stack[stack.size - 1] = map
            } else {
                lineEnd(fc)
            }
        }
    }

    private fun addNewLines() {
        val lines = lines ?: return
        var nl = source.indexOf('\n') + 1
        while (nl != 0) {
            lines.addNewLine(offset + nl)
            nl = source.indexOf('\n', nl) + 1
        }
    }

    private fun flowScalar(type: CstType): FlowScalarToken {
        addNewLines()
        return FlowScalarToken(type, offset, indent, source)
    }

    private fun startBlockValue(parent: CstToken): CstToken? {
        when (type) {
            CstType.ALIAS, CstType.SCALAR, CstType.SINGLE_QUOTED_SCALAR, CstType.DOUBLE_QUOTED_SCALAR -> return flowScalar(type)
            CstType.BLOCK_SCALAR_HEADER -> return BlockScalarToken(offset, indent, sourceToken)
            CstType.FLOW_MAP_START, CstType.FLOW_SEQ_START -> return FlowCollectionToken(offset, indent, sourceToken)
            CstType.SEQ_ITEM_IND -> return BlockSeqToken(offset, indent, arrayListOf(CstItem(arrayListOf(sourceToken))))
            CstType.EXPLICIT_KEY_IND -> {
                onKeyLine = true
                val start = getFirstKeyStartProps(getPrevProps(parent))
                start.add(sourceToken)
                return BlockMapToken(offset, indent, arrayListOf(CstItem(start, explicitKey = true)))
            }
            CstType.MAP_VALUE_IND -> {
                onKeyLine = true
                val start = getFirstKeyStartProps(getPrevProps(parent))
                return BlockMapToken(offset, indent, arrayListOf(CstItem(start, null, arrayListOf(sourceToken))))
            }
            else -> {}
        }
        return null
    }

    private fun atIndentedComment(start: List<CstToken>, indent: Int): Boolean {
        if (type != CstType.COMMENT) return false
        if (this.indent <= indent) return false
        return start.all { it.type == CstType.NEWLINE || it.type == CstType.SPACE }
    }

    private fun documentEnd(docEnd: DocEndToken) {
        if (type != CstType.DOC_MODE) {
            docEnd.addToEnd(sourceToken)
            if (type == CstType.NEWLINE) pop()
        }
    }

    private fun lineEnd(token: CstToken) {
        when (type) {
            CstType.COMMA, CstType.DOC_START, CstType.DOC_END, CstType.FLOW_SEQ_END, CstType.FLOW_MAP_END, CstType.MAP_VALUE_IND -> {
                pop()
                step()
            }
            else -> {
                if (type == CstType.NEWLINE) onKeyLine = false
                when (token) {
                    is OpenEnd -> token.addToEnd(sourceToken)
                    else -> token.end?.add(sourceToken)
                }
                if (type == CstType.NEWLINE) pop()
            }
        }
    }

    private companion object {
        fun includesToken(list: List<CstToken>, type: CstType) = list.any { it.type == type }

        fun findNonEmptyIndex(list: List<CstToken>) = list.indexOfFirst { it.type != CstType.SPACE && it.type != CstType.COMMENT && it.type != CstType.NEWLINE }

        /** The props before what comes next in [parent]; none where it holds none (or, never in yaml, where there is no parent). */
        fun getPrevProps(parent: CstToken?): MutableList<CstToken> = when (parent) {
            is DocumentToken -> parent.start
            is BlockMapToken -> parent.items.last().let { it.sep ?: it.start }
            is BlockSeqToken -> parent.items.last().start
            else -> ArrayList()
        }

        /** Removes and returns the props that open the first key in [prev]. */
        fun getFirstKeyStartProps(prev: MutableList<CstToken>): MutableList<CstToken> {
            if (prev.isEmpty()) return ArrayList()
            var i = prev.size
            while (--i >= 0) {
                val t = prev[i].type
                if (t == CstType.DOC_START || t == CstType.EXPLICIT_KEY_IND || t == CstType.MAP_VALUE_IND || t == CstType.SEQ_ITEM_IND || t == CstType.NEWLINE) break
            }
            while (prev.getOrNull(++i)?.type == CstType.SPACE) Unit
            if (i >= prev.size) return ArrayList()
            val tail = prev.subList(i, prev.size)
            val res = ArrayList(tail)
            tail.clear()
            return res
        }

        fun fixFlowSeqItems(fc: FlowCollectionToken) {
            if (fc.open.type != CstType.FLOW_SEQ_START) return
            for (it in fc.items) {
                val sep = it.sep
                if (sep != null && it.value == null && !includesToken(it.start, CstType.EXPLICIT_KEY_IND) && !includesToken(sep, CstType.MAP_VALUE_IND)) {
                    if (it.key != null) it.value = it.key
                    it.key = null
                    when (val value = it.value) {
                        is FlowScalarToken -> {
                            val end = value.end
                            if (end != null) end.addAll(sep) else value.end = sep
                        }
                        is FlowCollectionToken -> value.end.addAll(sep)
                        else -> it.start.addAll(sep)
                    }
                    it.sep = null
                }
            }
        }
    }
}
