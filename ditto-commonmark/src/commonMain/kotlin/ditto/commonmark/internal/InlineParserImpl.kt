// Ported line for line from commonmark-java 0.32.0 (BSD 2-Clause, Copyright (c) 2015, Robin Stocker).
// Notices: ditto/commonmark/THIRD-PARTY.txt.

package ditto.commonmark.internal

import ditto.commonmark.internal.inline.AsteriskDelimiterProcessor
import ditto.commonmark.internal.inline.AutolinkInlineParser
import ditto.commonmark.internal.inline.BackslashInlineParser
import ditto.commonmark.internal.inline.BackticksInlineParser
import ditto.commonmark.internal.inline.CoreLinkProcessor
import ditto.commonmark.internal.inline.EntityInlineParser
import ditto.commonmark.internal.inline.HtmlInlineParser
import ditto.commonmark.internal.inline.LinkResultImpl
import ditto.commonmark.internal.inline.ParsedInlineImpl
import ditto.commonmark.internal.inline.UnderscoreDelimiterProcessor
import ditto.commonmark.internal.util.Escaping
import ditto.commonmark.internal.util.LinkScanner
import ditto.commonmark.node.HardLineBreak
import ditto.commonmark.node.Node
import ditto.commonmark.node.SoftLineBreak
import ditto.commonmark.node.SourceSpans
import ditto.commonmark.node.Text
import ditto.commonmark.parser.InlineParser
import ditto.commonmark.parser.InlineParserContext
import ditto.commonmark.parser.SourceLines
import ditto.commonmark.parser.beta.InlineContentParser
import ditto.commonmark.parser.beta.InlineContentParserFactory
import ditto.commonmark.parser.beta.InlineParserState
import ditto.commonmark.parser.beta.LinkInfo
import ditto.commonmark.parser.beta.LinkProcessor
import ditto.commonmark.parser.beta.Position
import ditto.commonmark.parser.beta.Scanner
import ditto.commonmark.parser.delimiter.DelimiterProcessor
import ditto.commonmark.text.Characters

class InlineParserImpl(private val context: InlineParserContext) : InlineParser, InlineParserState {
    private val inlineContentParserFactories = calculateInlineContentParserFactories(context.customInlineContentParserFactories)
    private val delimiterProcessors = calculateDelimiterProcessors(context.customDelimiterProcessors)
    private val linkProcessors = calculateLinkProcessors(context.customLinkProcessors)
    private val linkMarkers = calculateLinkMarkers(context.customLinkMarkers)
    private val maxInlineNesting = context.maxInlineNesting
    private val limitInlineNesting = maxInlineNesting != Int.MAX_VALUE
    private val specialCharacters = calculateSpecialCharacters(linkMarkers, delimiterProcessors.keys, inlineContentParserFactories)

    // How deeply nested each inline node we created is, keyed by node identity (Node does not override equals). A
    // node's depth is one more than the deepest recorded depth among the nodes it wraps, so it accounts for its whole
    // subtree without having to walk it. Both emphasis-like delimiters and links/images record here and read from
    // here, so neither can be used to hide depth from the other. Only maintained when limitInlineNesting is set.
    private val nestingDepths = HashMap<Node, Int>()

    private var inlineParsers: Map<Char, List<InlineContentParser>> = emptyMap()
    private var scanner: Scanner? = null
    private var includeSourceSpans = false
    private var trailingSpaces = 0

    /** Top delimiter (emphasis, strong emphasis or custom emphasis). (Brackets are on a separate stack, different from the algorithm described in the spec.) */
    private var lastDelimiter: Delimiter? = null

    /** Top opening bracket (`[` or `![)`). */
    private var lastBracket: Bracket? = null

    private fun calculateInlineContentParserFactories(customFactories: List<InlineContentParserFactory>): List<InlineContentParserFactory> {
        // Custom parsers can override built-in parsers if they want, so make sure they are tried first
        val list = ArrayList(customFactories)
        list.add(BackslashInlineParser.Factory())
        list.add(BackticksInlineParser.Factory())
        list.add(EntityInlineParser.Factory())
        list.add(AutolinkInlineParser.Factory())
        list.add(HtmlInlineParser.Factory())
        return list
    }

    private fun calculateLinkProcessors(linkProcessors: List<LinkProcessor>): List<LinkProcessor> {
        // Custom link processors can override the built-in behavior, so make sure they are tried first
        val list = ArrayList(linkProcessors)
        list.add(CoreLinkProcessor())
        return list
    }

