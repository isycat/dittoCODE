package ditto.ide.yaml

import kotlin.concurrent.Volatile

/**
 * YAML's anchors (`&name`) and the aliases that name them (`*name`), as IntelliJ IDEA's YAML plugin resolves them
 * (YAMLAnchorReference): an alias names the last anchor of that name before it, in its own document. Read from IntelliJ's
 * YAML tokens ([YamlTokens]).
 */
object YamlAnchors {
    /** One anchor: its [name], and where the name (after its `&`) starts and ends in the text. */
    class Anchor(val name: String, val start: Int, val end: Int)

    /**
     * Whether an alias may stand at [column] of [line]: a `*` before it with no space, comma or bracket between. Told from
     * the line alone, so a place that is on none costs nothing in a huge text, whose every token the others here read.
     */
    fun mayBeAt(line: String, column: Int): Boolean {
        var i = minOf(column, line.length) - 1
        while (i >= 0 && !line[i].isWhitespace() && line[i] !in ",[]{}") if (line[i--] == '*') return true
        return false
    }

    /** Where the alias at [offset] in [text] points: the anchor it names; null where the offset is on no alias or none is found. */
    fun definitionAt(text: CharSequence, offset: Int): Anchor? {
        val tokens = tokens(text, lineEnd(text, offset))
        val alias = aliasAt(tokens, offset) ?: return null
        val name = text.substring(tokens.start(alias), tokens.end(alias))
        return anchorsBefore(text, tokens, tokens.start(alias)).lastOrNull { it.name == name }
    }

    /** The alias's name at [offset], from its start to its end; null where the offset is on no alias. */
    fun aliasRange(text: CharSequence, offset: Int): IntRange? {
        val tokens = tokens(text, lineEnd(text, offset))
        val alias = aliasAt(tokens, offset) ?: return null
        return tokens.start(alias) until tokens.end(alias)
    }

    /**
     * What completes an alias being typed at [offset], after its `*`: the anchors before it in its document, the last one
     * of each name, the nearest first; with where the name typed so far starts. Null where the caret is in no alias: a
     * `*` in a comment, a quoted string or plain text (`a: 2 * 3`) begins none.
     */
    fun offers(text: CharSequence, offset: Int): Pair<Int, List<String>>? {
        var start = offset
        while (start > 0 && isNamePart(text[start - 1])) start--
        if (start == 0 || text[start - 1] != '*') return null
        val tokens = tokens(text, lineEnd(text, offset))
        val star = tokens.at(start - 1)
        // A `*` alone is read as text until a name follows it: then it starts where the text does and holds only the `*`.
        val alone = star >= 0 && tokens.type(star) === YamlTokenTypes.TEXT && tokens.start(star) == start - 1 &&
            text.subSequence(start, tokens.end(star)).isBlank()
        if (star < 0 || tokens.type(star) !== YamlTokenTypes.STAR && !alone) return null
        val names = anchorsBefore(text, tokens, start - 1).asReversed().map { it.name }.distinct()
        return start to names
    }

    /** The text last read and its tokens: completion and Ctrl+hover ask again and again of one text (bounded so huge files are never pinned). */
    private class Read(val text: CharSequence, val tokens: YamlTokens)

    internal const val MAX_CACHED_CHARS = 1 shl 18

    @Volatile
    private var last: Read? = null

    private fun lineEnd(text: CharSequence, offset: Int): Int {
        var i = offset.coerceIn(0, text.length)
        while (i < text.length && text[i] != '\n') i++
        return i
    }

    private fun tokens(text: CharSequence, upTo: Int = text.length): YamlTokens {
        val needed = upTo.coerceIn(0, text.length)
        last?.takeIf { it.text === text && it.tokens.length >= needed }?.let { return it.tokens }
        if (text.length <= MAX_CACHED_CHARS) {
            val built = YamlTokens(text)
            last = Read(text, built)
            return built
        }
        // Large file: lex only through the queried line instead of scanning megabytes past it.
        last = null
        return YamlTokens(text, length = needed)
    }

    /** The alias token whose name [offset] is on or just after; null where none is. */
    private fun aliasAt(tokens: YamlTokens, offset: Int): Int? {
        val at = tokens.at(offset)
        for (token in listOf(at, at - 1)) {
            if (token >= 0 && tokens.type(token) === YamlTokenTypes.ALIAS && offset in tokens.start(token)..tokens.end(token)) return token
        }
        return null
    }

    /** The anchors that start before [before], in the document that holds it. */
    private fun anchorsBefore(text: CharSequence, tokens: YamlTokens, before: Int): List<Anchor> {
        val found = ArrayList<Anchor>()
        for (token in 0 until tokens.count) {
            val start = tokens.start(token)
            if (start >= before) break
            when (tokens.type(token)) {
                // A new document: what came before it is not seen.
                YamlTokenTypes.DOCUMENT_MARKER -> found.clear()
                YamlTokenTypes.ANCHOR -> found += Anchor(text.substring(start, tokens.end(token)), start, tokens.end(token))
            }
        }
        return found
    }

    /** Whether [c] can be part of an anchor's name. */
    fun isNamePart(c: Char): Boolean = !c.isWhitespace() && c !in ",[]{}*&"
}
