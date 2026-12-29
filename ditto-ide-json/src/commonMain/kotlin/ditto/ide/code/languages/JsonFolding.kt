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
    override fun regions(text: CharSequence): List<FoldRegion> {
        val out = ArrayList<FoldRegion>()
        Reader(text, out).document()
        return out
    }

    private class Reader(val text: CharSequence, val out: MutableList<FoldRegion>) {
        var at = 0
        // Count of '\n' before [at], tracked in one pass so huge files neither build a line-start table nor binary-search it.
        private var line = 0

        private fun advance() {
            if (text[at++] == '\n') line++
        }

        fun document() {
            space()
            while (at < text.length) {
                if (!value()) advance()
                space()
            }
        }

        /** Spaces and comments, the comments folded as IntelliJ folds them. */
        fun space() {
            while (at < text.length) {
                val c = text[at]
                when {
                    space(c) -> {
                        if (c == '\n') line++
                        at++
                    }
                    c != '/' || at + 1 >= text.length -> return
                    text[at + 1] == '/' -> lineComments()
                    text[at + 1] == '*' -> {
                        val start = at
                        val end = text.indexOf("*/", at + 2).let { if (it < 0) text.length else it + 2 }
                        for (i in at + 2 until end) if (text[i] == '\n') line++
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
            val startLine = line
            var end = at
            var endLine = line
            while (text.startsWith("//", at)) {
                end = text.indexOf('\n', at).let { if (it < 0) text.length else it }
                endLine = line
                at = end
                // Only white space between it and the next.
                var next = at
                var nextLine = line
                while (next < text.length && space(text[next])) {
                    if (text[next] == '\n') nextLine++
                    next++
                }
                if (!text.startsWith("//", next)) break
                at = next
                line = nextLine
            }
            if (startLine < endLine) out += FoldRegion(start, end, "//...")
        }

        /** A value, read past; false where none starts here. Nothing is made of it but its folds: a huge text is read without copies. */
        fun value(): Boolean {
            if (at >= text.length) return false
            val start = at
            when (text[at]) {
                '{', '[' -> collections()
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
                if (c == '\\') {
                    at++
                    if (at >= text.length) break
                    if (text[at] == '\n') line++
                }
                at++
            }
            if (at < text.length && text[at] == quote) at++
        }

        // The objects and arrays open around [at], innermost last: where each opened (offset and line), whether it is an
        // object, what it holds so far (keys or elements), and where its current member or element started. A stack of
        // their own, not the thread's: a file nested deeper than a thread's stack holds folds as any other (IDE-131).
        private var open = 0
        private var opened = IntArray(16)
        private var openedLine = IntArray(16)
        private var isObject = BooleanArray(16)
        private var counts = IntArray(16)
        private var marks = IntArray(16)

        /** Whether an object or array opened at [at]. */
        private fun opens(): Boolean = at < text.length && text[at].let { it == '{' || it == '[' }

        private fun push() {
            if (open == opened.size) {
                opened = opened.copyOf(open * 2)
                openedLine = openedLine.copyOf(open * 2)
                isObject = isObject.copyOf(open * 2)
                counts = counts.copyOf(open * 2)
                marks = marks.copyOf(open * 2)
            }
            opened[open] = at
            openedLine[open] = line
            isObject[open] = text[at] == '{'
            counts[open] = 0
            open++
            at++
        }

        /** The object or array at [at] and those inside it, read to its end. */
        fun collections() {
            val base = open
            push()
            while (open > base) {
                val top = open - 1
                space()
                if (at >= text.length || text[at] == (if (isObject[top]) '}' else ']')) {
                    if (at < text.length) at++
                    val start = opened[top]
                    if (openedLine[top] < line) out += FoldRegion(start, at, if (isObject[top]) placeholder(counts[top]) else elements(counts[top]))
                    open--
                    // The one it closes was its parent's value.
                    if (open > base) member(open - 1, counted = true)
                    continue
                }
                marks[top] = at
                if (isObject[top]) {
                    if (text[at] == '"' || text[at] == '\'') string() else while (at < text.length && text[at].let { !space(it) && it != ':' && it != ',' && it != '}' }) at++
                    space()
                    if (at < text.length && text[at] == ':') {
                        at++
                        space()
                        if (opens()) {
                            push()
                            continue
                        }
                        value()
                    }
                    member(top, counted = true)
                } else {
                    if (opens()) {
                        push()
                        continue
                    }
                    member(top, counted = value())
                }
            }
        }

        /** After a member of the object (or an element of the array) [index], past what follows it to the next. */
        private fun member(index: Int, counted: Boolean) {
            if (counted) counts[index]++
            space()
            if (isObject[index]) {
                if (at < text.length && text[at] == ',') at++ else if (at < text.length && text[at] != '}') {
                    if (marks[index] == at) advance()
                }
            } else {
                if (at < text.length && text[at] == ',') at++
                if (at == marks[index]) advance()
            }
            space()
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