    private fun createInlineContentParsers(): Map<Char, List<InlineContentParser>> {
        val map = HashMap<Char, MutableList<InlineContentParser>>()
        for (factory in inlineContentParserFactories) {
            val parser = factory.create()
            for (c in factory.triggerCharacters) map.getOrPut(c) { ArrayList() }.add(parser)
        }
        return map
    }

    override fun scanner(): Scanner = scanner!!

    /** Parse content in block into inline children, appending them to the block node. */
    override fun parse(lines: SourceLines, node: Node) {
        reset(lines)
        while (true) {
            val nodes = parseInline() ?: break
            for (n in nodes) node.appendChild(n)
        }
        processDelimiters(null)
        mergeChildTextNodes(node)
    }

    internal fun reset(lines: SourceLines) {
        scanner = Scanner.of(lines)
        includeSourceSpans = lines.sourceSpans.isNotEmpty()
        trailingSpaces = 0
        lastDelimiter = null
        lastBracket = null
        nestingDepths.clear()
        inlineParsers = createInlineContentParsers()
    }

    private fun text(sourceLines: SourceLines): Text {
        val text = Text(sourceLines.content)
        text.sourceSpans = sourceLines.sourceSpans
        return text
    }

    /** Parse the next inline element in subject, advancing our position. On success, return the new inline node(s). On failure, return null. */
    private fun parseInline(): List<Node>? {
        val scanner = scanner()
        val c = scanner.peek()
        when (c) {
            '[' -> return listOf(parseOpenBracket())
            ']' -> return listOf(parseCloseBracket())
            '\n' -> return listOf(parseLineBreak())
            Scanner.END -> return null
        }

        if (linkMarkers[c]) {
            val markerPosition = scanner.position()
            val nodes = parseLinkMarker()
            if (nodes != null) return nodes
            // Reset and try other things (e.g. inline parsers below)
            scanner.setPosition(markerPosition)
        }

        // No inline parser, delimiter or other special handling.
        if (!specialCharacters[c]) return listOf(parseText())

        val inlineParsers = this.inlineParsers[c]
        if (inlineParsers != null) {
            val position = scanner.position()
            for (inlineParser in inlineParsers) {
                val parsedInline = inlineParser.tryParse(this)
                if (parsedInline is ParsedInlineImpl) {
                    val node = parsedInline.node
                    scanner.setPosition(parsedInline.position)
                    if (includeSourceSpans && node.sourceSpans.isEmpty()) {
                        node.sourceSpans = scanner.getSource(position, scanner.position()).sourceSpans
                    }
                    return listOf(node)
                } else {
                    // Reset position
                    scanner.setPosition(position)
                }
            }
        }

        val delimiterProcessor = delimiterProcessors[c]
        if (delimiterProcessor != null) {
            val nodes = parseDelimiters(delimiterProcessor, c)
            if (nodes != null) return nodes
        }

        // If we get here, even for a special/delimiter character, we will just treat it as text.
        return listOf(parseText())
    }

    /** Attempt to parse delimiters like emphasis, strong emphasis or custom delimiters. */
    private fun parseDelimiters(delimiterProcessor: DelimiterProcessor, delimiterChar: Char): List<Node>? {
        val res = scanDelimiters(delimiterProcessor, delimiterChar) ?: return null
        val characters = res.characters

        // Add entry to stack for this opener
        val delimiter = Delimiter(characters, delimiterChar, res.canOpen, res.canClose, lastDelimiter)
        lastDelimiter = delimiter
        delimiter.previous?.next = delimiter

        return characters
    }

    /** Add open bracket to delimiter stack and add a text node to block's children. */
    private fun parseOpenBracket(): Node {
        val scanner = scanner()
        val start = scanner.position()
        scanner.next()
        val contentPosition = scanner.position()

        val node = text(scanner.getSource(start, contentPosition))

        // Add entry to stack for this opener
        addBracket(Bracket.link(node, start, contentPosition, lastBracket, lastDelimiter))

        return node
    }

    /** If next character is `[`, add a bracket to the stack. Otherwise, return null. */
    private fun parseLinkMarker(): List<Node>? {
        val scanner = scanner()
        val markerPosition = scanner.position()
        scanner.next()
        val bracketPosition = scanner.position()
        if (scanner.next('[')) {
            val contentPosition = scanner.position()
            val bangNode = text(scanner.getSource(markerPosition, bracketPosition))
            val bracketNode = text(scanner.getSource(bracketPosition, contentPosition))

            // Add entry to stack for this opener
            addBracket(Bracket.withMarker(bangNode, markerPosition, bracketNode, bracketPosition, contentPosition, lastBracket, lastDelimiter))
            return listOf(bangNode, bracketNode)
        }
        return null
    }

