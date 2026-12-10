// Ported line for line from commonmark-java 0.32.0 (BSD 2-Clause, Copyright (c) 2015, Robin Stocker).
// Notices: ditto/commonmark/THIRD-PARTY.txt.

package ditto.commonmark.node

class Text() : Node() {
    var literal: String = ""

    constructor(literal: String) : this() {
        this.literal = literal
    }

    override fun accept(visitor: Visitor) = visitor.visit(this)
    override fun toStringAttributes(): String = "literal=$literal"
}

class Code() : Node() {
    var literal: String = ""

    constructor(literal: String) : this() {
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
    var destination: String = ""
    var title: String? = null

    constructor(destination: String, title: String?) : this() {
        this.destination = destination
        this.title = title
    }

    override fun accept(visitor: Visitor) = visitor.visit(this)
    override fun toStringAttributes(): String = "destination=$destination, title=$title"
}

class Image() : Node() {
    var destination: String = ""
    var title: String? = null

    constructor(destination: String, title: String?) : this() {
        this.destination = destination
        this.title = title
    }

    override fun accept(visitor: Visitor) = visitor.visit(this)
    override fun toStringAttributes(): String = "destination=$destination, title=$title"
}

class HtmlInline : Node() {
    var literal: String = ""
    override fun accept(visitor: Visitor) = visitor.visit(this)
}

class SoftLineBreak : Node() {
    override fun accept(visitor: Visitor) = visitor.visit(this)
}

class HardLineBreak : Node() {
    override fun accept(visitor: Visitor) = visitor.visit(this)
}
