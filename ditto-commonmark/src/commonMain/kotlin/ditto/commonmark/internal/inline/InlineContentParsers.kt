// Ported line for line from commonmark-java 0.32.0 (BSD 2-Clause, Copyright (c) 2015, Robin Stocker).
// Notices: ditto/commonmark/THIRD-PARTY.txt.

package ditto.commonmark.internal.inline

import ditto.commonmark.internal.util.Escaping
import ditto.commonmark.internal.util.Html5Entities
import ditto.commonmark.node.Code
import ditto.commonmark.node.Emphasis
import ditto.commonmark.node.HardLineBreak
import ditto.commonmark.node.HtmlInline
import ditto.commonmark.node.Image
import ditto.commonmark.node.Link
import ditto.commonmark.node.LinkReferenceDefinition
import ditto.commonmark.node.Node
import ditto.commonmark.node.Nodes
import ditto.commonmark.node.SourceSpans
import ditto.commonmark.node.StrongEmphasis
import ditto.commonmark.node.Text
import ditto.commonmark.parser.InlineParserContext
import ditto.commonmark.parser.beta.InlineContentParser
import ditto.commonmark.parser.beta.InlineContentParserFactory
import ditto.commonmark.parser.beta.InlineParserState
import ditto.commonmark.parser.beta.LinkInfo
import ditto.commonmark.parser.beta.LinkProcessor
import ditto.commonmark.parser.beta.LinkResult
import ditto.commonmark.parser.beta.ParsedInline
import ditto.commonmark.parser.beta.Position
import ditto.commonmark.parser.beta.Scanner
import ditto.commonmark.parser.delimiter.DelimiterProcessor
import ditto.commonmark.parser.delimiter.DelimiterRun
import ditto.commonmark.text.AsciiMatcher
import ditto.commonmark.text.Characters

abstract class EmphasisDelimiterProcessor protected constructor(private val delimiterChar: Char) : DelimiterProcessor {
    override val openingCharacter: Char get() = delimiterChar
    override val closingCharacter: Char get() = delimiterChar
    override val minLength: Int get() = 1

    override fun process(openingRun: DelimiterRun, closingRun: DelimiterRun): Int {
        // "multiple of 3" rule for internal delimiter runs
        if ((openingRun.canClose() || closingRun.canOpen()) &&
            closingRun.originalLength() % 3 != 0 &&
            (openingRun.originalLength() + closingRun.originalLength()) % 3 == 0
        ) {
            return 0
        }

        val usedDelimiters: Int
        val emphasis: Node
        // calculate actual number of delimiters used from this closer
        if (openingRun.length() >= 2 && closingRun.length() >= 2) {
            usedDelimiters = 2
            emphasis = StrongEmphasis("$delimiterChar$delimiterChar")
        } else {
            usedDelimiters = 1
            emphasis = Emphasis(delimiterChar.toString())
        }

        val sourceSpans = SourceSpans.empty()
        sourceSpans.addAllFrom(openingRun.getOpeners(usedDelimiters))

        val opener = openingRun.opener
        for (node in Nodes.between(opener, closingRun.closer)) {
            emphasis.appendChild(node)
            sourceSpans.addAll(node.sourceSpans)
        }

        sourceSpans.addAllFrom(closingRun.getClosers(usedDelimiters))

        emphasis.sourceSpans = sourceSpans.sourceSpans
        opener.insertAfter(emphasis)

        return usedDelimiters
    }
}

class AsteriskDelimiterProcessor : EmphasisDelimiterProcessor('*')

class UnderscoreDelimiterProcessor : EmphasisDelimiterProcessor('_')

/** Attempt to parse an autolink (URL or email in pointy brackets). */
class AutolinkInlineParser : InlineContentParser {
    override fun tryParse(inlineParserState: InlineParserState): ParsedInline? {
        val scanner = inlineParserState.scanner()
        scanner.next()
        val textStart = scanner.position()
        if (scanner.find(ANGLE_BRACKETS) > 0) {
            if (scanner.peek() != '>') return ParsedInline.none()

            val textSource = scanner.getSource(textStart, scanner.position())
            val content = textSource.content
            scanner.next()

            val destination = when {
                URI.matches(content) -> content
                EMAIL.matches(content) -> "mailto:$content"
                else -> null
            }

            if (destination != null) {
                val link = Link(destination, null)
                val text = Text(content)
                text.sourceSpans = textSource.sourceSpans
                link.appendChild(text)
                return ParsedInline.of(link, scanner.position())
            }
        }
        return ParsedInline.none()
    }

    class Factory : InlineContentParserFactory {
        override val triggerCharacters: Set<Char> get() = setOf('<')
        override fun create(): InlineContentParser = AutolinkInlineParser()
    }