    /** Try to match close bracket against an opening in the delimiter stack. Return either a link or image, or a plain [ character. If there is a matching delimiter, remove it from the delimiter stack. */
    private fun parseCloseBracket(): Node {
        val scanner = scanner()
        val beforeClose = scanner.position()
        scanner.next()
        val afterClose = scanner.position()

        // Get previous `[` or `![`
        val opener = lastBracket
            // No matching opener, just return a literal.
            ?: return text(scanner.getSource(beforeClose, afterClose))

        if (!opener.allowed) {
            // Matching opener, but it's not allowed, just return a literal.
            removeLastBracket()
            return text(scanner.getSource(beforeClose, afterClose))
        }

        val linkOrImage = parseLinkOrImage(opener, beforeClose)
        if (linkOrImage != null) return linkOrImage
        scanner.setPosition(afterClose)

        // Nothing parsed, just parse the bracket as text and continue
        removeLastBracket()
        return text(scanner.getSource(beforeClose, afterClose))
    }

    private fun parseLinkOrImage(opener: Bracket, beforeClose: Position): Node? {
        val scanner = scanner()
        val linkInfo = parseLinkInfo(opener, beforeClose) ?: return null
        val processorStartPosition = scanner.position()

        for (linkProcessor in linkProcessors) {
            val linkResult = linkProcessor.process(linkInfo, scanner, context)
            if (linkResult !is LinkResultImpl) {
                // Reset position in case the processor used the scanner, and it didn't work out.
                scanner.setPosition(processorStartPosition)
                continue
            }

            val node = linkResult.node
            val position = linkResult.position
            val includeMarker = linkResult.isIncludeMarker

            when (linkResult.type) {
                LinkResultImpl.Type.WRAP -> {
                    scanner.setPosition(position)
                    return wrapBracket(opener, node, includeMarker)
                }
                LinkResultImpl.Type.REPLACE -> {
                    scanner.setPosition(position)
                    return replaceBracket(opener, node, includeMarker)
                }
            }
        }

        return null
    }

    private fun parseLinkInfo(opener: Bracket, beforeClose: Position): LinkInfo? {
        val scanner = scanner()
        // Check to see if we have a link (or image, with a ! in front). The different types:
        // - Inline:       `[foo](/uri)` or with optional title `[foo](/uri "title")`
        // - Reference links
        //   - Full:      `[foo][bar]` (foo is the text and bar is the label that needs to match a reference)
        //   - Collapsed: `[foo][]`    (foo is both the text and label)
        //   - Shortcut:  `[foo]`      (foo is both the text and label)

        // Starting position is after the closing `]`
        val afterClose = scanner.position()

        // Maybe an inline link/image
        val destinationTitle = parseInlineDestinationTitle(scanner)
        if (destinationTitle != null) {
            return LinkInfoImpl(
                opener.markerNode,
                opener.bracketNode,
                opener.contentPosition,
                beforeClose,
                null,
                destinationTitle.destination,
                destinationTitle.title,
                afterClose,
            )
        }
        // Not an inline link/image, rewind back to after `]`.
        scanner.setPosition(afterClose)

        // Maybe a reference link/image like `[foo][bar]`, `[foo][]` or `[foo]`.
        // Note that even `[foo](` could be a valid link if foo is a reference, which is why we try this even if the `(`
        // failed to be parsed as an inline link/image before.

        // See if there's a link label like `[bar]` or `[]`
        val label = parseLinkLabel(scanner)
        if (label == null) {
            // No label, rewind back
            scanner.setPosition(afterClose)
        }
        val textIsReference = label.isNullOrEmpty()
        if (opener.bracketAfter && textIsReference && opener.markerNode == null) {
            // In case of shortcut or collapsed links, the text is used as the reference. But the reference is not
            // allowed to contain an unescaped bracket, so if that's the case we don't need to continue. This is an
            // optimization.
            return null
        }

        return LinkInfoImpl(opener.markerNode, opener.bracketNode, opener.contentPosition, beforeClose, label, null, null, afterClose)
    }

