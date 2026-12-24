package ditto.ide.textmate

import ditto.ide.code.DefaultKeys
import ditto.ide.code.HighlightKey
import ditto.ide.code.Lexer
import ditto.ide.code.LineTokens
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized

/**
 * A language with no lexer of its own read through its TextMate grammar and coloured by kinds of text, as JetBrains
 * IDEs colour a language they know only through a TextMate bundle (IntelliJ IDEA 2025.3's `TextMateHighlighter`): each
 * token takes every rule of [RULES] its scopes match, the least specific beneath, layered as JetBrains layers them, so
 * a JetBrains scheme colours it as the IDE would. Scopes inside an embedded language are read from where it begins.
 */
class TextMateKeyLexer(private val grammar: Grammar, private val maxLineLength: Int = 20_000) : Lexer {
    private val keys = HashMap<String, Int>()
    private val keysLock = SynchronizedObject()

    override val start: Any = StateStack.NULL

    // The grammar reads one line at a time, whichever thread asks.
    override val rereadsApart: Boolean get() = true

    override fun line(line: String, state: Any, out: LineTokens): Any {
        // A line too long to read, or one that took too long, is left plain and keeps the state before it, as VS Code does.
        if (line.length >= maxLineLength) return state
        val read = grammar.tokenizeLineScopes(line, state as StateStack, TextMateLexer.TIME_LIMIT)
        if (read.stoppedEarly) return state
        val tokens = read.tokens
        for ((index, token) in tokens.withIndex()) {
            val end = if (index + 1 < tokens.size) tokens[index + 1].first else line.length
            val scopes = token.second?.scopeNames().orEmpty()
            val key = synchronized(keysLock) { keys.getOrPut(scopes.joinToString(" ")) { keyFor(trimEmbedded(scopes))?.id ?: -1 } }
            if (key >= 0) out.add(token.first, end, key)
        }
        return read.state
    }

    companion object {
        /** IntelliJ IDEA's TextMate rules (`TextMateDefaultColorsProvider`): selector → the kind of text it is. */
        val RULES: List<Pair<String, HighlightKey>> = listOf(
            "markup.bold" to HighlightKey.of("markup.bold"),
            "markup.italic" to HighlightKey.of("markup.italic"),
            "markup.underline" to HighlightKey.of("markup.underline"),
            "markup.heading" to HighlightKey.of("markup.heading"),
            "markup.changed" to HighlightKey.of("DIFF_MODIFIED"),
            "markup.inserted" to HighlightKey.of("DIFF_INSERTED"),
            "markup.deleted" to HighlightKey.of("DIFF_DELETED"),
            "comment" to DefaultKeys.LINE_COMMENT,
            "comment.line" to DefaultKeys.LINE_COMMENT,
            "comment.block" to DefaultKeys.BLOCK_COMMENT,
            "comment.documentation" to DefaultKeys.DOC_COMMENT,
            "constant" to DefaultKeys.CONSTANT,
            "constant.number" to DefaultKeys.NUMBER,
            "constant.numeric" to DefaultKeys.NUMBER,
            "constant.character.escape" to DefaultKeys.VALID_STRING_ESCAPE,
            "constant.character.entity" to DefaultKeys.MARKUP_ENTITY,
            "invalid" to DefaultKeys.BAD_CHARACTER,
            "invalid.deprecated" to HighlightKey.of("DEPRECATED_ATTRIBUTES"),
            "keyword" to DefaultKeys.KEYWORD,
            "keyword.operator" to DefaultKeys.OPERATION_SIGN,
            "storage" to DefaultKeys.KEYWORD,
            "storage.type" to DefaultKeys.KEYWORD,
            "string" to DefaultKeys.STRING,
            "variable" to DefaultKeys.LOCAL_VARIABLE,
            "variable.parameter" to DefaultKeys.PARAMETER,
            "entity" to DefaultKeys.IDENTIFIER,
            "entity.name" to DefaultKeys.CLASS_NAME,
            "entity.name.class" to DefaultKeys.CLASS_NAME,
            "entity.name.function" to DefaultKeys.FUNCTION_DECLARATION,
            "entity.other.attribute-name" to DefaultKeys.MARKUP_ATTRIBUTE,
            "punctuation" to DefaultKeys.DOT,
            "punctuation.definition.tag" to DefaultKeys.MARKUP_TAG,
            "support.function" to DefaultKeys.FUNCTION_CALL,
            "support.type" to DefaultKeys.PREDEFINED_SYMBOL,
            "meta.tag" to DefaultKeys.METADATA,
            "text source" to DefaultKeys.TEMPLATE_LANGUAGE_COLOR,
        )

        /** The scopes from the innermost embedded language's start, as IntelliJ reads an embedded language's tokens. */
        fun trimEmbedded(scopes: List<String>): List<String> {
            val at = scopes.indexOfLast { ".embedded." in it }
            return if (at < 0) scopes else scopes.subList(at + 1, scopes.size)
        }

        /**
         * The kind of text [scopes] (outermost first) is: every rule matching them, least specific beneath, layered. A
         * rule matches where each of its selector's names prefixes a scope, in order; one matching a deeper scope, then a
         * longer name, is more specific.
         */
        fun keyFor(scopes: List<String>): HighlightKey? {
            val matches = RULES.mapNotNull { (selector, key) -> weight(selector, scopes)?.let { Triple(it, selector, key) } }
            if (matches.isEmpty()) return null
            val ordered = matches.sortedWith(compareBy<Triple<Pair<Int, Int>, String, HighlightKey>>({ it.first.first }, { it.first.second })).map { it.third }
            return if (ordered.size == 1) ordered.single() else HighlightKey.layered(*ordered.toTypedArray())
        }

        /** How deep, and how long, [selector]'s last name matches in [scopes]; null where it does not match. */
        private fun weight(selector: String, scopes: List<String>): Pair<Int, Int>? {
            val names = selector.split(' ')
            var at = scopes.size - 1
            var depth = -1
            var length = 0
            for (k in names.indices.reversed()) {
                val name = names[k]
                while (at >= 0 && !matchesScope(scopes[at], name)) at--
                if (at < 0) return null
                if (k == names.lastIndex) {
                    depth = at
                    length = name.length
                }
                at--
            }
            return depth to length
        }
    }
}
