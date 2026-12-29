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
import kotlin.concurrent.Volatile
import kotlin.jvm.JvmInline
import kotlinx.atomicfu.locks.reentrantLock
import kotlinx.atomicfu.locks.withLock

/** The kinds of node IntelliJ IDEA's YAML parser makes (its YAMLElementTypes, idea/253.30387.90). */
/** A set of YAML kinds, as a mask of their [YamlType.bit]s: asking whether one holds a kind costs an `and`. */
@JvmInline
internal value class YamlTypes(private val bits: Long) {
    operator fun contains(type: YamlType?): Boolean = type != null && bits and type.bit != 0L
    operator fun plus(other: YamlTypes): YamlTypes = YamlTypes(bits or other.bits)
    operator fun plus(type: YamlType): YamlTypes = YamlTypes(bits or type.bit)
}

internal fun typesOf(vararg types: YamlType): YamlTypes = YamlTypes(types.fold(0L) { bits, type -> bits or type.bit })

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

    val EOL_ELEMENTS = typesOf(EOL, SCALAR_EOL)
    val SPACE_ELEMENTS = EOL_ELEMENTS + typesOf(WHITESPACE, INDENT)
    val BLANK_ELEMENTS = SPACE_ELEMENTS + COMMENT
    val SCALAR_VALUES = typesOf(YamlTokenTypes.SCALAR_LIST, YamlTokenTypes.SCALAR_TEXT, TEXT, YamlTokenTypes.SCALAR_STRING, YamlTokenTypes.SCALAR_DSTRING, SCALAR_LIST_VALUE)

    /** The values (IntelliJ's YAMLValue): compound ones and scalars, and aliases. */
    val COMPOUND = typesOf(COMPOUND_VALUE, MAPPING, SEQUENCE, HASH, ARRAY)
    val SCALARS = typesOf(SCALAR_LIST_VALUE, SCALAR_TEXT_VALUE, SCALAR_PLAIN_VALUE, SCALAR_QUOTED_STRING)
    val VALUES = COMPOUND + SCALARS + ALIAS_NODE
}

/** A kind's number in [YamlKinds]: tokens and nodes are kept as numbers, not objects, so a huge file's tree fits. */
internal object YamlKinds {
    // Each kind by its number; replaced whole as a kind is added, so a reader on any thread sees a complete table.
    @Volatile
    private var kinds = arrayOfNulls<YamlType>(64)

    /** [type]'s number (YamlType.number), below 64, so it is kept in a byte. */
    fun of(type: YamlType): Int {
        val number = type.number
        if (kinds[number] !== type) add(type)
        return number
    }

    private val adding = reentrantLock()

    private fun add(type: YamlType) = adding.withLock {
        kinds = kinds.copyOf().also { it[type.number] = type }
    }

    fun type(number: Int): YamlType = kinds[number]!!
}

/**
 * The tokens of [text] as IntelliJ's YAML lexer reads it (YAMLFlexLexer: runs of TEXT made one), in arrays of
 * [CHUNK] that are never copied as they grow. The lexer reads every character into a token, so each ends where the
 * next starts (YamlTreeTest). [cancelled] is called now and then, to stop a reading no longer wanted.
 *
 * Read up to [length] alone, it is the text before it as the lexer reads the whole text (the lexer still looks past
 * [length]). Given a line's start [checkAt], [readsOn] says whether a lexer that starts there reads the text after it as
 * this one does: both read the same tokens until they come to the same state, and from there on read alike.
 */
internal class YamlTokens(text: CharSequence, cancelled: () -> Unit = {}, val length: Int = text.length, checkAt: Int = -1) {
    var count = 0
        private set
    private val kinds = ArrayList<ByteArray>(1).also { it += ByteArray(minOf(CHUNK, maxOf(64, length + 1))) }
    private val starts = ArrayList<IntArray>(1).also { it += IntArray(kinds[0].size) }

    /**
     * Whether a lexer starting at [checkAt] reads on as this one; false where no line break ends there, or
     * a token runs past [length].
     */
    val readsOn: Boolean get() = converged && !crossed
    private var converged = false
    private var crossed = false