    private fun wrapBracket(opener: Bracket, wrapperNode: Node, includeMarker: Boolean): Node? {
        // Wrapping this content would nest it one level deeper. Images can contain images, so without a limit input
        // like "![".repeat(n) + "x" + "](u)".repeat(n) nests arbitrarily deep, same as for delimiters. Bail out before
        // changing anything; the caller then treats the brackets as plain text.
        //
        // Note that this can under-count by whatever nesting the processDelimiters call below adds to the content
        // afterwards (e.g. "[*a*](u)" with a limit of 1 still wraps, resulting in depth 2). That's bounded: the depth
        // recorded at the end of this method is exact by then, so anything wrapping the result sees the true depth,
        // and the tree can exceed the limit by at most one level.
        if (limitInlineNesting && opener.contentNestingDepth >= maxInlineNesting) return null

        // Add all nodes between the opening bracket and now (closing bracket) as child nodes of the link
        var n = opener.bracketNode.next
        while (n != null) {
            val next = n.next
            wrapperNode.appendChild(n)
            n = next
        }

        if (includeSourceSpans) {
            val startPosition = if (includeMarker && opener.markerPosition != null) opener.markerPosition else opener.bracketPosition
            wrapperNode.sourceSpans = scanner().getSource(startPosition, scanner().position()).sourceSpans
        }

        // Process delimiters such as emphasis inside link/image
        processDelimiters(opener.previousDelimiter)
        mergeChildTextNodes(wrapperNode)
        // We don't need the corresponding text node anymore, we turned it into a link/image node
        if (includeMarker && opener.markerNode != null) opener.markerNode.unlink()
        opener.bracketNode.unlink()
        removeLastBracket()

        // Record the depth after removing the bracket, so that it counts towards the content of the enclosing bracket
        // (if any) instead of this one. Note that processDelimiters above may have nested the content further, which
        // contentNestingDepth includes by now.
        recordNestingDepth(wrapperNode, opener.contentNestingDepth + 1)

        // Links within links are not allowed. We found this link, so there can be no other links around it.
        if (opener.markerNode == null) disallowPreviousLinks()

        return wrapperNode
    }

    private fun replaceBracket(opener: Bracket, node: Node, includeMarker: Boolean): Node {
        // Remove delimiters (but keep text nodes)
        while (lastDelimiter != null && lastDelimiter !== opener.previousDelimiter) removeDelimiterKeepNode(lastDelimiter!!)

        if (includeSourceSpans) {
            val startPosition = if (includeMarker && opener.markerPosition != null) opener.markerPosition else opener.bracketPosition
            node.sourceSpans = scanner().getSource(startPosition, scanner().position()).sourceSpans
        }

        removeLastBracket()

        // Remove nodes that we added since the opener, because we're replacing them
        var n: Node? = if (includeMarker && opener.markerNode != null) opener.markerNode else opener.bracketNode
        while (n != null) {
            val next = n.next
            n.unlink()
            n = next
        }

        // Record the depth after removing the bracket, so that it counts towards the content of the enclosing bracket
        // (if any) instead of this one. The replacement node typically has no children (e.g. a footnote reference),
        // but a LinkProcessor is free to attach some, so measure them.
        recordNestingDepth(node, nestingDepthOfSiblings(node.firstChild, null) + 1)

        // Links within links are not allowed. We found this link, so there can be no other links around it. Note that
        // this makes any syntax like `[foo]` behave the same as built-in links, which is probably a good default (it
        // works for footnotes). It might be useful for a `LinkProcessor` to be able to specify the behavior; something
        // we could add to `LinkResult` in the future if requested.
        if (opener.markerNode == null || !includeMarker) disallowPreviousLinks()

        return node
    }

    private fun addBracket(bracket: Bracket) {
        lastBracket?.bracketAfter = true
        lastBracket = bracket
    }

    private fun removeLastBracket() {
        val bracket = lastBracket!!
        val previous = bracket.previous
        lastBracket = previous
        // Whatever was nested inside this bracket is now content of the enclosing bracket, either as the child nodes of
        // the link/image this bracket formed, or (if it didn't form one) as the nodes that were between the brackets.
        if (previous != null && bracket.contentNestingDepth > previous.contentNestingDepth) {
            previous.contentNestingDepth = bracket.contentNestingDepth
        }
    }

    private fun disallowPreviousLinks() {
        var bracket = lastBracket
        while (bracket != null) {
            if (bracket.markerNode == null) {
                // Disallow link opener. It will still get matched, but will not result in a link.
                bracket.allowed = false
            }
            bracket = bracket.previous
        }
    }

    private fun parseLineBreak(): Node {
        scanner().next()
        val hard = trailingSpaces >= 2
        trailingSpaces = 0
        return if (hard) HardLineBreak() else SoftLineBreak()
    }

