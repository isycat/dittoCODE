package ditto.ide.code

/**
 * An element of XML read for its elements and their attributes alone, as a JetBrains scheme is read: its [tagName], its
 * attributes (as the DOM gives them: entities and character references put in, white space characters as spaces) and
 * its [children]; text, comments, CDATA and processing instructions are passed over. A scheme is imported from
 * anywhere, so the XML may say nothing but elements: a DOCTYPE, an entity XML does not define, or XML that is not well
 * formed throws.
 */
internal class XmlElement(val tagName: String, private val attributes: Map<String, String>, val children: List<XmlElement>) {
    /** The attribute's value; empty where it has none, as the DOM answers. */
    fun getAttribute(name: String): String = attributes[name].orEmpty()

    fun hasAttribute(name: String): Boolean = name in attributes

    companion object {
        /** [text]'s root element. */
        fun parse(text: String): XmlElement = Reader(text).document()
    }

    private class Reader(private val text: String) {
        private var at = if (text.startsWith('﻿')) 1 else 0

        fun document(): XmlElement {
            skipMisc()
            if (!text.startsWith("<", at) || text.startsWith("</", at)) fail("no root element")
            val root = element()
            skipMisc()
            if (at < text.length) fail("content after the root element")
            return root
        }

        /** White space, comments and processing instructions, as between elements outside the root. */
        private fun skipMisc() {
            while (true) {
                while (at < text.length && text[at].isXmlSpace()) at++
                when {
                    text.startsWith("<?", at) -> skipPast("?>")
                    text.startsWith("<!--", at) -> skipPast("-->")
                    text.startsWith("<!DOCTYPE", at) -> fail("a DOCTYPE")
                    else -> return
                }
            }
        }

        private fun element(): XmlElement {
            at++ // <
            val name = name()
            val attributes = LinkedHashMap<String, String>()
            while (true) {
                val spaced = skipSpace()
                when {
                    text.startsWith("/>", at) -> {
                        at += 2
                        return XmlElement(name, attributes, emptyList())
                    }
                    text.startsWith(">", at) -> {
                        at++
                        break
                    }
                    !spaced -> fail("an attribute without space before it")
                    else -> {
                        val key = name()
                        skipSpace()
                        expect('=')
                        skipSpace()
                        val quote = text.getOrNull(at) ?: fail("the end")
                        if (quote != '"' && quote != '\'') fail("an unquoted attribute")
                        at++
                        val end = text.indexOf(quote, at).takeIf { it >= 0 } ?: fail("an unclosed attribute")
                        if (key in attributes) fail("attribute $key twice")
                        attributes[key] = value(text.substring(at, end))
                        at = end + 1
                    }
                }
            }
            val children = ArrayList<XmlElement>()
            while (true) {
                val next = text.indexOf('<', at).takeIf { it >= 0 } ?: fail("an unclosed <$name>")
                checkText(at, next)
                at = next
                when {
                    text.startsWith("</", at) -> {
                        at += 2
                        if (name() != name) fail("a mismatched end tag for <$name>")
                        skipSpace()
                        expect('>')
                        return XmlElement(name, attributes, children)
                    }
                    text.startsWith("<!--", at) -> skipPast("-->")
                    text.startsWith("<![CDATA[", at) -> skipPast("]]>")
                    text.startsWith("<?", at) -> skipPast("?>")
                    text.startsWith("<!", at) -> fail("a declaration inside an element")
                    else -> children += element()
                }
            }
        }

        /** Text between tags: its references must be XML's own. */
        private fun checkText(from: Int, to: Int) {
            var i = text.indexOf('&', from)
            while (i in from until to) {
                val end = text.indexOf(';', i).takeIf { it in i + 1 until to } ?: fail("an unended reference")
                reference(text.substring(i + 1, end))
                i = text.indexOf('&', end)
            }
        }

        private fun value(raw: String): String {
            if ('<' in raw) fail("< in an attribute")
            val out = StringBuilder(raw.length)
            var i = 0
            while (i < raw.length) {
                val c = raw[i]
                when {
                    c == '&' -> {
                        val end = raw.indexOf(';', i).takeIf { it > i } ?: fail("an unended reference")
                        out.append(reference(raw.substring(i + 1, end)))
                        i = end + 1
                        continue
                    }
                    // A line break is one, however it is written, and becomes a space as every white space character does.
                    c == '\r' -> {
                        out.append(' ')
                        if (raw.getOrNull(i + 1) == '\n') i++
                    }
                    c == '\n' || c == '\t' -> out.append(' ')
                    else -> out.append(c)
                }
                i++
            }
            return out.toString()
        }

        private fun reference(name: String): String = when {
            name == "lt" -> "<"
            name == "gt" -> ">"
            name == "amp" -> "&"
            name == "quot" -> "\""
            name == "apos" -> "'"
            name.startsWith("#x") -> codePoint(name.substring(2).toIntOrNull(16))
            name.startsWith("#") -> codePoint(name.substring(1).toIntOrNull())
            else -> fail("the undefined entity &$name;")
        }

        private fun codePoint(cp: Int?): String {
            if (cp == null || cp == 0 || cp > 0x10FFFF || cp in 0xD800..0xDFFF) fail("a character reference to no character")
            return codePointText(cp)
        }

        private fun name(): String {
            val start = at
            while (at < text.length && !text[at].isXmlSpace() && text[at] !in "/>=<'\"") at++
            if (at == start) fail("a name")
            return text.substring(start, at)
        }

        private fun skipSpace(): Boolean {
            val start = at
            while (at < text.length && text[at].isXmlSpace()) at++
            return at > start
        }

        private fun skipPast(end: String) {
            val found = text.indexOf(end, at)
            if (found < 0) fail("an unended $end")
            at = found + end.length
        }

        private fun expect(c: Char) {
            if (text.getOrNull(at) != c) fail("'$c'")
            at++
        }

        private fun Char.isXmlSpace() = this == ' ' || this == '\t' || this == '\n' || this == '\r'

        private fun fail(what: String): Nothing = throw IllegalArgumentException("Not a scheme's XML: $what at $at")
    }
}
