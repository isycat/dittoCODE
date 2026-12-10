package ditto.commonmark.node

class Text() : Node() {
    var literal: String? = null

    constructor(literal: String?) : this() {
        this.literal = literal
    }

    override fun accept(visitor: Visitor) = visitor.visit(this)
    override fun toStringAttributes(): String = "literal=$literal"
}

class Code() : Node() {
    var literal: String? = null

    constructor(literal: String?) : this() {
        this.literal = literal
    }

    override fun accept(visitor: Visitor) = visitor.visit(this)
}

class Emphasis() : Node(), Delimited {
    var delimiter: String? = null

    constructor(delimiter: String?) : this() {
        this.delimiter = delimiter
    }

    override val openingDelimiter: String? get() = delimiter
    override val closingDelimiter: String? get() = delimiter
    override fun accept(visitor: Visitor) = visitor.visit(this)
}

class StrongEmphasis() : Node(), Delimited {
    var delimiter: String? = null

    constructor(delimiter: String?) : this() {
        this.delimiter = delimiter
    }

    override val openingDelimiter: String? get() = delimiter
    override val closingDelimiter: String? get() = delimiter
    override fun accept(visitor: Visitor) = visitor.visit(this)
}

class Link() : Node() {
    var destination: String? = null
    var title: String? = null

    constructor(destination: String?, title: String?) : this() {
        this.destination = destination
        this.title = title
    }

    override fun accept(visitor: Visitor) = visitor.visit(this)
    override fun toStringAttributes(): String = "destination=$destination, title=$title"
}

class Image() : Node() {
    var destination: String? = null
    var title: String? = null

    constructor(destination: String?, title: String?) : this() {
        this.destination = destination
        this.title = title
    }

    override fun accept(visitor: Visitor) = visitor.visit(this)
    override fun toStringAttributes(): String = "destination=$destination, title=$title"
}

class HtmlInline : Node() {
    var literal: String? = null
    override fun accept(visitor: Visitor) = visitor.visit(this)
}

class SoftLineBreak : Node() {
    override fun accept(visitor: Visitor) = visitor.visit(this)
}

class HardLineBreak : Node() {
    override fun accept(visitor: Visitor) = visitor.visit(this)
}