    /** Parse the next character as plain text, and possibly more if the following characters are non-special. */
    private fun parseText(): Node {
        val scanner = scanner()
        val start = scanner.position()
        scanner.next()
        var c: Char
        while (true) {
            c = scanner.peek()
            if (c == Scanner.END || specialCharacters[c]) break
            scanner.next()
        }

        val source = scanner.getSource(start, scanner.position())
        var content = source.content

        if (c == '\n') {
            // We parsed until the end of the line. Trim any trailing spaces and remember them (for hard line breaks).
            val end = Characters.skipBackwards(' ', content, content.length - 1, 0) + 1
            trailingSpaces = content.length - end
            content = content.substring(0, end)
        } else if (c == Scanner.END) {
            // For the last line, both tabs and spaces are trimmed for some reason (checked with commonmark.js).
            val end = Characters.skipSpaceTabBackwards(content, content.length - 1, 0) + 1
            content = content.substring(0, end)
        }

        val text = Text(content)
        text.sourceSpans = source.sourceSpans
        return text
    }

    /** Scan a sequence of characters with code delimiterChar, and return information about the number of delimiters and whether they are positioned such that they can open and/or close emphasis or strong emphasis. */
    private fun scanDelimiters(delimiterProcessor: DelimiterProcessor, delimiterChar: Char): DelimiterData? {
        val scanner = scanner()
        val before = scanner.peekPreviousCodePoint()
        val start = scanner.position()

        // Quick check to see if we have enough delimiters.
        val delimiterCount = scanner.matchMultiple(delimiterChar)
        if (delimiterCount < delimiterProcessor.minLength) {
            scanner.setPosition(start)
            return null
        }

        // We do have enough, extract a text node for each delimiter character.
        val delimiters = ArrayList<Text>()
        scanner.setPosition(start)
        var positionBefore = start
        while (scanner.next(delimiterChar)) {
            delimiters.add(text(scanner.getSource(positionBefore, scanner.position())))
            positionBefore = scanner.position()
        }

        val after = scanner.peekCodePoint()

        // We could be more lazy here, in most cases we don't need to do every match case.
        val end = Scanner.END.code
        val beforeIsPunctuation = before == end || Characters.isPunctuationCodePoint(before)
        val beforeIsWhitespace = before == end || Characters.isWhitespaceCodePoint(before)
        val afterIsPunctuation = after == end || Characters.isPunctuationCodePoint(after)
        val afterIsWhitespace = after == end || Characters.isWhitespaceCodePoint(after)

        val leftFlanking = !afterIsWhitespace && (!afterIsPunctuation || beforeIsWhitespace || beforeIsPunctuation)
        val rightFlanking = !beforeIsWhitespace && (!beforeIsPunctuation || afterIsWhitespace || afterIsPunctuation)
        val canOpen: Boolean
        val canClose: Boolean
        if (delimiterChar == '_') {
            canOpen = leftFlanking && (!rightFlanking || beforeIsPunctuation)
            canClose = rightFlanking && (!leftFlanking || afterIsPunctuation)
        } else {
            canOpen = leftFlanking && delimiterChar == delimiterProcessor.openingCharacter
            canClose = rightFlanking && delimiterChar == delimiterProcessor.closingCharacter
        }

        return DelimiterData(delimiters, canOpen, canClose)
    }

