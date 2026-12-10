package ditto.ide.textmate

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

/**
 * A TextMate grammar or theme as its file holds it: maps of names to values, lists, strings, numbers and booleans, read
 * from JSON (`.tmLanguage.json`, `.json`) or from an Apple property list (`.tmLanguage`, `.plist`, `.tmTheme`), as
 * VS Code reads either. Comments and trailing commas in JSON are allowed, as VS Code's own JSON reader allows them.
 */
object RawData {
    @Suppress("UNCHECKED_CAST")
    fun parse(text: String, fileName: String): Map<String, Any?> {
        val trimmed = text.trimStart('﻿', ' ', '\t', '\r', '\n')
        return if (fileName.endsWith(".json", ignoreCase = true) || trimmed.startsWith("{")) json(text) as Map<String, Any?> else plist(text) as Map<String, Any?>
    }

    private val reader = Json { isLenient = true; allowTrailingComma = true; allowComments = true }

    /** JSON with comments and trailing commas, as VS Code's settings and themes are written. */
    fun json(text: String): Any? = convert(reader.parseToJsonElement(text.trimStart('﻿')))

    private fun convert(element: JsonElement): Any? = when (element) {
        is JsonNull -> null
        is JsonObject -> LinkedHashMap<String, Any?>().also { map -> for ((key, value) in element) map[key] = convert(value) }
        is JsonArray -> element.map(::convert)
        is JsonPrimitive -> when {
            element.isString -> element.content
            element.booleanOrNull != null -> element.booleanOrNull
            else -> element.doubleOrNull ?: element.content
        }
    }

    /** An Apple property list: its root's first value. */
    fun plist(text: String): Any? {
        val root = PlistXml(text).document() ?: return null
        return root.children.firstOrNull()?.let(::value)
    }

    private fun value(element: PlistXml.Element): Any? = when (element.name) {
        "dict" -> {
            val map = LinkedHashMap<String, Any?>()
            val items = element.children
            var i = 0
            while (i + 1 < items.size) {
                map[items[i].text] = value(items[i + 1])
                i += 2
            }
            map
        }
        "array" -> element.children.map(::value)
        "string" -> element.text
        "integer" -> element.text.trim().toInt().toDouble()
        "real" -> element.text.trim().toDouble()
        "true" -> true
        "false" -> false
        "date", "data" -> element.text
        else -> null
    }
}

/**
 * The XML a property list is written in, read as a DOM reader reads it with no DTD: elements, their text (entities and
 * character references resolved, CDATA kept as written), the prolog, doctype, comments and processing instructions
 * passed over. Attributes are read past, as no value of a property list is held in one.
 */
private class PlistXml(private val text: String) {
    class Element(val name: String, val children: List<Element>, val text: String)

    private var at = 0

    /** The document's root element; null where it has none. */
    fun document(): Element? {
        skipMisc()
        return if (at < text.length && text[at] == '<') element() else null
    }

    private fun skipMisc() {
        while (true) {
            while (at < text.length && text[at].isWhitespace() || at < text.length && text[at] == '\uFEFF') at++
            when {
                text.startsWith("<?", at) -> at = end("?>")
                text.startsWith("<!--", at) -> at = end("-->")
                text.startsWith("<!DOCTYPE", at) -> at = doctypeEnd()
                else -> return
            }
        }
    }

    private fun end(close: String): Int {
        val found = text.indexOf(close, at)
        require(found >= 0) { "XML ends inside a construct that needs $close" }
        return found + close.length
    }

    /** Past a doctype, its internal subset in brackets among it. */
    private fun doctypeEnd(): Int {
        var i = at
        var depth = 0
        while (i < text.length) {
            when (text[i]) {
                '[' -> depth++
                ']' -> depth--
                '>' -> if (depth == 0) return i + 1
            }
            i++
        }
        throw IllegalArgumentException("XML ends inside its doctype")
    }

    private fun element(): Element {
        at++ // <
        val nameStart = at
        while (at < text.length && !text[at].isWhitespace() && text[at] != '>' && text[at] != '/') at++
        val name = text.substring(nameStart, at)
        // Attributes read past, a quoted value's '>' among them.
        var quote = ' '
        while (at < text.length) {
            val c = text[at]
            if (quote != ' ') { if (c == quote) quote = ' ' }
            else if (c == '"' || c == '\'') quote = c
            else if (c == '>' || c == '/') break
            at++
        }
        if (text.startsWith("/>", at)) {
            at += 2
            return Element(name, emptyList(), "")
        }
        at++ // >
        val children = ArrayList<Element>()
        val content = StringBuilder()
        while (true) {
            require(at < text.length) { "XML ends inside <$name>" }
            when {
                text.startsWith("</", at) -> {
                    at = end(">")
                    return Element(name, children, content.toString())
                }
                text.startsWith("<!--", at) -> at = end("-->")
                text.startsWith("<![CDATA[", at) -> {
                    val close = text.indexOf("]]>", at + 9)
                    require(close >= 0) { "XML ends inside a CDATA section" }
                    content.append(text, at + 9, close)
                    at = close + 3
                }
                text.startsWith("<?", at) -> at = end("?>")
                text[at] == '<' -> {
                    val child = element()
                    children += child
                    // A DOM element's text content is all the text under it, its children's too.
                    content.append(child.text)
                }
                text[at] == '&' -> {
                    val semicolon = text.indexOf(';', at)
                    require(semicolon > at) { "XML has an entity with no end" }
                    appendEntity(content, text.substring(at + 1, semicolon))
                    at = semicolon + 1
                }
                else -> {
                    val c = text[at]
                    // XML reads a line break written \r\n or \r as \n.
                    if (c == '\r') {
                        content.append('\n')
                        if (text.startsWith("\r\n", at)) at++
                    } else content.append(c)
                    at++
                }
            }
        }
    }

    private fun appendEntity(out: StringBuilder, entity: String) {
        when {
            entity == "lt" -> out.append('<')
            entity == "gt" -> out.append('>')
            entity == "amp" -> out.append('&')
            entity == "quot" -> out.append('"')
            entity == "apos" -> out.append('\'')
            entity.startsWith("#x") || entity.startsWith("#X") -> appendCodePoint(out, entity.substring(2).toInt(16))
            entity.startsWith("#") -> appendCodePoint(out, entity.substring(1).toInt())
            else -> throw IllegalArgumentException("XML names an entity it does not declare: &$entity;")
        }
    }

    private fun appendCodePoint(out: StringBuilder, cp: Int) {
        if (cp < 0x10000) out.append(cp.toChar())
        else {
            out.append((0xD800 + ((cp - 0x10000) shr 10)).toChar())
            out.append((0xDC00 + ((cp - 0x10000) and 0x3FF)).toChar())
        }
    }
}
