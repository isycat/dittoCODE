package ditto.ide.markdown.intellij

import ditto.ide.code.DefaultKeys
import ditto.ide.code.HighlightKey
import org.intellij.markdown.IElementType
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.MarkdownTokenTypes
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.flavours.gfm.GFMElementTypes
import org.intellij.markdown.flavours.gfm.GFMTokenTypes
import org.intellij.markdown.lexer.MarkdownLexer
import org.intellij.markdown.parser.MarkdownParser

/**
 * Markdown coloured as IntelliJ IDEA 2025.3's Markdown plugin colours it under a JetBrains scheme, reproduced from its
 * code (intellij-community, Apache 2.0): the parser (intellij-markdown 0.7.2 with the plugin's flavour), the
 * highlighting lexer (block leaves, inline-holding leaves re-lexed by the inline lexer, `'` merged into text),
 * `MarkdownSyntaxHighlighter`'s token-to-key map, and `MarkdownHighlightingAnnotator`'s annotations over the PSI tree.
 */
internal object IntelliJMarkdown {
    val flavour = IntelliJFlavour()

    /** A run of text and the key painted on it: the lexer's key and the annotations over it, stacked. */
    class Span(val start: Int, val end: Int, val key: HighlightKey)

    /** The lexer layer's key where the lexer gives no attributes. */
    val NONE: HighlightKey = HighlightKey.of("MARKDOWN_NO_ATTRIBUTES")

    /** Layer lists already turned into keys, by their key ids. */
    private val stacks = java.util.concurrent.ConcurrentHashMap<List<Int>, HighlightKey>()

    /**
     * The text's spans. Parses the block tree once; the lexer tokens tile the text; annotations nest (parents before
     * children), so a sweep over their ends gives each run's layers.
     */
    fun spans(text: String): List<Span> = read(text).spans

    /** A top-level block's range, and whether the block can continue past a blank line into what follows. */
    class Block(val start: Int, val end: Int, val open: Boolean)

    /** The spans and the top-level blocks of [text]. */
    class Reading(val spans: List<Span>, val blocks: List<Block>)

    /** Parses [text]: its spans ([spans]) and its top-level blocks. */
    fun read(text: String): Reading {
        val parser = MarkdownParser(flavour)
        val tree = parser.parse(MarkdownElementTypes.MARKDOWN_FILE, text, parseInlines = false)
        val blocks = tree.children.filter { it.type != MarkdownTokenTypes.EOL && it.endOffset > it.startOffset }.map { node ->
            val open = node.type == MarkdownElementTypes.UNORDERED_LIST || node.type == MarkdownElementTypes.ORDERED_LIST ||
                node.type == MarkdownElementTypes.HTML_BLOCK || node.type == IntelliJTypes.DEFINITION_LIST ||
                node.type == MarkdownElementTypes.CODE_FENCE && node.children.none { it.type == MarkdownTokenTypes.CODE_FENCE_END }
            Block(node.startOffset, node.endOffset, open)
        }
        val tokens = lex(text, tree)
        val starts = IntArrayList()
        val ends = IntArrayList()
        val keys = ArrayList<HighlightKey>()
        annotate(text, tree, parser) { from, to, key ->
            starts += from
            ends += to
            keys += key
        }
        // Annotation events: starts in creation order, ends by position.
        val count = keys.size
        val byEnd = (0 until count).sortedBy { ends[it] }
        val active = ArrayList<Int>()
        val out = ArrayList<Span>()
        var nextStart = 0
        var nextEnd = 0
        var token = 0
        var at = 0
        val creationOrder = (0 until count).sortedWith(compareBy<Int> { starts[it] }.thenBy { it })
        while (at < text.length) {
            while (nextEnd < count && ends[byEnd[nextEnd]] <= at) active.remove(byEnd[nextEnd++])
            while (nextStart < count && starts[creationOrder[nextStart]] <= at) {
                val index = creationOrder[nextStart++]
                if (ends[index] > at) {
                    // Keep creation order: parents were created before their children.
                    var position = active.size
                    while (position > 0 && active[position - 1] > index) position--
                    active.add(position, index)
                }
            }
            while (token < tokens.size && tokens[token].end <= at) token++
            val lexerKey = tokens.getOrNull(token)?.takeIf { it.start <= at }?.let { KEYS[it.type] } ?: NONE
            // The run lasts until the next token edge or annotation edge.
            var to = text.length
            tokens.getOrNull(token)?.let { to = minOf(to, if (it.start > at) it.start else it.end) }
            if (nextStart < count) to = minOf(to, starts[creationOrder[nextStart]])
            for (index in active) to = minOf(to, ends[index])
            if (to <= at) to = at + 1
            val key = if (active.isEmpty()) lexerKey else {
                val ids = ArrayList<Int>(active.size + 1)
                ids += lexerKey.id
                for (index in active) ids += keys[index].id
                stacks.getOrPut(ids) { HighlightKey.stacked(lexerKey, *Array(active.size) { keys[active[it]] }) }
            }
            if (key !== NONE) {
                val last = out.lastOrNull()
                if (last != null && last.end == at && last.key === key) out[out.lastIndex] = Span(last.start, to, key) else out += Span(at, to, key)
            }
            at = to
        }
        return Reading(out, blocks)
    }