    private fun processDelimiters(stackBottom: Delimiter?) {
        // Keep track of the bottom of each kind of opener to have a lower bound on search
        val openerBottoms = HashMap<DelimiterSearchKey, Delimiter?>()

        // Some delimiter processors only consume part of a run per call (e.g. 2 characters for StrongEmphasis), so a
        // run can be matched over and over, each time nesting the node just created one level deeper inside a new one.
        // Input like "*".repeat(n) + "x" + "*".repeat(n) therefore nests as deep as the input is long, which would
        // overflow the stack of any recursive consumer of the tree (e.g. a renderer).
        //
        // To limit that, a match is only allowed if the node it creates would be nested at most maxInlineNesting levels
        // deep, which is one more than the deepest of the nodes it wraps (see nestingDepths). Measuring the content
        // this way rather than tracking the delimiters themselves also covers nesting that builds up without any
        // delimiter being reused, e.g. "*a ".repeat(n) + " b*".repeat(n), where each level uses a different pair of
        // runs.
        //
        // Delimiters that can't be matched are left as plain text by the cleanup at the end of this method.

        // find first closer above stackBottom:
        var closer = lastDelimiter
        while (closer != null && closer.previous !== stackBottom) closer = closer.previous
        // move forward, looking for closers, and handling each
        while (closer != null) {
            val delimiterProcessor = delimiterProcessors[closer.delimiterChar]
            if (!closer.canClose() || delimiterProcessor == null) {
                closer = closer.next
                continue
            }

            // Also distinguish by length of run and whether closer can open.
            val searchKey = DelimiterSearchKey(closer.delimiterChar, closer.originalLength() % 3 + (if (closer.canOpen()) 3 else 0))
            val openerBottom = openerBottoms[searchKey]

            val openingDelimiterChar = delimiterProcessor.openingCharacter

            // Found delimiter closer. Now look back for first matching opener.
            var usedDelims = 0
            var openerFound = false
            var matchDepth = 0
            var createdNode: Node? = null
            var opener = closer.previous
            // The depth of the content is monotonically non-decreasing as opener moves further back (the range it would
            // wrap only grows), so instead of rescanning that ever-growing range from scratch for every candidate --
            // which would make a single closer's search quadratic -- extend a running maximum, scanning each
            // newly-exposed segment once.
            var scanBoundary: Node = closer.closer
            var contentDepth = 0
            while (opener != null && opener !== stackBottom && opener !== openerBottom) {
                if (limitInlineNesting) {
                    contentDepth = maxOf(contentDepth, nestingDepthOfSiblings(opener.opener.next, scanBoundary))
                    scanBoundary = opener.opener
                    if (contentDepth >= maxInlineNesting) {
                        // Because the depth only grows as we move further back, no opener can match anymore.
                        break
                    }
                }
                if (opener.canOpen() && opener.delimiterChar == openingDelimiterChar) {
                    usedDelims = delimiterProcessor.process(opener, closer)
                    if (usedDelims > 0) {
                        openerFound = true
                        matchDepth = contentDepth + 1
                        // The node process() just created is conventionally inserted right after the opener's
                        // innermost remaining character (all built-in and extension DelimiterProcessors follow this);
                        // grab it now, before the character removal below unlinks that very character.
                        createdNode = opener.opener.next
                        break
                    }
                }
                opener = opener.previous
            }

            if (!openerFound) {
                // Set lower bound for future searches for openers.
                openerBottoms[searchKey] = closer.previous
                if (!closer.canOpen()) {
                    // We can remove a closer that can't be an opener, once we've seen there's no matching opener:
                    removeDelimiterKeepNode(closer)
                }
                closer = closer.next
                continue
            }
            opener!!

            // Remove number of used delimiters nodes.
            repeat(usedDelims) {
                val delimiter = opener.characters.removeAt(opener.characters.size - 1)
                delimiter.unlink()
            }
            repeat(usedDelims) {
                val delimiter = closer.characters.removeAt(0)
                delimiter.unlink()
            }

            removeDelimitersBetween(opener, closer)

            if (createdNode != null) recordNestingDepth(createdNode, matchDepth)

            // No delimiter characters left to process, so we can remove delimiter and the now empty node.
            if (opener.length() == 0) removeDelimiterAndNodes(opener)

            if (closer.length() == 0) {
                val next = closer.next
                removeDelimiterAndNodes(closer)
                closer = next
            }
        }

        // remove all delimiters
        while (lastDelimiter != null && lastDelimiter !== stackBottom) removeDelimiterKeepNode(lastDelimiter!!)
    }

    private fun recordNestingDepth(node: Node, depth: Int) {
        if (!limitInlineNesting) return
        nestingDepths[node] = depth
        val bracket = lastBracket
        if (bracket != null && depth > bracket.contentNestingDepth) bracket.contentNestingDepth = depth
    }

    // The deepest recorded nesting depth among the siblings starting at first, up to (excluding) end (or to the last
    // sibling if end is null). Only these direct siblings are inspected, not their descendants -- each recorded depth
    // already accounts for its own subtree.
    private fun nestingDepthOfSiblings(first: Node?, end: Node?): Int {
        var depth = 0
        var node = first
        while (node != null && node !== end) {
            val nodeDepth = nestingDepths[node]
            if (nodeDepth != null && nodeDepth > depth) depth = nodeDepth
            node = node.next
        }
        return depth
    }

    private fun removeDelimitersBetween(opener: Delimiter, closer: Delimiter) {
        var delimiter = closer.previous
        while (delimiter != null && delimiter !== opener) {
            val previousDelimiter = delimiter.previous
            removeDelimiterKeepNode(delimiter)
            delimiter = previousDelimiter
        }
    }

    /** Remove the delimiter and the corresponding text node. For used delimiters, e.g. `*` in `*foo*`. */
    private fun removeDelimiterAndNodes(delim: Delimiter) {
        removeDelimiter(delim)
    }

