// Ported from IntelliJ IDEA's JSON plugin (JsonFoldingBuilder), intellij-community idea/253.30387.90
// (Apache License 2.0, Copyright 2000-2025 JetBrains s.r.o. and contributors). Notices: ditto/ide/licenses/THIRD-PARTY.txt.
package ditto.ide.code.languages

import ditto.ide.code.FoldRegion
import ditto.ide.code.FoldingProvider
import ditto.ide.code.search
import toolkit.text.loc

/**
 * JSON's fold regions as IntelliJ IDEA finds them, a port of its `JsonFoldingBuilder` (intellij-community, Apache
 * 2.0): each object and array over more than one line, each block comment, and each run of line comments over more
 * than one line, shown as IntelliJ's defaults show them: an object its keys counted (`{ 2 keys }`), an array its
 * elements (`[ 2 elements ]`), a comment `/*...*/` or `//...`.
 */
object JsonFolding : FoldingProvider {
    override fun regions(text: CharSequence): List<FoldRegion> {
        val out = ArrayList<FoldRegion>()
        Reader(text, out).document()
        return out
    }

    private class Reader(val text: CharSequence, val out: MutableList<FoldRegion>) {
        var at = 0

        // Where each line starts, to find an offset's line by search.
        private val starts = ditto.ide.code.lineStarts(text)
        private val lines = starts.size - 1

        /** The line [offset] is on. */
        fun lineOf(offset: Int): Int {
            val found = starts.search(offset)
            return if (found >= 0) found else -found - 2
        }

        fun spansLines(start: Int, end: Int): Boolean = lineOf(start) < (if (end < text.length) lineOf(end) else lines)

        fun document() {
            space()
            while (at < text.length) {
                if (!value()) at++
                space()
            }
        }

        /** Spaces and comments, the comments folded as IntelliJ folds them. */
        fun space() {
            while (at < text.length) {
                val c = text[at]
                when {
                    space(c) -> at++
                    c != '/' || at + 1 >= text.length -> return
                    text[at + 1] == '/' -> lineComments()
                    text[at + 1] == '*' -> {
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
                while (next < text.length && space(text[next])) next++
                if (!text.startsWith("//", next)) break
                at = next
            }
            if (spansLines(start, end) && lineOf(start) != lineOf(end)) out += FoldRegion(start, end, "//...")
        }

        /** A value, read past; false where none starts here. Nothing is made of it but its folds: a huge text is read without copies. */
        fun value(): Boolean {
            if (at >= text.length) return false
            val start = at
            when (text[at]) {
                '{' -> obj(start)
                '[' -> array(start)
                '"', '\'' -> string()
                else -> {
                    while (at < text.length) {
                        val c = text[at]
                        if (space(c) || c == ',' || c == ':' || c == ']' || c == '}' || c == '/' && comment(at)) break
                        at++
                    }
                    return at != start
                }
            }
            return true
        }

        /** Whether a comment starts at [i], where a `/` is. */
        fun comment(i: Int): Boolean = i + 1 < text.length && text[i + 1].let { it == '/' || it == '*' }

        fun string() {
            val quote = text[at++]
            while (at < text.length) {
                val c = text[at]
                if (c == quote || c == '\n') break
                if (c == '\\') at++
                at++
            }
            if (at < text.length && text[at] == quote) at++
        }

        fun obj(start: Int) {
            at++
            var properties = 0
            space()
            while (at < text.length && text[at] != '}') {
                val nameStart = at
                if (text[at] == '"' || text[at] == '\'') string() else while (at < text.length && text[at].let { !space(it) && it != ':' && it != ',' && it != '}' }) at++
                space()
                if (at < text.length && text[at] == ':') {
                    at++
                    space()
                    value()
                }
                properties++
                space()
                if (at < text.length && text[at] == ',') at++ else if (at < text.length && text[at] != '}') {
                    if (nameStart == at) at++
                }
                space()
            }
            if (at < text.length) at++
            if (spansLines(start, at)) out += FoldRegion(start, at, placeholder(properties))
        }

        fun array(start: Int) {
            at++
            var count = 0
            space()
            while (at < text.length && text[at] != ']') {
                val before = at
                if (value()) count++
                space()
                if (at < text.length && text[at] == ',') at++
                if (at == before) at++
                space()
            }
            if (at < text.length) at++
            if (spansLines(start, at)) out += FoldRegion(start, at, elements(count))
        }

        // The placeholders of the counts most regions have, made once a reading: a huge file's regions share them.
        private val objects = arrayOfNulls<String>(SHARED)
        private val arrays = arrayOfNulls<String>(SHARED)

        /** `buildObjectPlaceholder` as IntelliJ's default settings have it (`showKeyCount`): its keys counted. */
        fun placeholder(properties: Int): String =
            if (properties < SHARED) objects[properties] ?: objectPlaceholder(properties).also { objects[properties] = it } else objectPlaceholder(properties)

        fun elements(count: Int): String = if (count < SHARED) arrays[count] ?: arrayPlaceholder(count).also { arrays[count] = it } else arrayPlaceholder(count)

        private fun objectPlaceholder(count: Int) = "{{ {count} key }}".loc(count, "{{ {count} keys }}")

        private fun arrayPlaceholder(count: Int) = "[ {count} element ]".loc(count, "[ {count} elements ]")
    }

    private const val SHARED = 64

    /** [Char.isWhitespace], told at once for the characters between a space and the first past ASCII, none of which is. */
    private fun space(c: Char): Boolean = if (c > ' ' && c < '\u0080') false else c.isWhitespace()
}