    private companion object {
        val ANGLE_BRACKETS = AsciiMatcher.builder().c('<').c('>').build()
        val URI = Regex("^[a-zA-Z][a-zA-Z0-9.+-]{1,31}:[^<>\u0000- ]*$")
        // commonmark-java ends with )*+ (possessive), which Kotlin/Native's Regex gets wrong (tested 12-10: no address
        // matched); plain * matches the same addresses, the labels being split by dots and the match anchored at $.
        val EMAIL = Regex(
            "^[a-zA-Z0-9.!#$%&'*+/=?^_`{|}~-]+@[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?(?:\\.[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?)*$",
        )
    }
}

/** Parse a backslash-escaped special character, adding either the escaped character, a hard line break (if the backslash is followed by a newline), or a literal backslash to the block's children. */
class BackslashInlineParser : InlineContentParser {
    override fun tryParse(inlineParserState: InlineParserState): ParsedInline? {
        val scanner = inlineParserState.scanner()
        // Backslash
        scanner.next()

        val next = scanner.peek()
        return if (next == '\n') {
            scanner.next()
            ParsedInline.of(HardLineBreak(), scanner.position())
        } else if (ESCAPABLE.matches(next.toString())) {
            scanner.next()
            ParsedInline.of(Text(next.toString()), scanner.position())
        } else {
            ParsedInline.of(Text("\\"), scanner.position())
        }
    }

    class Factory : InlineContentParserFactory {
        override val triggerCharacters: Set<Char> get() = setOf('\\')
        override fun create(): InlineContentParser = BackslashInlineParser()
    }

    private companion object {
        val ESCAPABLE = Regex('^' + Escaping.ESCAPABLE)
    }
}

/** Attempt to parse backticks, returning either a backtick code span or a literal sequence of backticks. */
class BackticksInlineParser : InlineContentParser {
    // Keep track of positions of backtick runs to avoid repeated scanning with pathological inputs
    private val backtickPositions = HashMap<Int, Position>()
    private var scannedToEnd = false

    override fun tryParse(inlineParserState: InlineParserState): ParsedInline? {
        val scanner = inlineParserState.scanner()
        val start = scanner.position()
        val openingLength = scanner.matchMultiple('`')
        val afterOpening = scanner.position()

        if (scannedToEnd) {
            val potentialCloser = backtickPositions[openingLength]
            if (potentialCloser == null || potentialCloser <= start) {
                // We have already scanned the whole input before and know there's no matching closer, so no need to
                // scan again; this is plain text.
                return ParsedInline.of(Text(scanner.getSource(start, afterOpening).content), afterOpening)
            }
        }

        while (scanner.find('`') > 0) {
            val beforeClosing = scanner.position()
            val length = scanner.matchMultiple('`')
            // Keep track of last position of backticks run of this length. Once the whole input has been scanned, the
            // map already holds the last positions, so don't overwrite them with earlier ones.
            if (!scannedToEnd) backtickPositions[length] = beforeClosing
            if (length == openingLength) {
                val node = Code()

                var content = scanner.getSource(afterOpening, beforeClosing).content
                content = content.replace('\n', ' ')

                // spec: If the resulting string both begins and ends with a space character, but does not consist
                // entirely of space characters, a single space character is removed from the front and back.
                if (content.length >= 3 && content[0] == ' ' && content[content.length - 1] == ' ' && Characters.hasNonSpace(content)) {
                    content = content.substring(1, content.length - 1)
                }

                node.literal = content
                return ParsedInline.of(node, scanner.position())
            }
        }

        // Once we've scanned through the whole input, we have positions of any potential closing backticks (of any
        // length).
        scannedToEnd = true

        // If we got here, we didn't find a matching closing backtick sequence.
        return ParsedInline.of(Text(scanner.getSource(start, afterOpening).content), afterOpening)
    }

    class Factory : InlineContentParserFactory {
        override val triggerCharacters: Set<Char> get() = setOf('`')
        override fun create(): InlineContentParser = BackticksInlineParser()
    }
}

class CoreLinkProcessor : LinkProcessor {
    override fun process(linkInfo: LinkInfo, scanner: Scanner, context: InlineParserContext): LinkResult? {
        val destination = linkInfo.destination()
        if (destination != null) {
            // Inline link
            return process(linkInfo, scanner, destination, linkInfo.title())
        }

        val label = linkInfo.label()
        val ref = if (!label.isNullOrEmpty()) label else linkInfo.text(scanner)
        val def = context.getDefinition(LinkReferenceDefinition::class, ref)
        if (def != null) {
            // Reference link
            return process(linkInfo, scanner, def.destination, def.title)
        }
        return LinkResult.none()
    }