    /** Remove the delimiter but keep the corresponding node as text. For unused delimiters such as `_` in `foo_bar`. */
    private fun removeDelimiterKeepNode(delim: Delimiter) {
        removeDelimiter(delim)
    }

    private fun removeDelimiter(delim: Delimiter) {
        delim.previous?.next = delim.next
        val next = delim.next
        if (next == null) {
            // top of stack
            lastDelimiter = delim.previous
        } else {
            next.previous = delim.previous
        }
    }

    private fun mergeChildTextNodes(node: Node) {
        // No children, no need for merging
        if (node.firstChild == null) return

        // Merge adjacent text nodes among the children of `node` and, iteratively, of all its descendants. An explicit
        // stack is used rather than recursion so that deeply nested inline content (e.g. thousands of nested emphasis)
        // cannot overflow the call stack. Each parent's text runs are disjoint from its descendants', so the order in
        // which parents are processed does not affect the result.
        val parents = ArrayDeque<Node>()
        parents.addLast(node)
        while (parents.isNotEmpty()) mergeTextNodesInclusive(parents.removeLast(), parents)
    }

    private fun mergeTextNodesInclusive(parent: Node, parents: ArrayDeque<Node>) {
        var first: Text? = null
        var last: Text? = null
        var length = 0

        var node = parent.firstChild
        val toNode = parent.lastChild
        while (node != null) {
            if (node is Text) {
                if (first == null) first = node
                length += node.literal.length
                last = node
            } else {
                mergeIfNeeded(first, last, length)
                first = null
                last = null
                length = 0
                // Defer this child's own children to the outer loop instead of recursing.
                if (node.firstChild != null) parents.addLast(node)
            }
            if (node === toNode) break
            node = node.next
        }

        mergeIfNeeded(first, last, length)
    }

    private fun mergeIfNeeded(first: Text?, last: Text?, textLength: Int) {
        if (first != null && last != null && first !== last) {
            val sb = StringBuilder(textLength)
            sb.append(first.literal)
            var sourceSpans: SourceSpans? = null
            if (includeSourceSpans) {
                sourceSpans = SourceSpans()
                sourceSpans.addAll(first.sourceSpans)
            }
            var node = first.next
            val stop = last.next
            while (node !== stop) {
                node!!
                sb.append((node as Text).literal)
                sourceSpans?.addAll(node.sourceSpans)
                val unlink: Node = node
                node = node.next
                unlink.unlink()
            }
            first.literal = sb.toString()
            if (sourceSpans != null) first.sourceSpans = sourceSpans.sourceSpans
        }
    }

    private data class DelimiterSearchKey(val delimiterChar: Char, val caseNumber: Int)

    private class DelimiterData(val characters: MutableList<Text>, val canOpen: Boolean, val canClose: Boolean)

    /** A destination and optional title for a link or image. */
    private class DestinationTitle(val destination: String, val title: String?)

    private class LinkInfoImpl(
        private val marker: Text?,
        private val openingBracket: Text,
        private val textStart: Position,
        private val textEnd: Position,
        private val label: String?,
        private val destination: String?,
        private val title: String?,
        private val afterTextBracket: Position,
    ) : LinkInfo {
        private var text: String? = null

        override fun marker(): Text? = marker
        override fun openingBracket(): Text = openingBracket

        override fun text(scanner: Scanner): String {
            // Inline links don't need the source text unless a custom processor requests it. Copying it eagerly for
            // each nested image would take quadratic time.
            return text ?: scanner.getSource(textStart, textEnd).content.also { text = it }
        }

        override fun label(): String? = label
        override fun destination(): String? = destination
        override fun title(): String? = title
        override fun afterTextBracket(): Position = afterTextBracket
    }

    /** Characters in a set, by code unit: what Java's BitSet did, sized to the largest character it holds. */
    private class CharBits(chars: Iterable<Char>) {
        private val bits: LongArray

        init {
            var max = 0
            for (c in chars) if (c.code > max) max = c.code
            bits = LongArray((max shr 6) + 1)
            for (c in chars) bits[c.code shr 6] = bits[c.code shr 6] or (1L shl (c.code and 63))
        }

        operator fun get(c: Char): Boolean {
            val word = c.code shr 6
            return word < bits.size && bits[word] and (1L shl (c.code and 63)) != 0L
        }
    }