    /** The lexer's state just after the line break that ends at [checkAt]; null where none does. */
    var atCheck: YamlLexer? = null
        private set

    /** Whether the tokens before [offset] are [other]'s before it, each of the same kind and from the same start. */
    fun sameBefore(other: YamlTokens, offset: Int): Boolean {
        var i = 0
        while (i < count && start(i) < offset) {
            if (i >= other.count || other.start(i) != start(i) || other.kind(i) != kind(i)) return false
            i++
        }
        return i == other.count || other.start(i) >= offset
    }

    init {
        val lexer = YamlLexer()
        lexer.cleanMyState()
        lexer.reset(text, 0, text.length, 0)
        val textKind = YamlKinds.of(TEXT)
        var end = 0
        var last = -1
        // From the check: a lexer that starts there, read beside this one until both are in the same state.
        var fresh: YamlLexer? = null
        var compared = 0
        while (end < length || fresh != null) {
            val type = lexer.advance()
            if (fresh != null) {
                if (type !== fresh.advance() || type != null && (lexer.tokenStart != fresh.tokenStart || lexer.tokenEnd != fresh.tokenEnd)) {
                    fresh = null
                    if (end >= length) break
                } else if (type == null || lexer.sameState(fresh)) {
                    converged = true
                    fresh = null
                } else if (++compared == CONVERGE) {
                    fresh = null
                }
            }
            type ?: break
            val kind = YamlKinds.of(type)
            check(lexer.tokenStart == end) { "a YAML token does not start where the last ended" }
            end = lexer.tokenEnd
            if (lexer.tokenStart < length && end > length) crossed = true
            if (end == checkAt && type === EOL) {
                atCheck = lexer.stateCopy()
                fresh = YamlLexer().also {
                    it.cleanMyState()
                    it.reset(text, checkAt, text.length, 0)
                }
            }
            if (end > length) continue
            if (kind == textKind && last == textKind) continue
            if (count < CHUNK) {
                if (count == 0) cancelled()
                var k0 = kinds[0]
                if (count == k0.size) {
                    val grown = minOf(CHUNK, k0.size * 2)
                    k0 = k0.copyOf(grown)
                    kinds[0] = k0
                    starts[0] = starts[0].copyOf(grown)
                }
                k0[count] = kind.toByte()
                starts[0][count] = lexer.tokenStart
            } else {
                val at = count and MASK
                if (at == 0) {
                    cancelled()
                    kinds += ByteArray(CHUNK)
                    starts += IntArray(CHUNK)
                }
                kinds.last()[at] = kind.toByte()
                starts.last()[at] = lexer.tokenStart
            }
            last = kind
            count++
        }
        check(end >= length) { "the YAML tokens do not reach the text's end" }
    }

    fun kind(token: Int): Int = kinds[token ushr SHIFT][token and MASK].toInt()
    fun type(token: Int): YamlType = YamlKinds.type(kind(token))
    fun start(token: Int): Int = starts[token ushr SHIFT][token and MASK]
    fun end(token: Int): Int = if (token + 1 < count) start(token + 1) else length

    /** The token that holds [offset] (from its start to before its end), the last one at the text's end; -1 where there is none. */
    fun at(offset: Int): Int {
        if (count == 0 || offset < 0) return -1
        var low = 0
        var high = count - 1
        while (low < high) {
            val middle = (low + high + 1) ushr 1
            if (start(middle) <= offset) low = middle else high = middle - 1
        }
        return low
    }

    private companion object {
        const val SHIFT = 16
        const val CHUNK = 1 shl SHIFT
        const val MASK = CHUNK - 1
        // Tokens two lexers may read alike before coming to the same state.
        const val CONVERGE = 4096
    }
}

/**
 * The tree [YamlBuilder] makes, in arrays: its composite nodes numbered in the order they start (so a node's first
 * child, where it has one, is the next number), each with its kind, the tokens it holds (from its first to before its
 * end) and the number past its last descendant. A token is its parent's where no composite child holds it.
 */
