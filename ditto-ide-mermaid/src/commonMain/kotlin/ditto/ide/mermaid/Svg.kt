package ditto.ide.mermaid

/** An element of an SVG: its [name], its [attributes] (`style` read into them) and what it holds, elements and texts in order. */
internal class SvgElement(val name: String, val attributes: Map<String, String>) {
    /** Each an [SvgElement] or a [String]. */
    val children = ArrayList<Any>()

    val elements: List<SvgElement> get() = children.filterIsInstance<SvgElement>()
}

/** Reads the SVG Mermaid writes: elements, attributes and text, well formed, with no doctype, comments or CDATA to know. */
internal class SvgReader(private val text: String) {
    private var at = 0

    fun read(): SvgElement {
        val open = ArrayList<SvgElement>()
        while (true) {
            val tag = text.indexOf('<', at)
            require(tag >= 0) { "the picture ends early" }
            if (tag > at) open.lastOrNull()?.children?.add(unescape(text.substring(at, tag)))
            at = tag + 1
            if (text[at] == '/') {
                at = text.indexOf('>', at) + 1
                val closed = open.removeLast()
                if (open.isEmpty()) return closed
                continue
            }
            val (element, empty) = element()
            open.lastOrNull()?.children?.add(element)
            if (!empty) open += element else if (open.isEmpty()) return element
        }
    }

    /** The element whose name starts here, and whether it is closed at once. */
    private fun element(): Pair<SvgElement, Boolean> {
        val name = until { it.isWhitespace() || it == '/' || it == '>' }
        val attributes = HashMap<String, String>()
        while (true) {
            while (text[at].isWhitespace()) at++
            when (text[at]) {
                '>' -> {
                    at++
                    return SvgElement(name, styled(attributes)) to false
                }
                '/' -> {
                    at += 2
                    return SvgElement(name, styled(attributes)) to true
                }
            }
            val key = until { it == '=' }.trim()
            at++
            while (text[at].isWhitespace()) at++
            val quote = text[at++]
            attributes[key.substringAfter(':')] = unescape(until { it == quote })
            at++
        }
    }

    private inline fun until(end: (Char) -> Boolean): String {
        val from = at
        while (!end(text[at])) at++
        return text.substring(from, at)
    }

    /** What `style` says over the attributes of the same names. */
    private fun styled(attributes: HashMap<String, String>): Map<String, String> {
        val style = attributes.remove("style") ?: return attributes
        for (declaration in style.split(';')) {
            val colon = declaration.indexOf(':')
            if (colon > 0) attributes[declaration.substring(0, colon).trim()] = declaration.substring(colon + 1).replace("!important", "").trim()
        }
        return attributes
    }

    private fun unescape(raw: String): String {
        if ('&' !in raw) return raw
        return ENTITY.replace(raw) { match ->
            val name = match.groupValues[1]
            when {
                name.startsWith("#x") -> name.substring(2).toIntOrNull(16)?.let(::character)
                name.startsWith("#") -> name.substring(1).toIntOrNull()?.let(::character)
                else -> ENTITIES[name]
            } ?: match.value
        }
    }

    private fun character(code: Int): String =
        if (code < 0x10000) code.toChar().toString() else charArrayOf(((code - 0x10000 shr 10) + 0xD800).toChar(), ((code - 0x10000 and 0x3FF) + 0xDC00).toChar()).concatToString()

    private companion object {
        val ENTITY = Regex("&(#?\\w+);")
        val ENTITIES = mapOf("amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to "\u00A0")
    }
}
