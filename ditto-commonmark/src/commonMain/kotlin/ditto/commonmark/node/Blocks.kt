// Ported line for line from commonmark-java 0.32.0 (BSD 2-Clause, Copyright (c) 2015, Robin Stocker).
// Notices: ditto/commonmark/THIRD-PARTY.txt.

package ditto.commonmark.node

class Document : Block() {
    override fun accept(visitor: Visitor) = visitor.visit(this)
}

class BlockQuote : Block() {
    override fun accept(visitor: Visitor) = visitor.visit(this)
}

open class Paragraph : Block() {
    override fun accept(visitor: Visitor) = visitor.visit(this)
}

class Heading : Block() {
    var level: Int = 0
    override fun accept(visitor: Visitor) = visitor.visit(this)
}

class ThematicBreak : Block() {
    var literal: String = ""
    override fun accept(visitor: Visitor) = visitor.visit(this)
}

class HtmlBlock : Block() {
    var literal: String = ""
    override fun accept(visitor: Visitor) = visitor.visit(this)
}

class IndentedCodeBlock : Block() {
    var literal: String = ""
    override fun accept(visitor: Visitor) = visitor.visit(this)
}

class FencedCodeBlock : Block() {
    var fenceCharacter: String? = null
    var openingFenceLength: Int? = null
        set(value) {
            require(value == null || value >= 3) { "openingFenceLength needs to be >= 3" }
            checkFenceLengths(value, closingFenceLength)
            field = value
        }
    var closingFenceLength: Int? = null
        set(value) {
            require(value == null || value >= 3) { "closingFenceLength needs to be >= 3" }
            checkFenceLengths(openingFenceLength, value)
            field = value
        }
    var fenceIndent: Int = 0
    var info: String = ""
    var literal: String = ""

    override fun accept(visitor: Visitor) = visitor.visit(this)

    private companion object {
        fun checkFenceLengths(opening: Int?, closing: Int?) {
            if (opening != null && closing != null) {
                require(closing >= opening) { "fence lengths required to be: closingFenceLength >= openingFenceLength" }
            }
        }
    }
}

class LinkReferenceDefinition() : Block() {
    var label: String? = null
    var destination: String = ""
    var title: String? = null

    constructor(label: String?, destination: String, title: String?) : this() {
        this.label = label
        this.destination = destination
        this.title = title
    }

    override fun accept(visitor: Visitor) = visitor.visit(this)
}

abstract class ListBlock : Block() {
    var isTight: Boolean = false
}

class BulletList : ListBlock() {
    var marker: String? = null
    override fun accept(visitor: Visitor) = visitor.visit(this)
}

class OrderedList : ListBlock() {
    var markerDelimiter: String? = null
    var markerStartNumber: Int? = null
    override fun accept(visitor: Visitor) = visitor.visit(this)
}

class ListItem : Block() {
    var markerIndent: Int? = null
    var contentIndent: Int? = null
    override fun accept(visitor: Visitor) = visitor.visit(this)
}