    /** A growable list of ints. */
    private class IntArrayList {
        private var data = IntArray(64)
        var size = 0
            private set

        operator fun plusAssign(value: Int) {
            if (size == data.size) data = data.copyOf(size * 2)
            data[size++] = value
        }

        operator fun get(index: Int): Int = data[index]
    }

    /** A lexer token. */
    class Token(val start: Int, val end: Int, val type: IElementType)

    /** IntelliJ's highlighting lexer: block-level leaves; inline-holding leaves lexed by the inline lexer. */
    fun lex(text: String, tree: ASTNode = MarkdownParser(flavour).parse(MarkdownElementTypes.MARKDOWN_FILE, text, parseInlines = false)): List<Token> {
        val out = ArrayList<Token>()
        val lexer = flavour.createInlinesLexer()
        val raw = ArrayList<Token>()
        fun visit(node: ASTNode) {
            if (node.startOffset == node.endOffset) return
            if (node.children.isNotEmpty()) {
                node.children.forEach(::visit)
                return
            }
            if (node.type in INLINE_HOLDING) inline(lexer, raw, text, node.startOffset, node.endOffset, out) else out += Token(node.startOffset, node.endOffset, node.type)
        }
        visit(tree)
        return out
    }

    /** The inline lexer over [from]..[to], a text token followed by `'` and text merged into one, as IntelliJ merges them. */
    private fun inline(lexer: MarkdownLexer, raw: MutableList<Token>, text: String, from: Int, to: Int, out: MutableList<Token>) {
        lexer.start(text, from, to)
        raw.clear()
        while (lexer.type != null) {
            if (lexer.tokenEnd > lexer.tokenStart) raw += Token(lexer.tokenStart, lexer.tokenEnd, lexer.type!!)
            lexer.advance()
        }
        var i = 0
        while (i < raw.size) {
            val token = raw[i]
            if (token.type == MarkdownTokenTypes.TEXT && raw.getOrNull(i + 1)?.type == MarkdownTokenTypes.SINGLE_QUOTE) {
                var end = raw[i + 1].end
                var next = i + 2
                if (raw.getOrNull(next)?.type == MarkdownTokenTypes.TEXT) {
                    end = raw[next].end
                    next++
                }
                out += Token(token.start, end, MarkdownTokenTypes.TEXT)
                i = next
                continue
            }
            out += token
            i++
        }
    }