    private companion object {
        fun process(linkInfo: LinkInfo, scanner: Scanner, destination: String, title: String?): LinkResult {
            if (linkInfo.marker()?.literal == "!") {
                return LinkResult.wrapTextIn(Image(destination, title), scanner.position()).includeMarker()
            }
            return LinkResult.wrapTextIn(Link(destination, title), scanner.position())
        }
    }
}

/** Attempts to parse an HTML entity or numeric character reference. */
class EntityInlineParser : InlineContentParser {
    override fun tryParse(inlineParserState: InlineParserState): ParsedInline? {
        val scanner = inlineParserState.scanner()
        val start = scanner.position()
        // Skip `&`
        scanner.next()

        val c = scanner.peek()
        if (c == '#') {
            // Numeric
            scanner.next()
            if (scanner.next('x') || scanner.next('X')) {
                val digits = scanner.match(hex)
                if (digits in 1..6 && scanner.next(';')) return entity(scanner, start)
            } else {
                val digits = scanner.match(dec)
                if (digits in 1..7 && scanner.next(';')) return entity(scanner, start)
            }
        } else if (entityStart.matches(c)) {
            scanner.match(entityContinue)
            if (scanner.next(';')) return entity(scanner, start)
        }

        return ParsedInline.none()
    }

    private fun entity(scanner: Scanner, start: Position): ParsedInline {
        val text = scanner.getSource(start, scanner.position()).content
        return ParsedInline.of(Text(Html5Entities.entityToString(text)), scanner.position())
    }

    class Factory : InlineContentParserFactory {
        override val triggerCharacters: Set<Char> get() = setOf('&')
        override fun create(): InlineContentParser = EntityInlineParser()
    }

    private companion object {
        val hex = AsciiMatcher.builder().range('0', '9').range('A', 'F').range('a', 'f').build()
        val dec = AsciiMatcher.builder().range('0', '9').build()
        val entityStart = AsciiMatcher.builder().range('A', 'Z').range('a', 'z').build()
        val entityContinue = entityStart.newBuilder().range('0', '9').build()
    }
}

/** Attempt to parse inline HTML. */
class HtmlInlineParser : InlineContentParser {
    // A scan that ran to the end of the input without finding the terminator it was looking for proves that no later
    // scan in the same inline snippet can find it either (inline parsing only moves forward). Remembering that stops
    // each `<` from scanning the rest of the input again, which would be quadratic for input like `<!--` repeated many
    // times. A parser is created for each inline snippet, so these don't need to be reset.
    private var noProcessingInstructionEnd = false
    private var noCommentEnd = false
    private var noCdataEnd = false
    private var noDeclarationEnd = false

    override fun tryParse(inlineParserState: InlineParserState): ParsedInline? {
        val scanner = inlineParserState.scanner()
        val start = scanner.position()
        // Skip over `<`
        scanner.next()

        var c = scanner.peek()
        if (tagNameStart.matches(c)) {
            if (tryOpenTag(scanner)) return htmlInline(start, scanner)
        } else if (c == '/') {
            if (tryClosingTag(scanner)) return htmlInline(start, scanner)
        } else if (c == '?') {
            if (tryProcessingInstruction(scanner)) return htmlInline(start, scanner)
        } else if (c == '!') {
            // comment, declaration or CDATA
            scanner.next()
            c = scanner.peek()
            if (c == '-') {
                if (tryComment(scanner)) return htmlInline(start, scanner)
            } else if (c == '[') {
                if (tryCdata(scanner)) return htmlInline(start, scanner)
            } else if (asciiLetter.matches(c)) {
                if (tryDeclaration(scanner)) return htmlInline(start, scanner)
            }
        }

        return ParsedInline.none()
    }

    private fun tryProcessingInstruction(scanner: Scanner): Boolean {
        // spec: A processing instruction consists of the string <?, a string of characters not including the string
        // ?>, and the string ?>.
        if (noProcessingInstructionEnd) return false
        scanner.next()
        while (scanner.find('?') >= 0) {
            scanner.next()
            if (scanner.next('>')) return true
        }
        noProcessingInstructionEnd = true
        return false
    }

