package ditto.ide.textmate

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import org.w3c.dom.Element
import org.w3c.dom.Node
import javax.xml.parsers.DocumentBuilderFactory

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

    /** An Apple property list, its DTD never fetched. */
    fun plist(text: String): Any? {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            isValidating = false
            setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
            setFeature("http://xml.org/sax/features/external-general-entities", false)
            setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        }
        val document = factory.newDocumentBuilder().parse(org.xml.sax.InputSource(java.io.StringReader(text)))
        val root = document.documentElement
        val first = children(root).firstOrNull() ?: return null
        return value(first)
    }

    private fun children(element: Element): List<Element> {
        val out = ArrayList<Element>()
        var node = element.firstChild
        while (node != null) {
            if (node.nodeType == Node.ELEMENT_NODE) out += node as Element
            node = node.nextSibling
        }
        return out
    }

    private fun value(element: Element): Any? = when (element.tagName) {
        "dict" -> {
            val map = LinkedHashMap<String, Any?>()
            val items = children(element)
            var i = 0
            while (i + 1 < items.size) {
                map[items[i].textContent] = value(items[i + 1])
                i += 2
            }
            map
        }
        "array" -> children(element).map(::value)
        "string" -> element.textContent
        "integer" -> element.textContent.trim().toInt().toDouble()
        "real" -> element.textContent.trim().toDouble()
        "true" -> true
        "false" -> false
        "date", "data" -> element.textContent
        else -> null
    }
}