    /**
     * `MarkdownHighlightingAnnotator` over the PSI tree: the block tree, with each inline-holding leaf's inline tree,
     * leaves being the lexer's tokens. Each element's key (from the highlighter's map, unless plain text) covers its
     * range; emphasis and backtick marks take their parent's marker key. Parents come before their children.
     */
    private fun annotate(text: String, tree: ASTNode, parser: MarkdownParser, put: (Int, Int, HighlightKey) -> Unit) {
        fun element(type: IElementType, parent: IElementType?, from: Int, to: Int) {
            if (from >= to) return
            val key = when (type) {
                MarkdownTokenTypes.EMPH -> when (parent) {
                    MarkdownElementTypes.EMPH -> ITALIC_MARKER
                    MarkdownElementTypes.STRONG -> BOLD_MARKER
                    else -> null
                }
                MarkdownTokenTypes.BACKTICK -> when (parent) {
                    MarkdownElementTypes.CODE_FENCE -> CODE_FENCE_MARKER
                    MarkdownElementTypes.CODE_SPAN -> CODE_SPAN_MARKER
                    else -> null
                }
                else -> KEYS[type]?.takeIf { it !== TEXT }
            }
            if (key != null) put(from, to, key)
        }
        fun visit(node: ASTNode, parent: IElementType?) {
            val from = node.startOffset
            val to = node.endOffset
            // Table cells are lexed as one token but parsed for inlines in the PSI tree.
            if (node.children.isEmpty() && (node.type in INLINE_HOLDING || node.type == GFMTokenTypes.CELL)) {
                // A lazily parsed element: itself, then its inline tree.
                element(node.type, parent, from, to)
                val inline = parser.parseInline(node.type, text, from, to)
                inline.children.forEach { visitInline(it, node.type, text, ::element) }
                return
            }
            if (node.children.isEmpty()) {
                // Leaves are the lexer's tokens within it.
                element(node.type, parent, from, to)
                return
            }
            // A fence with a language: its content is the injected language's, not annotated.
            element(node.type, parent, from, to)
            val fenced = node.type == MarkdownElementTypes.CODE_FENCE && node.children.any { it.type == MarkdownTokenTypes.FENCE_LANG }
            for (child in node.children) {
                if (fenced && child.type == MarkdownTokenTypes.CODE_FENCE_CONTENT) continue
                visit(child, node.type)
            }
        }
        visit(tree, null)
    }

    private fun visitInline(node: ASTNode, parent: IElementType, text: String, element: (IElementType, IElementType?, Int, Int) -> Unit) {
        element(node.type, parent, node.startOffset, node.endOffset)
        for (child in node.children) visitInline(child, node.type, text, element)
    }

    private val INLINE_HOLDING: Set<IElementType> = setOf(
        MarkdownElementTypes.ATX_1, MarkdownElementTypes.ATX_2, MarkdownElementTypes.ATX_3, MarkdownElementTypes.ATX_4,
        MarkdownElementTypes.ATX_5, MarkdownElementTypes.ATX_6, MarkdownElementTypes.SETEXT_1, MarkdownElementTypes.SETEXT_2,
        MarkdownElementTypes.PARAGRAPH, MarkdownTokenTypes.ATX_CONTENT, MarkdownTokenTypes.SETEXT_CONTENT, MarkdownElementTypes.LINK_TEXT,
    )

    private fun key(name: String, fallback: HighlightKey?) = HighlightKey.of(name, fallback)

    private val HYPERLINK = HighlightKey.of("HYPERLINK_ATTRIBUTES")
    private val DEPRECATED = HighlightKey.of("DEPRECATED_ATTRIBUTES")
    private val INJECTED = HighlightKey.of("INJECTED_LANGUAGE_FRAGMENT")