internal class YamlTree(val text: CharSequence, val tokens: YamlTokens, count: Int) {
    internal var size = 0
    internal val kinds = ByteArray(count)
    internal val firstTokens = IntArray(count)
    internal val endTokens = IntArray(count)
    internal val pasts = IntArray(count)
    internal val parents = IntArray(count)

    /** The root: the first composite node. */
    val root: YamlNode get() = YamlNode.Composite(this, 0, null)

    fun offset(token: Int) = if (token < tokens.count) tokens.start(token) else tokens.length

    /** [node]'s first composite child, or -1. */
    fun firstChild(node: Int): Int = if (node + 1 < pasts[node]) node + 1 else -1

    /** The composite child of [parent] after its composite child [node], or -1. */
    fun nextChild(parent: Int, node: Int): Int = pasts[node].let { if (it < pasts[parent]) it else -1 }

    /** The ancestor of [node] (or itself) whose parent is [parent]. */
    private fun childHolding(parent: Int, node: Int): Int {
        var at = node
        while (parents[at] != parent) at = parents[at]
        return at
    }

    /** The composite child of [parent] before its composite child [node], or -1: the one holding the node numbered before. */
    fun prevChild(parent: Int, node: Int): Int = if (node - 1 == parent) -1 else childHolding(parent, node - 1)

    /** [parent]'s last composite child, or -1: the one holding its last descendant. */
    fun lastChild(parent: Int): Int = if (pasts[parent] - 1 == parent) -1 else childHolding(parent, pasts[parent] - 1)
}

/**
 * A node of a [YamlTree], made as it is asked for: a composite (with its parent, so that its neighbours are found at
 * once), or a token with the composite children each side of it. Nodes are values: two for the same node are equal, not
 * the same object.
 */
internal sealed class YamlNode {
    abstract val type: YamlType
    abstract val start: Int
    abstract val end: Int
    abstract val token: Boolean
    abstract val parent: YamlNode?
    abstract val prev: YamlNode?
    abstract val next: YamlNode?
    abstract val first: YamlNode?
    abstract val last: YamlNode?

    /** The children, in order. */
    val children: List<YamlNode>
        get() {
            val out = ArrayList<YamlNode>()
            var child = first
            while (child != null) {
                out += child
                child = child.next
            }
            return out
        }

    fun text(source: CharSequence): String = source.subSequence(start, end).toString()

    /** The leaf before this node in the whole tree. */
    fun prevLeaf(): YamlNode? {
        var node: YamlNode = this
        while (true) {
            val before = node.prev
            if (before != null) {
                var leaf: YamlNode = before
                while (!leaf.token) leaf = leaf.last ?: break
                return leaf
            }
            node = node.parent ?: return null
        }
    }

    /** This node and those under it, depth first, as IntelliJ walks a PSI tree. */
    fun descendants(): Sequence<YamlNode> = sequence {
        yield(this@YamlNode)
        var child = first
        while (child != null) {
            yieldAll(child.descendants())
            child = child.next
        }
    }

    class Composite(val tree: YamlTree, val id: Int, override val parent: Composite?) : YamlNode() {
        override val type: YamlType get() = YamlKinds.type(tree.kinds[id].toInt())
        override val start: Int get() = tree.offset(tree.firstTokens[id])
        override val end: Int get() = tree.offset(tree.endTokens[id])
        override val token: Boolean get() = false

        override val first: YamlNode?
            get() {
                val child = tree.firstChild(id)
                val from = tree.firstTokens[id]
                return when {
                    child >= 0 && tree.firstTokens[child] == from -> Composite(tree, child, this)
                    from < tree.endTokens[id] -> Leaf(tree, from, this, -1, child)
                    else -> null
                }
            }

        override val last: YamlNode?
            get() {
                val child = tree.lastChild(id)
                val end = tree.endTokens[id]
                return when {
                    child >= 0 && tree.endTokens[child] == end -> Composite(tree, child, this)
                    tree.firstTokens[id] < end -> Leaf(tree, end - 1, this, child, -1)
                    else -> null
                }
            }

