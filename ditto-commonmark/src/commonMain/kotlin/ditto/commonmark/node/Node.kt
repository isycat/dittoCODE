// Ported line for line from commonmark-java 0.32.0 (BSD 2-Clause, Copyright (c) 2015, Robin Stocker).
// Notices: ditto/commonmark/THIRD-PARTY.txt.

package ditto.commonmark.node

/** The base of every node of the tree: its parent, siblings and children, and where in the input it stood. */
abstract class Node {
    private var parentNode: Node? = null
    var firstChild: Node? = null
        private set
    var lastChild: Node? = null
        private set
    var previous: Node? = null
        private set
    var next: Node? = null
        private set
    private var spans: MutableList<SourceSpan>? = null

    abstract fun accept(visitor: Visitor)

    open val parent: Node? get() = parentNode

    protected open fun setParent(parent: Node?) {
        parentNode = parent
    }

    open fun appendChild(child: Node) {
        child.unlink()
        child.setParent(this)
        val last = lastChild
        if (last != null) {
            last.next = child
            child.previous = last
        } else {
            firstChild = child
        }
        lastChild = child
    }

    fun prependChild(child: Node) {
        child.unlink()
        child.setParent(this)
        val first = firstChild
        if (first != null) {
            first.previous = child
            child.next = first
            firstChild = child
        } else {
            firstChild = child
            lastChild = child
        }
    }

    fun unlink() {
        val prev = previous
        val nxt = next
        val par = parentNode
        if (prev != null) prev.next = nxt else if (par != null) par.firstChild = nxt
        if (nxt != null) nxt.previous = prev else if (par != null) par.lastChild = prev
        parentNode = null
        next = null
        previous = null
    }

    fun insertAfter(sibling: Node) {
        sibling.unlink()
        sibling.next = next
        sibling.next?.previous = sibling
        sibling.previous = this
        next = sibling
        sibling.parentNode = parentNode
        if (sibling.next == null) sibling.parentNode!!.lastChild = sibling
    }

    fun insertBefore(sibling: Node) {
        sibling.unlink()
        sibling.previous = previous
        sibling.previous?.next = sibling
        sibling.next = this
        previous = sibling
        sibling.parentNode = parentNode
        if (sibling.previous == null) sibling.parentNode!!.firstChild = sibling
    }

    /** Where the node stood in the input, where the parser was asked to keep it ([ditto.commonmark.parser.IncludeSourceSpans]). */
    var sourceSpans: List<SourceSpan>
        get() = spans?.toList() ?: emptyList()
        set(value) {
            spans = if (value.isEmpty()) null else ArrayList(value)
        }

    fun addSourceSpan(sourceSpan: SourceSpan) {
        (spans ?: ArrayList<SourceSpan>().also { spans = it }).add(sourceSpan)
    }

    override fun toString(): String = this::class.simpleName + "{" + toStringAttributes() + "}"

    protected open fun toStringAttributes(): String = ""
}

/** A block node, whose parent is a block too. */
abstract class Block : Node() {
    override val parent: Block? get() = super.parent as Block?

    override fun setParent(parent: Node?) {
        require(parent is Block) { "Parent of block must also be block (can not be inline)" }
        super.setParent(parent)
    }
}

/** An inline node of an extension's. */
abstract class CustomNode : Node() {
    override fun accept(visitor: Visitor) = visitor.visit(this)
}

/** A block node of an extension's. */
abstract class CustomBlock : Block() {
    override fun accept(visitor: Visitor) = visitor.visit(this)
}

/** A node written between delimiters, as `*` or `**`. */
interface Delimited {
    val openingDelimiter: String?
    val closingDelimiter: String?
}

/** Iterating nodes. */
object Nodes {
    /** The nodes between [start] and [end], neither included. */
    fun between(start: Node, end: Node?): Iterable<Node> = Iterable {
        object : Iterator<Node> {
            private var node: Node? = start.next
            override fun hasNext(): Boolean = node != null && node !== end
            override fun next(): Node {
                val result = node!!
                node = result.next
                return result
            }
        }
    }
}