    private companion object {
        fun calculateDelimiterProcessors(delimiterProcessors: List<DelimiterProcessor>): Map<Char, DelimiterProcessor> {
            val map = HashMap<Char, DelimiterProcessor>()
            addDelimiterProcessors(listOf(AsteriskDelimiterProcessor(), UnderscoreDelimiterProcessor()), map)
            addDelimiterProcessors(delimiterProcessors, map)
            return map
        }

        fun addDelimiterProcessors(delimiterProcessors: Iterable<DelimiterProcessor>, map: MutableMap<Char, DelimiterProcessor>) {
            for (delimiterProcessor in delimiterProcessors) {
                val opening = delimiterProcessor.openingCharacter
                val closing = delimiterProcessor.closingCharacter
                if (opening == closing) {
                    val old = map[opening]
                    if (old != null && old.openingCharacter == old.closingCharacter) {
                        val s: StaggeredDelimiterProcessor
                        if (old is StaggeredDelimiterProcessor) {
                            s = old
                        } else {
                            s = StaggeredDelimiterProcessor(opening)
                            s.add(old)
                        }
                        s.add(delimiterProcessor)
                        map[opening] = s
                    } else {
                        addDelimiterProcessorForChar(opening, delimiterProcessor, map)
                    }
                } else {
                    addDelimiterProcessorForChar(opening, delimiterProcessor, map)
                    addDelimiterProcessorForChar(closing, delimiterProcessor, map)
                }
            }
        }

        fun addDelimiterProcessorForChar(delimiterChar: Char, toAdd: DelimiterProcessor, delimiterProcessors: MutableMap<Char, DelimiterProcessor>) {
            val existing = delimiterProcessors.put(delimiterChar, toAdd)
            require(existing == null) { "Delimiter processor conflict with delimiter char '$delimiterChar'" }
        }

        fun calculateLinkMarkers(linkMarkers: Set<Char>): CharBits = CharBits(linkMarkers + '!')

        fun calculateSpecialCharacters(
            linkMarkers: CharBits,
            delimiterCharacters: Set<Char>,
            inlineContentParserFactories: List<InlineContentParserFactory>,
        ): CharBits {
            val chars = LinkedHashSet<Char>()
            for (code in 0 until 65536) if (linkMarkers[code.toChar()]) chars.add(code.toChar())
            chars.addAll(delimiterCharacters)
            for (factory in inlineContentParserFactories) chars.addAll(factory.triggerCharacters)
            chars.add('[')
            chars.add(']')
            chars.add('!')
            chars.add('\n')
            return CharBits(chars)
        }

        fun parseInlineDestinationTitle(scanner: Scanner): DestinationTitle? {
            if (!scanner.next('(')) return null

            scanner.whitespace()
            val dest = parseLinkDestination(scanner) ?: return null

            var title: String? = null
            val whitespace = scanner.whitespace()
            // title needs a whitespace before
            if (whitespace >= 1) {
                title = parseLinkTitle(scanner)
                scanner.whitespace()
            }
            if (!scanner.next(')')) {
                // Don't have a closing `)`, so it's not a destination and title.
                // Note that something like `[foo](` could still be valid later, `(` will just be text.
                return null
            }
            return DestinationTitle(dest, title)
        }

        /** Attempt to parse link destination, returning the string or null if no match. */
        fun parseLinkDestination(scanner: Scanner): String? {
            val delimiter = scanner.peek()
            val start = scanner.position()
            if (!LinkScanner.scanLinkDestination(scanner)) return null

            val dest = if (delimiter == '<') {
                // chop off surrounding <..>:
                val rawDestination = scanner.getSource(start, scanner.position()).content
                rawDestination.substring(1, rawDestination.length - 1)
            } else {
                scanner.getSource(start, scanner.position()).content
            }

            return Escaping.unescapeString(dest)
        }

        /** Attempt to parse link title (sans quotes), returning the string or null if no match. */
        fun parseLinkTitle(scanner: Scanner): String? {
            val start = scanner.position()
            if (!LinkScanner.scanLinkTitle(scanner)) return null

            // chop off ', " or parens
            val rawTitle = scanner.getSource(start, scanner.position()).content
            val title = rawTitle.substring(1, rawTitle.length - 1)
            return Escaping.unescapeString(title)
        }

        /** Attempt to parse a link label, returning the label between the brackets or null. */
        fun parseLinkLabel(scanner: Scanner): String? {
            if (!scanner.next('[')) return null

            val start = scanner.position()
            if (!LinkScanner.scanLinkLabelContent(scanner)) return null
            val end = scanner.position()

            if (!scanner.next(']')) return null

            val content = scanner.getSource(start, end).content
            // spec: A link label can have at most 999 characters inside the square brackets.
            if (content.length > 999) return null

            return content
        }
    }
}