        override val next: YamlNode?
            get() {
                val parent = parent ?: return null
                val after = tree.nextChild(parent.id, id)
                val end = tree.endTokens[id]
                return when {
                    after >= 0 && tree.firstTokens[after] == end -> Composite(tree, after, parent)
                    end < tree.endTokens[parent.id] -> Leaf(tree, end, parent, id, after)
                    else -> null
                }
            }

        override val prev: YamlNode?
            get() {
                val parent = parent ?: return null
                val before = tree.prevChild(parent.id, id)
                val from = tree.firstTokens[id]
                return when {
                    before >= 0 && tree.endTokens[before] == from -> Composite(tree, before, parent)
                    from > tree.firstTokens[parent.id] -> Leaf(tree, from - 1, parent, before, id)
                    else -> null
                }
            }

        override fun equals(other: Any?) = other is Composite && other.tree === tree && other.id == id
        override fun hashCode() = id
    }

    /** Token [at] of [owner], between its composite children [before] and [after] (-1: none). */
    class Leaf(private val tree: YamlTree, val at: Int, private val owner: Composite, private val before: Int, private val after: Int) : YamlNode() {
        override val type: YamlType get() = tree.tokens.type(at)
        override val start: Int get() = tree.tokens.start(at)
        override val end: Int get() = tree.tokens.end(at)
        override val token: Boolean get() = true
        override val parent: YamlNode get() = owner
        override val first: YamlNode? get() = null
        override val last: YamlNode? get() = null

        override val next: YamlNode?
            get() = when {
                after >= 0 && tree.firstTokens[after] == at + 1 -> Composite(tree, after, owner)
                at + 1 < tree.endTokens[owner.id] -> Leaf(tree, at + 1, owner, before, after)
                else -> null
            }

        override val prev: YamlNode?
            get() = when {
                before >= 0 && tree.endTokens[before] == at -> Composite(tree, before, owner)
                at > tree.firstTokens[owner.id] -> Leaf(tree, at - 1, owner, before, after)
                else -> null
            }

        override fun equals(other: Any?) = other is Leaf && other.tree === tree && other.at == at
        override fun hashCode() = at.inv()
    }
}

/**
 * IntelliJ's PsiBuilder as the YAML parser uses it (PsiBuilderImpl, idea/253.30387.90): white space and comments are
 * passed by as tokens are asked for; markers start, are dropped, rolled back to or done; and as the tree is built each
 * marker's edges are moved over the white space and comments beside them by its binder (a start after them, an end
 * before them, unless told otherwise). The production is kept in arrays: each entry a marker's number (its start) or
 * its number's complement (its end), and the token it stands before.
 */
internal class YamlBuilder(private val text: CharSequence, private val cancelled: () -> Unit = {}, private val tokens: YamlTokens = YamlTokens(text, cancelled)) {
    private val count = tokens.count
    private var current = 0
    private val whitespace = YamlKinds.of(WHITESPACE)
    private val comment = YamlKinds.of(COMMENT)

    private fun ignored(token: Int) = tokens.kind(token).let { it == whitespace || it == comment }

    /** Where a binder puts an edge among the white space and comment tokens beside it. */
    enum class Binder { LEFT, RIGHT, BEFORE_COMMENT, ALL }

    private fun edge(binder: Binder, from: Int, to: Int): Int = when (binder) {
        Binder.LEFT, Binder.ALL -> to - from
        Binder.RIGHT -> 0
        Binder.BEFORE_COMMENT -> (from until to).firstOrNull { tokens.kind(it) == comment }?.let { it - from } ?: (to - from)
    }

    // The production.
    // Sized from the tokens (a production has fewer entries than its text tokens), so a huge one is not copied as it grows.
    private var entries = IntArray(maxOf(32, count + minOf(1024, count / 4 + 16)))
    private var lexemes = IntArray(entries.size)
    private var size = 0

