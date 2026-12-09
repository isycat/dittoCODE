package ditto.ide.yaml

/**
 * YAML's anchors (`&name`) and the aliases that name them (`*name`), as IntelliJ IDEA's YAML plugin resolves them
 * (YAMLAnchorReference): an alias names the last anchor of that name before it, in its own document. Read from IntelliJ's
 * YAML tokens ([YamlTokens]).
 */
object YamlAnchors {
    /** One anchor: its [name], and where the name (after its `&`) starts and ends in the text. */
    class Anchor(val name: String, val start: Int, val end: Int)

    /** Where the alias at [offset] in [text] points: the anchor it names; null where the offset is on no alias or none is found. */
    fun definitionAt(text: CharSequence, offset: Int): Anchor? {
        val tokens = YamlTokens(text)
        val alias = aliasAt(tokens, offset) ?: return null
        val name = text.substring(tokens.start(alias), tokens.end(alias))
        return anchorsBefore(text, tokens, tokens.start(alias)).lastOrNull { it.name == name }
    }

    /** The alias's name at [offset], from its start to its end; null where the offset is on no alias. */
    fun aliasRange(text: CharSequence, offset: Int): IntRange? {
        val tokens = YamlTokens(text)
        val alias = aliasAt(tokens, offset) ?: return null
        return tokens.start(alias) until tokens.end(alias)
    }

    /**
     * What completes an alias being typed at [offset], after its `*`: the anchors before it in its document, the last one
     * of each name, the nearest first; with where the name typed so far starts. Null where the caret is in no alias.
     */
    fun offers(text: CharSequence, offset: Int): Pair<Int, List<String>>? {
        var start = offset
        while (start > 0 && isNamePart(text[start - 1])) start--
        if (start == 0 || text[start - 1] != '*') return null
        // The `*` begins an alias only where it stands where a value can: after a space, a bracket, a comma or a line's start.
        if (start >= 2 && !text[start - 2].isWhitespace() && text[start - 2] !in "[{,:-") return null
        val tokens = YamlTokens(text)
        val names = anchorsBefore(text, tokens, start - 1).asReversed().map { it.name }.distinct()
        return start to names
    }

    /** The alias token whose name [offset] is on or just after; null where none is. */
    private fun aliasAt(tokens: YamlTokens, offset: Int): Int? {
        for (token in 0 until tokens.count) {
            if (tokens.start(token) > offset) break
            if (tokens.type(token) === YamlTokenTypes.ALIAS && offset in tokens.start(token)..tokens.end(token)) return token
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
