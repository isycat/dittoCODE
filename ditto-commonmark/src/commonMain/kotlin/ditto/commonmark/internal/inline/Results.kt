// Ported line for line from commonmark-java 0.32.0 (BSD 2-Clause, Copyright (c) 2015, Robin Stocker).
// Notices: ditto/commonmark/THIRD-PARTY.txt.

package ditto.commonmark.internal.inline

import ditto.commonmark.node.Node
import ditto.commonmark.parser.beta.LinkResult
import ditto.commonmark.parser.beta.ParsedInline
import ditto.commonmark.parser.beta.Position

class LinkResultImpl(val type: Type, val node: Node, val position: Position) : LinkResult {
    enum class Type { WRAP, REPLACE }

    var isIncludeMarker: Boolean = false
        private set

    override fun includeMarker(): LinkResult {
        isIncludeMarker = true
        return this
    }
}

class ParsedInlineImpl(val node: Node, val position: Position) : ParsedInline