    // Each marker's kind and binders, by its number; numbers let go of are used again.
    private var kinds = ByteArray(maxOf(16, count / 2 + minOf(256, count / 8 + 8)))
    private var lefts = ByteArray(kinds.size)
    private var rights = ByteArray(kinds.size)
    // Each number's use: a marker of an earlier use is stale.
    private var uses = ByteArray(kinds.size)
    private var free = IntArray(64)
    private var freeCount = 0
    private var markers = 0

    private fun add(entry: Int, lexeme: Int) {
        if (size == entries.size) {
            entries = entries.copyOf(size + size / 2)
            lexemes = lexemes.copyOf(size + size / 2)
        }
        entries[size] = entry
        lexemes[size] = lexeme
        size++
    }

    private fun number(): Int {
        if (freeCount > 0) return free[--freeCount]
        if (markers == kinds.size) {
            val grown = markers + markers / 2
            kinds = kinds.copyOf(grown)
            lefts = lefts.copyOf(grown)
            rights = rights.copyOf(grown)
            uses = uses.copyOf(grown)
        }
        return markers++
    }

    private fun letGo(number: Int) {
        uses[number]++ // Counted round a byte: enough to tell a marker of the last use.
        if (freeCount == free.size) free = free.copyOf(freeCount * 2)
        free[freeCount++] = number
    }

    private fun startOf(number: Int): Int {
        for (i in size - 1 downTo 0) if (entries[i] == number) return i
        error("no such marker")
    }

    inner class Marker(private val number: Int) {
        private val use = uses[number]

        private fun live() = check(uses[number] == use) { "a YAML marker used after it was dropped or rolled back over" }

        fun drop() {
            live()
            val at = startOf(number)
            entries.copyInto(entries, at, at + 1, size)
            lexemes.copyInto(lexemes, at, at + 1, size)
            size--
            letGo(number)
        }

        fun rollbackTo() {
            live()
            val at = startOf(number)
            current = lexemes[at]
            for (i in at until size) if (entries[i] >= 0) letGo(entries[i])
            size = at
        }

        fun done(type: YamlType) {
            live()
            kinds[number] = YamlKinds.of(type).toByte()
            add(number.inv(), current)
        }

        fun error() = done(YamlElements.ERROR)

        fun binders(left: Binder, right: Binder) {
            lefts[number] = left.ordinal.toByte()
            rights[number] = right.ordinal.toByte()
        }
    }

    // Where skip last stopped: past white space and comments there already.
    private var skipped = -1

    private fun skip() {
        if (current == skipped) return
        while (current < count && ignored(current)) current++
        skipped = current
    }

    fun eof(): Boolean {
        skip()
        return current >= count
    }

    fun tokenType(): YamlType? = if (eof()) null else tokens.type(current)

    fun advance() {
        if (eof()) return
        if (++current and 0xFFFF == 0) cancelled()
    }

    fun mark(): Marker {
        if (size > 0) skip()
        val number = number()
        lefts[number] = Binder.LEFT.ordinal.toByte()
        rights[number] = Binder.RIGHT.ordinal.toByte()
        add(number, current)
        return Marker(number)
    }

    fun lookAhead(steps: Int): YamlType? {
        var cur = forward(current)
        repeat(steps) { cur = forward(cur + 1) }
        return if (cur < count) tokens.type(cur) else null
    }

    private fun forward(from: Int): Int {
        var i = from
        while (i < count && ignored(i)) i++
        return i
    }

    fun rawLookup(steps: Int): YamlType? = (current + steps).let { if (it in 0 until count) tokens.type(it) else null }

    fun rawTokenTypeStart(steps: Int): Int {
        val cur = current + steps
        if (cur < 0) return -1
        if (cur >= count) return tokens.length
        return tokens.start(cur)
    }

    fun currentOffset(): Int = if (eof()) tokens.length else tokens.start(current)

