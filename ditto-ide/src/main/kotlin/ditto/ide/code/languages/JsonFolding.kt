// Ported from IntelliJ IDEA's JSON plugin (JsonFoldingBuilder), intellij-community idea/253.30387.90
// (Apache License 2.0, Copyright 2000-2025 JetBrains s.r.o. and contributors). Notices: ditto/ide/licenses/THIRD-PARTY.txt.
package ditto.ide.code.languages

import ditto.ide.code.FoldRegion
import ditto.ide.code.FoldingProvider
import toolkit.text.loc

/**
 * JSON's fold regions as IntelliJ IDEA finds them, a port of its `JsonFoldingBuilder` (intellij-community, Apache
 * 2.0): each object and array over more than one line, each block comment, and each run of line comments over more
 * than one line, shown as IntelliJ's defaults show them: an object its keys counted (`{ 2 keys }`), an array its
 * elements (`[ 2 elements ]`), a comment `/*...*/` or `//...`.
 */
object JsonFolding : FoldingProvider {
    override fun regions(text: String): List<FoldRegion> {
        val out = ArrayList<FoldRegion>()
        Reader(text, out).document()
        return out
    }

    private class Reader(val text: String, val out: MutableList<FoldRegion>) {
        var at = 0

        // Where each line starts, to find an offset's line by search.
        private val starts = IntArray(text.count { it == '\n' } + 1).also { starts ->
            var line = 1
            for (i in text.indices) if (text[i] == '\n') starts[line++] = i + 1
        }
        private val lines = starts.size - 1

        /** The line [offset] is on. */
        fun lineOf(offset: Int): Int {
            val found = java.util.Arrays.binarySearch(starts, offset)
            return if (found >= 0) found else -found - 2
        }

        fun spansLines(start: Int, end: Int): Boolean = lineOf(start) < (if (end < text.length) lineOf(end) else lines)

        fun document() {
            space()
            while (at < text.length) {
                if (value() == null) at++
                space()
            }
        }

        /** Spaces and comments, the comments folded as IntelliJ folds them. */
        fun space() {
            while (at < text.length) {
                val c = text[at]
                when {
                    c.isWhitespace() -> at++
                    text.startsWith("//", at) -> lineComments()
                    text.startsWith("/*", at) -> {
                        val start = at
                        val end = text.indexOf("*/", at + 2).let { if (it < 0) text.length else it + 2 }
                        out += FoldRegion(start, end, "/*...*/")
                        at = end
                    }
                    else -> return
                }
            }
        }

        /** A run of line comments, siblings with only white space between, folded where it spans lines. */
        fun lineComments() {
            val start = at
            var end = at
            while (text.startsWith("//", at)) {
                end = text.indexOf('\n', at).let { if (it < 0) text.length else it }
                at = end
                // Only white space between it and the next.
                var next = at
                while (next < text.length && text[next].isWhitespace()) next++
                if (!text.startsWith("//", next)) break
                at = next
            }
            if (spansLines(start, end) && lineOf(start) != lineOf(end)) out += FoldRegion(start, end, "//...")
        }

        /** A value: what it is, for an object's placeholder. */
        fun value(): Value? {
            if (at >= text.length) return null
            val start = at
            return when (text[at]) {
                '{' -> obj(start)
                '[' -> array(start)
                '"', '\'' -> {
                    string()
                    Value(text.substring(start, at))
                }
                else -> {
                    while (at < text.length && !text[at].isWhitespace() && text[at] !in ",:]}" && !text.startsWith("//", at) && !text.startsWith("/*", at)) at++
                    if (at == start) null else Value(text.substring(start, at))
                }
            }
        }

        fun string() {
            val quote = text[at++]
            while (at < text.length && text[at] != quote && text[at] != '\n') {
                if (text[at] == '\\') at++
                at++
            }
            if (at < text.length && text[at] == quote) at++
        }

        class Value(val text: String)

        fun obj(start: Int): Value {
            at++
            val properties = ArrayList<Pair<String, Value?>>()
            space()
            while (at < text.length && text[at] != '}') {
                val nameStart = at
                if (text[at] == '"' || text[at] == '\'') string() else while (at < text.length && !text[at].isWhitespace() && text[at] !in ":,}") at++
                val name = text.substring(nameStart, at).trim('"', '\'')
                space()
                var value: Value? = null
                if (at < text.length && text[at] == ':') {
                    at++
                    space()
                    value = value()
                }
                properties += name to value
                space()
                if (at < text.length && text[at] == ',') at++ else if (at < text.length && text[at] != '}') {
                    if (nameStart == at) at++
                }
                space()
            }
            if (at < text.length) at++
            if (spansLines(start, at)) out += FoldRegion(start, at, placeholder(properties))
            return Value(text.substring(start, at))
        }

        fun array(start: Int): Value {
            at++
            var count = 0
            space()
            while (at < text.length && text[at] != ']') {
                val before = at
                if (value() != null) count++
                space()
                if (at < text.length && text[at] == ',') at++
                if (at == before) at++
                space()
            }
            if (at < text.length) at++
            if (spansLines(start, at)) out += FoldRegion(start, at, elements(count))
            return Value(text.substring(start, at))
        }

        /** `buildObjectPlaceholder` as IntelliJ's default settings have it (`showKeyCount`): its keys counted. */
        fun placeholder(properties: List<Pair<String, Value?>>): String = "{{ {count} key }}".loc(properties.size, "{{ {count} keys }}")

        fun elements(count: Int) = "[ {count} element ]".loc(count, "[ {count} elements ]")
    }
}