    private fun tryComment(scanner: Scanner): Boolean {
        // spec: An [HTML comment](@) consists of `<!-->`, `<!--->`, or  `<!--`, a string of characters not including
        // the string `-->`, and `-->` (see the [HTML
        // spec](https://html.spec.whatwg.org/multipage/parsing.html#markup-declaration-open-state)).
        if (noCommentEnd) {
            // Both `<!-->` and `<!--->` contain `-->` themselves, so this can't skip a valid short comment either.
            return false
        }

        // Skip first `-`
        scanner.next()
        if (!scanner.next('-')) return false

        if (scanner.next('>') || scanner.next("->")) return true

        while (scanner.find('-') >= 0) {
            if (scanner.next("-->")) return true else scanner.next()
        }

        // The loop above only ends when the scan reached the end of the input.
        noCommentEnd = true
        return false
    }

    private fun tryCdata(scanner: Scanner): Boolean {
        // spec: A CDATA section consists of the string <![CDATA[, a string of characters not including the string ]]>,
        // and the string ]]>.
        if (noCdataEnd) return false

        // Skip `[`
        scanner.next()

        if (scanner.next("CDATA[")) {
            while (scanner.find(']') >= 0) {
                if (scanner.next("]]>")) return true else scanner.next()
            }
            // The loop above only ends when the scan reached the end of the input.
            noCdataEnd = true
        }
        return false
    }

    private fun tryDeclaration(scanner: Scanner): Boolean {
        // spec: A declaration consists of the string <!, an ASCII letter, zero or more characters not including the
        // character >, and the character >.
        if (noDeclarationEnd) return false
        scanner.match(asciiLetter)
        if (scanner.find('>') >= 0) {
            scanner.next()
            return true
        }
        // `find` only returns a negative value when it reached the end of the input.
        noDeclarationEnd = true
        return false
    }

    class Factory : InlineContentParserFactory {
        override val triggerCharacters: Set<Char> get() = setOf('<')
        override fun create(): InlineContentParser = HtmlInlineParser()
    }

    private companion object {
        val asciiLetter = AsciiMatcher.builder().range('A', 'Z').range('a', 'z').build()

        // spec: A tag name consists of an ASCII letter followed by zero or more ASCII letters, digits, or hyphens (-).
        val tagNameStart = asciiLetter
        val tagNameContinue = tagNameStart.newBuilder().range('0', '9').c('-').build()

        // spec: An attribute name consists of an ASCII letter, _, or :, followed by zero or more ASCII letters, digits,
        // _, ., :, or -. (Note: This is the XML specification restricted to ASCII. HTML5 is laxer.)
        val attributeStart = asciiLetter.newBuilder().c('_').c(':').build()
        val attributeContinue = attributeStart.newBuilder().range('0', '9').c('.').c('-').build()

        // spec: An unquoted attribute value is a nonempty string of characters not including whitespace, ", ', =, <, >,
        // or `.
        val attributeValueEnd = AsciiMatcher.builder()
            .c(' ').c('\t').c('\n').c('\u000B').c('\u000C').c('\r').c('"').c('\'').c('=').c('<').c('>').c('`')
            .build()

        fun htmlInline(start: Position, scanner: Scanner): ParsedInline {
            val text = scanner.getSource(start, scanner.position()).content
            val node = HtmlInline()
            node.literal = text
            return ParsedInline.of(node, scanner.position())
        }

        fun tryOpenTag(scanner: Scanner): Boolean {
            // spec: An open tag consists of a < character, a tag name, zero or more attributes, optional whitespace,
            // an optional / character, and a > character.
            scanner.next()
            scanner.match(tagNameContinue)
            var whitespace = scanner.whitespace() >= 1
            // spec: An attribute consists of whitespace, an attribute name, and an optional attribute value
            // specification.
            while (whitespace && scanner.match(attributeStart) >= 1) {
                scanner.match(attributeContinue)
                // spec: An attribute value specification consists of optional whitespace, a = character, optional
                // whitespace, and an attribute value.
                whitespace = scanner.whitespace() >= 1
                if (scanner.next('=')) {
                    scanner.whitespace()
                    val valueStart = scanner.peek()
                    if (valueStart == '\'') {
                        scanner.next()
                        if (scanner.find('\'') < 0) return false
                        scanner.next()
                    } else if (valueStart == '"') {
                        scanner.next()
                        if (scanner.find('"') < 0) return false
                        scanner.next()
                    } else {
                        if (scanner.find(attributeValueEnd) <= 0) return false
                    }
                    // Whitespace is required between attributes
                    whitespace = scanner.whitespace() >= 1
                }
            }

            scanner.next('/')
            return scanner.next('>')
        }

        fun tryClosingTag(scanner: Scanner): Boolean {
            // spec: A closing tag consists of the string </, a tag name, optional whitespace, and the character >.
            scanner.next()
            if (scanner.match(tagNameStart) >= 1) {
                scanner.match(tagNameContinue)
                scanner.whitespace()
                return scanner.next('>')
            }
            return false
        }
    }
}