    /** The tree the production makes, its edges balanced over white space and comments. */
    fun tree(): YamlNode {
        check(size > 0 && entries[0] >= 0 && entries[size - 1] == entries[0].inv()) { "the YAML tree's markers do not balance" }
        balance()
        var nodes = 0
        for (i in 0 until size) if (entries[i] >= 0) nodes++
        val tree = YamlTree(text, tokens, nodes)
        val stack = IntArray(nodes)
        var depth = 0
        var token = 0
        for (i in 0 until size) {
            if (i and 0xFFFF == 0) cancelled()
            val entry = entries[i]
            val lexeme = if (i == size - 1) count else lexemes[i]
            if (depth > 0) token = maxOf(token, minOf(lexeme, count))
            if (entry >= 0) {
                val node = tree.size++
                tree.firstTokens[node] = if (depth > 0) token else minOf(lexeme, count)
                tree.parents[node] = if (depth > 0) stack[depth - 1] else -1
                stack[depth++] = node
            } else {
                // Done in the order they started, as PsiBuilder has them (a marker is done after those started in it).
                val node = stack[--depth]
                tree.endTokens[node] = token
                tree.kinds[node] = kinds[entry.inv()]
                tree.pasts[node] = tree.size
            }
        }
        check(depth == 0) { "the YAML tree's markers do not balance" }
        return tree.root
    }

    /** PsiBuilderImpl.balanceWhiteSpaces: each edge but the root's, moved over the white space and comments by its binder. */
    private fun balance() {
        var last = 0
        for (i in 1 until size - 1) {
            val entry = entries[i]
            val binder = Binder.entries[(if (entry < 0) rights[entry.inv()] else lefts[entry]).toInt()]
            val lexeme = lexemes[i]
            val previous = lexemes[i - 1]
            var wsStart = maxOf(lexeme, last)
            while (wsStart > previous && ignored(wsStart - 1)) wsStart--
            val wsEnd = forward(lexeme)
            if (wsStart != wsEnd) {
                lexemes[i] = wsStart + edge(binder, wsStart, wsEnd)
            } else if (lexeme < wsStart) {
                lexemes[i] = wsStart
            }
            last = lexemes[i]
        }
    }

    companion object {
        /** IntelliJ's YAML parser's binder for a block node's start: before its first comment, else after the white space. */
        val BEFORE_COMMENT = Binder.BEFORE_COMMENT
        val ALL = Binder.ALL
    }
}

/** IntelliJ IDEA's YAML parser (YAMLParser, idea/253.30387.90), over [YamlBuilder]. */
/**
 * A text nested deeper than [YamlParser.MAX_NESTING] levels, which the parser does not read: it and what reads its tree
 * recurse once a level, and past that a thread's stack runs out (natively that ends the program, IDE-131).
 */
internal class YamlTooDeep : RuntimeException()

internal class YamlParser(private val builder: YamlBuilder) {
    private var eolSeen = false
    // Block nodes and flow collections open around the token being read.
    private var nesting = 0
    private var indent = 0
    private var afterLastEol: YamlBuilder.Marker? = null
    private val stopTokens = ArrayList<YamlTypes>()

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
        if (++nesting > MAX_NESTING) throw YamlTooDeep()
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
        nesting--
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
        if (stopTokens.isNotEmpty() && stopTokens.last() == HASH_STOP && tokenType() === YamlTokenTypes.SCALAR_KEY) {
            parseScalarKeyValue(indent)
        } else {
            stopTokens += typesOf(COLON)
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
        if (++nesting > MAX_NESTING) throw YamlTooDeep()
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
        nesting--
        return YamlElements.HASH
    }

    private fun parseArray(): YamlType {
        if (++nesting > MAX_NESTING) throw YamlTooDeep()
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
        nesting--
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

    companion object {
        /** The folding parser and its tree walkers share the native stack limit with the YAML composer. */
        val MAX_NESTING = minOf(1000, nestingLimit)
        private val HASH_STOP = typesOf(YamlTokenTypes.RBRACE, YamlTokenTypes.COMMA)
        private val ARRAY_STOP = typesOf(YamlTokenTypes.RBRACKET, YamlTokenTypes.COMMA)
    }
}
