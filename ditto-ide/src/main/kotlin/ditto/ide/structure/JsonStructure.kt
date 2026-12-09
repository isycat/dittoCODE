package ditto.ide.structure

import ditto.ide.code.languages.JsonScanner
import ditto.ide.code.languages.JsonToken

/**
 * JSON's structure (JSON with comments too) as VS Code's JSON language service gives its document symbols: each
 * property by its key, with its value's kind, nested; an array's objects and arrays by their index. A scalar's value
 * shows after its key, as its detail. Read past what does not parse, so an edit half made keeps the rest.
 */
object JsonStructure : StructureProvider {
    private const val DETAIL = 40

    override fun structure(text: CharSequence, name: String): List<StructureNode> {
        // None where its tree would not fit the memory checks may take (CheckMemory), as the checks are skipped there.
        if (!ditto.ide.code.CheckMemory.fits(text.length, ditto.ide.code.CheckMemory.JSON)) return emptyList()
        val reader = Reader(text.toString())
        reader.next()
        return reader.value()?.children.orEmpty()
    }

    private class Value(val kind: StructureKind, val start: Int, val end: Int, val children: List<StructureNode>, val detail: String)

    private class Reader(val text: String) {
        val scanner = JsonScanner(text)
        var token = JsonToken.EOF

        fun next() {
            do token = scanner.scan() while (token == JsonToken.TRIVIA || token == JsonToken.LINE_BREAK || token == JsonToken.LINE_COMMENT || token == JsonToken.BLOCK_COMMENT)
        }

        val start get() = scanner.tokenOffset
        val end get() = scanner.tokenOffset + scanner.tokenLength

        fun value(): Value? {
            val from = start
            return when (token) {
                JsonToken.OPEN_BRACE -> container(from, close = JsonToken.CLOSE_BRACE, kind = StructureKind.OBJECT) { members ->
                    if (token != JsonToken.STRING) return@container false
                    val key = unquoted(text.substring(start, end))
                    val keyStart = start
                    val keyEnd = end
                    next()
                    if (token != JsonToken.COLON) {
                        members += StructureNode(key, StructureKind.KEY, keyStart, keyEnd, keyStart, keyEnd)
                        return@container true
                    }
                    next()
                    val value = value()
                    members += if (value == null) {
                        // A value that does not read (`tru`): the key's node holds it, so its problem marks the key.
                        val bad = token != JsonToken.COMMA && token != JsonToken.CLOSE_BRACE && token != JsonToken.CLOSE_BRACKET && token != JsonToken.EOF
                        StructureNode(key, StructureKind.KEY, keyStart, if (bad) end.also { next() } else keyEnd, keyStart, keyEnd)
                    } else StructureNode(key, value.kind, keyStart, value.end, keyStart, keyEnd, value.detail, value.children)
                    true
                }
                JsonToken.OPEN_BRACKET -> {
                    var index = 0
                    container(from, close = JsonToken.CLOSE_BRACKET, kind = StructureKind.ARRAY) { items ->
                        val value = value() ?: return@container false
                        if (value.kind == StructureKind.OBJECT || value.kind == StructureKind.ARRAY) {
                            items += StructureNode(index.toString(), value.kind, value.start, value.end, value.start, value.start + 1, value.detail, value.children)
                        }
                        index++
                        true
                    }
                }
                JsonToken.STRING -> scalar(StructureKind.STRING)
                JsonToken.NUMBER -> scalar(StructureKind.NUMBER)
                JsonToken.TRUE, JsonToken.FALSE -> scalar(StructureKind.BOOLEAN)
                JsonToken.NULL -> scalar(StructureKind.NULL)
                else -> null
            }
        }

        fun scalar(kind: StructureKind): Value {
            val shown = text.substring(start, end).let { if (it.length > DETAIL) it.take(DETAIL - 1) + "…" else it }
            return Value(kind, start, end, emptyList(), shown).also { next() }
        }

        /** An object or array from [from]: its members read by [member] (false where none starts), separated by commas. */
        inline fun container(from: Int, close: JsonToken, kind: StructureKind, member: (MutableList<StructureNode>) -> Boolean): Value {
            val children = ArrayList<StructureNode>()
            next()
            while (token != close && token != JsonToken.EOF) {
                if (token == JsonToken.COMMA) { next(); continue }
                val before = start
                if (!member(children) && start == before) {
                    // Not a member: what follows is read on, as an edit half made leaves the rest.
                    if (token == JsonToken.CLOSE_BRACE || token == JsonToken.CLOSE_BRACKET) break
                    next()
                }
            }
            val to = if (token == close) end.also { next() } else start
            return Value(kind, from, to, children, "")
        }

        fun unquoted(token: String): String =
            runCatching { kotlinx.serialization.json.Json.decodeFromString(kotlinx.serialization.json.JsonPrimitive.serializer(), token).content }.getOrNull()
                ?: token.removePrefix("\"").removeSuffix("\"")
    }
}