    val TEXT = key("MARKDOWN_TEXT", DefaultKeys.TEXT)
    val BOLD = key("MARKDOWN_BOLD", null)
    val BOLD_MARKER = key("MARKDOWN_BOLD_MARKER", DefaultKeys.KEYWORD)
    val ITALIC = key("MARKDOWN_ITALIC", null)
    val ITALIC_MARKER = key("MARKDOWN_ITALIC_MARKER", DefaultKeys.KEYWORD)
    val CODE_SPAN = key("MARKDOWN_CODE_SPAN", DefaultKeys.STRING)
    val CODE_SPAN_MARKER = key("MARKDOWN_CODE_SPAN_MARKER", DefaultKeys.KEYWORD)
    val BLOCK_QUOTE = key("MARKDOWN_BLOCK_QUOTE", DefaultKeys.STRING)
    val BLOCK_QUOTE_MARKER = key("MARKDOWN_BLOCK_QUOTE_MARKER", DefaultKeys.KEYWORD)
    val LIST_MARKER = key("MARKDOWN_LIST_MARKER", DefaultKeys.KEYWORD)
    val HEADER_MARKER = key("MARKDOWN_HEADER_MARKER", DefaultKeys.KEYWORD)
    val UNORDERED_LIST = key("MARKDOWN_UNORDERED_LIST", null)
    val ORDERED_LIST = key("MARKDOWN_ORDERED_LIST", null)
    val HTML_BLOCK = key("MARKDOWN_HTML_BLOCK", null)
    val INLINE_HTML = key("MARKDOWN_INLINE_HTML", null)
    val HEADERS = (1..6).map { key("MARKDOWN_HEADER_LEVEL_$it", DefaultKeys.CONSTANT) }
    val HRULE = key("MARKDOWN_HRULE", DefaultKeys.KEYWORD)
    val CODE_BLOCK = key("MARKDOWN_CODE_BLOCK", DefaultKeys.STRING)
    val CODE_FENCE = key("MARKDOWN_CODE_FENCE", DefaultKeys.STRING)
    val CODE_FENCE_MARKER = key("MARKDOWN_CODE_FENCE_MARKER", DefaultKeys.KEYWORD)
    val CODE_FENCE_LANGUAGE = key("MARKDOWN_CODE_FENCE_LANGUAGE", DefaultKeys.CONSTANT)
    val LIST_ITEM = key("MARKDOWN_LIST_ITEM", null)
    val TABLE_SEPARATOR = key("MARKDOWN_TABLE_SEPARATOR", DefaultKeys.KEYWORD)
    val STRIKE_THROUGH = key("MARKDOWN_STRIKE_THROUGH", DEPRECATED)
    val LINK_DEFINITION = key("MARKDOWN_LINK_DEFINITION", null)
    val REFERENCE_LINK = key("MARKDOWN_REFERENCE_LINK", null)
    val IMAGE = key("MARKDOWN_IMAGE", INJECTED)
    val EXPLICIT_LINK = key("MARKDOWN_EXPLICIT_LINK", DefaultKeys.STRING)
    val LINK_TEXT = key("MARKDOWN_LINK_TEXT", HYPERLINK)
    val LINK_DESTINATION = key("MARKDOWN_LINK_DESTINATION", DefaultKeys.STATIC_METHOD)
    val LINK_LABEL = key("MARKDOWN_LINK_LABEL", DefaultKeys.KEYWORD)
    val LINK_TITLE = key("MARKDOWN_LINK_TITLE", DefaultKeys.STRING)
    val AUTO_LINK = key("MARKDOWN_AUTO_LINK", HYPERLINK)
    val COMMENT = key("MARKDOWN_COMMENT", DefaultKeys.LINE_COMMENT)
    val DEFINITION_LIST = key("MARKDOWN_DEFINITION_LIST", UNORDERED_LIST)
    val TERM = key("MARKDOWN_TERM", HEADERS[0])
    val DEFINITION = key("MARKDOWN_DEFINITION", LIST_ITEM)
    val DEFINITION_LIST_MARKER = key("MARKDOWN_DEFINITION_LIST_MARKER", LIST_MARKER)
    val FRONT_MATTER_HEADER_DELIMITER = key("MARKDOWN_FRONT_MATTER_HEADER_DELIMITER", LIST_MARKER)

    /** `MarkdownSyntaxHighlighter.ATTRIBUTES`, by the library's element types. */
    private val KEYS: Map<IElementType, HighlightKey> = HashMap<IElementType, HighlightKey>().apply {
        put(MarkdownTokenTypes.TEXT, TEXT)
        put(MarkdownElementTypes.STRONG, BOLD)
        put(MarkdownElementTypes.EMPH, ITALIC)
        put(GFMElementTypes.STRIKETHROUGH, STRIKE_THROUGH)
        put(MarkdownTokenTypes.HORIZONTAL_RULE, HRULE)
        put(GFMTokenTypes.TABLE_SEPARATOR, TABLE_SEPARATOR)
        put(MarkdownTokenTypes.BLOCK_QUOTE, BLOCK_QUOTE_MARKER)
        put(MarkdownTokenTypes.LIST_BULLET, LIST_MARKER)
        put(MarkdownTokenTypes.LIST_NUMBER, LIST_MARKER)
        put(MarkdownTokenTypes.ATX_HEADER, HEADER_MARKER)
        put(MarkdownTokenTypes.SETEXT_1, HEADER_MARKER)
        put(MarkdownTokenTypes.SETEXT_2, HEADER_MARKER)
        put(MarkdownElementTypes.ATX_1, HEADERS[0])
        put(MarkdownElementTypes.SETEXT_1, HEADERS[0])
        put(MarkdownElementTypes.ATX_2, HEADERS[1])
        put(MarkdownElementTypes.SETEXT_2, HEADERS[1])
        put(MarkdownElementTypes.ATX_3, HEADERS[2])
        put(MarkdownElementTypes.ATX_4, HEADERS[3])
        put(MarkdownElementTypes.ATX_5, HEADERS[4])
        put(MarkdownElementTypes.ATX_6, HEADERS[5])
        put(MarkdownElementTypes.INLINE_LINK, EXPLICIT_LINK)
        put(MarkdownElementTypes.FULL_REFERENCE_LINK, REFERENCE_LINK)
        put(MarkdownElementTypes.SHORT_REFERENCE_LINK, REFERENCE_LINK)
        put(MarkdownElementTypes.IMAGE, IMAGE)
        put(MarkdownTokenTypes.AUTOLINK, AUTO_LINK)
        put(GFMTokenTypes.GFM_AUTOLINK, AUTO_LINK)
        put(MarkdownTokenTypes.EMAIL_AUTOLINK, AUTO_LINK)
        put(MarkdownElementTypes.LINK_DEFINITION, LINK_DEFINITION)
        put(MarkdownElementTypes.LINK_TEXT, LINK_TEXT)
        put(MarkdownElementTypes.LINK_LABEL, LINK_LABEL)
        put(MarkdownElementTypes.LINK_DESTINATION, LINK_DESTINATION)
        put(MarkdownElementTypes.LINK_TITLE, LINK_TITLE)
        put(IntelliJTypes.COMMENT, COMMENT)
        put(MarkdownElementTypes.BLOCK_QUOTE, BLOCK_QUOTE)
        put(MarkdownElementTypes.UNORDERED_LIST, UNORDERED_LIST)
        put(MarkdownElementTypes.ORDERED_LIST, ORDERED_LIST)
        put(MarkdownElementTypes.LIST_ITEM, LIST_ITEM)
        put(MarkdownTokenTypes.BACKTICK, TEXT)
        put(MarkdownElementTypes.CODE_SPAN, CODE_SPAN)
        put(MarkdownTokenTypes.CODE_LINE, CODE_BLOCK)
        put(MarkdownTokenTypes.CODE_FENCE_CONTENT, CODE_FENCE)
        put(MarkdownTokenTypes.CODE_FENCE_START, CODE_FENCE_MARKER)
        put(MarkdownTokenTypes.CODE_FENCE_END, CODE_FENCE_MARKER)
        put(MarkdownTokenTypes.FENCE_LANG, CODE_FENCE_LANGUAGE)
        put(MarkdownElementTypes.HTML_BLOCK, HTML_BLOCK)
        put(MarkdownTokenTypes.HTML_TAG, INLINE_HTML)
        put(IntelliJTypes.DEFINITION_LIST, DEFINITION_LIST)
        put(IntelliJTypes.DEFINITION_MARKER, DEFINITION_LIST_MARKER)
        put(IntelliJTypes.DEFINITION, DEFINITION)
        put(IntelliJTypes.TERM, TERM)
        put(IntelliJTypes.FRONT_MATTER_HEADER_DELIMITER, FRONT_MATTER_HEADER_DELIMITER)
    }
}
