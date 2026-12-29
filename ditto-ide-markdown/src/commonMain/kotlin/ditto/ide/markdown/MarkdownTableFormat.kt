// Ported from Markdown All in One 3.6.3 (yzhang-gh/vscode-markdown: src/tableFormatter.ts as its installed bundle has it,
// MIT, Copyright (c) 2017 张宇). Notices: ditto/ide/licenses/THIRD-PARTY.txt.
package ditto.ide.markdown

import ditto.ide.code.Unicode

/**
 * Markdown's formatter, as Markdown All in One 3.6.3 formats Markdown for VS Code's Format Document with its default
 * settings: each table (a row with a pipe, a delimiter row, and the rows that follow) laid out with its columns as wide
 * as their widest cell (grapheme clusters, CJK characters counting two), each cell padded and aligned as its delimiter
 * says, its indent kept; the rest of the text as it is.
 */
internal object MarkdownTableFormat {
    // JavaScript's `.` (anything but its four line terminators) and `\s` (its white space and line terminators).
    private const val ANY = "[^\\n\\r\\u2028\\u2029]"
    private const val SPACE = "[\\t\\n\\u000B\\f\\r \\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF]"
    private const val NOT_SPACE = "[^\\t\\n\\u000B\\f\\r \\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF]"

    private val TABLE: Regex = run {
        val lineBreak = "\\r?\\n"
        val contentLine = "\\|?$ANY*\\|$ANY*\\|?"
        val multiColumnHyphenLine = "(?:\\|? *:?-+:? *\\|)" + "(?: *:?-+:? *\\|)*" + "(?: *:?-+:? *\\|?)"
        val singleColumnHyphenLine = "(?:\\| *:?-+:? *\\|)"
        val hyphenLine = "[ \\t]*(?:$multiColumnHyphenLine|$singleColumnHyphenLine)[ \\t]*"
        Regex("$contentLine$lineBreak$hyphenLine")
    }

    private const val LINE_ENDS = "\n\r\u2028\u2029"

    /**
     * Where each table of [text] stands: its two first lines as [TABLE] takes them, then each line with a pipe. Only
     * lines with a pipe that a line starting as a delimiter row follows are asked, and only from their start: searched for
     * in the whole text, the pattern reads each line to its end from each of its characters.
     */
    internal fun tables(text: String): List<IntRange> {
        fun lineEnd(from: Int): Int = text.indexOfAny(charArrayOf('\n', '\r', '\u2028', '\u2029'), from).let { if (it < 0) text.length else it }
        // Past the line break at [at], or -1 where none is.
        fun pastBreak(at: Int): Int = if (text.startsWith("\n", at)) at + 1 else if (text.startsWith("\r\n", at)) at + 2 else -1
        fun piped(from: Int, to: Int): Boolean = text.indexOf('|', from).let { it in from until to }
        val out = ArrayList<IntRange>()
        var at = 0
        // The pipe at or after [at], looked for again only once passed.
        var pipe = text.indexOf('|')
        while (pipe >= 0) {
            val end = lineEnd(at)
            val next = pastBreak(end)
            val candidate = pipe < end && next >= 0 && run {
                var i = next
                while (i < text.length && (text[i] == ' ' || text[i] == '\t')) i++
                i < text.length && (text[i] == '|' || text[i] == '-' || text[i] == ':')
            }
            val head = if (candidate) TABLE.matchAt(text, at) else null
            if (head == null) {
                at = end + 1
            } else {
                var last = head.range.last + 1
                while (true) {
                    val row = pastBreak(last)
                    if (row < 0) break
                    val rowEnd = lineEnd(row)
                    if (!piped(row, rowEnd)) break
                    last = rowEnd
                }
                out += at until last
                at = last
            }
            if (at > text.length) break
            if (pipe < at) pipe = text.indexOf('|', at)
        }
        return out
    }

    private val INDENT = Regex("^($SPACE*)$NOT_SPACE")
    private val DOUBLE_WIDTH = Regex("[\\u3000-\\u9fff\\uac00-\\ud7af\\uff01-\\uff60]")

    private enum class Alignment { NONE, LEFT, CENTER, RIGHT }

    fun format(text: String): Result<String> = runCatching {
        val eol = if ("\r\n" in text) "\r\n" else "\n"
        val out = StringBuilder(text.length + text.length / 8)
        var at = 0
        for (table in tables(text)) {
            out.append(text, at, table.first).append(formatTable(text.substring(table), eol))
            at = table.last + 1
        }
        out.append(text, at, text.length).toString()
    }

    /** [target], one table's text, laid out (`formatTable`), its rows joined by [eol]. */
    private fun formatTable(target: String, eol: String): String {
        // In Unicode's composed form (NFC), as the widths are counted in it.
        val text = Unicode.nfc(target)
        val delimiterRow = 1
        // The first line's indent, kept as so many spaces (tableFormatter.normalizeIndentation is off).
        val indentation = " ".repeat(INDENT.find(text)?.groupValues?.get(1)?.length ?: 0)
        // The lines, as JavaScript's multiline `^` and `$` take them, that are not white space alone.
        val rows = text.split(*LINE_ENDS.toCharArray()).map(::jsTrim).filter { it.isNotEmpty() }
        // Each column's width, as JavaScript holds it: null where none was counted (undefined), NAN where a width was
        // taken from one that was not (Math.max(undefined, 5)).
        val widths = ArrayList<Int?>()
        val aligns = ArrayList<Alignment>()
        val lines = rows.mapIndexed<String, List<String>> { index, original ->
            var row = original
            if (row.startsWith('|')) row = row.substring(1)
            if (!row.endsWith('|')) row += "|"
            val values = ArrayList<String>()
            var column = 0
            for (field in fields(row)) {
                val cell = jsTrim(field)
                values += cell
                // The delimiter row's own length is not counted before it is laid out.
                if (index == delimiterRow) continue
                val width = GraphemeSplitter.count(cell) + DOUBLE_WIDTH.findAll(cell).count()
                while (widths.size <= column) widths += null
                widths[column] = maxOf(widths[column] ?: 0, width)
                column++
            }
            values
        }.toMutableList()
        // A delimiter cell's width at least [least]; how many characters of it are not its colons.
        fun widen(column: Int, least: Int): Int {
            while (widths.size <= column) widths += null
            widths[column] = widths[column]?.takeIf { it != NAN }?.let { maxOf(it, least) } ?: NAN
            return widths[column]!!
        }
        // A NaN count repeats as none.
        fun dashes(count: Int) = if (count == NAN) "" else "-".repeat(count)
        fun setAlign(column: Int, align: Alignment) {
            while (aligns.size <= column) aligns += Alignment.NONE
            aligns[column] = align
        }
        lines[delimiterRow] = lines[delimiterRow].mapIndexed { column, cell ->
            when {
                CENTER.containsMatchIn(cell) -> {
                    setAlign(column, Alignment.CENTER)
                    val width = widen(column, 5)
                    ":" + dashes(if (width == NAN) NAN else width - 2) + ":"
                }
                LEFT.containsMatchIn(cell) -> {
                    setAlign(column, Alignment.LEFT)
                    val width = widen(column, 4)
                    ":" + dashes(if (width == NAN) NAN else width - 1)
                }
                RIGHT.containsMatchIn(cell) -> {
                    setAlign(column, Alignment.RIGHT)
                    val width = widen(column, 4)
                    dashes(if (width == NAN) NAN else width - 1) + ":"
                }
                else -> {
                    setAlign(column, Alignment.NONE)
                    dashes(widen(column, 3))
                }
            }
        }
        return lines.joinToString(eol) { row ->
            val cells = row.mapIndexed { column, cell ->
                // A width JavaScript holds as undefined or NaN repeats and slices as 0.
                val visualWidth = widths.getOrNull(column)?.takeIf { it != NAN } ?: 0
                var length = GraphemeSplitter.split(cell + " ".repeat(visualWidth)).take(visualWidth).sumOf { it.length }
                // Double-width characters take two columns, so one fewer character.
                length -= DOUBLE_WIDTH.findAll(cell).count()
                alignText(cell, aligns.getOrNull(column), length)
            }
            indentation + "| " + cells.joinToString(" | ") + " |"
        }
    }

    /** A width that is JavaScript's NaN. */
    private const val NAN = Int.MIN_VALUE

    private val CENTER = Regex(":-+:")
    private val LEFT = Regex(":-+")
    private val RIGHT = Regex("-+:")

    /**
     * [text] made [length] long (`alignText`): centred where it is shorter, pushed right, or left; as JavaScript's
     * `slice`, a right-aligned cell of no length keeps its whole text, and as its `repeat`, a negative length fails.
     */
    private fun alignText(text: String, align: Alignment?, length: Int): String {
        require(length >= 0 || align == Alignment.CENTER && length > text.length) { "Invalid count value: $length" }
        return when {
            align == Alignment.CENTER && length > text.length -> slice(" ".repeat((length - text.length) / 2) + text + " ".repeat(length), 0, length)
            align == Alignment.RIGHT -> (" ".repeat(length) + text).let { if (length == 0) it else slice(it, -length, it.length) }
            else -> slice(text + " ".repeat(length), 0, length)
        }
    }

    /** JavaScript's `slice(from, to)`: negative ends counted from the end, both clamped to the string. */
    private fun slice(text: String, from: Int, to: Int): String {
        fun clamp(i: Int) = if (i < 0) maxOf(text.length + i, 0) else minOf(i, text.length)
        val start = clamp(from)
        val end = clamp(to)
        return if (start >= end) "" else text.substring(start, end)
    }

    /**
     * The cells of a [row] that ends with a pipe, as `/((\\\||[^\|])*)\|/gu` finds them: each up to the next pipe not
     * escaped by a backslash; where only escaped pipes are left, up to the last of them, as the pattern backtracks.
     */
    private fun fields(row: String): List<String> {
        val out = ArrayList<String>()
        var pos = 0
        while (pos <= row.length) {
            var i = pos
            var lastEscapedPipe = -1
            var end = -1
            while (i < row.length) {
                val c = row[i]
                if (c == '\\' && i + 1 < row.length && row[i + 1] == '|') {
                    lastEscapedPipe = i + 1
                    i += 2
                } else if (c == '|') {
                    end = i
                    break
                } else {
                    i++
                }
            }
            if (end < 0) end = lastEscapedPipe
            if (end < 0) break
            out += row.substring(pos, end)
            pos = end + 1
        }
        return out
    }

    /** JavaScript's `trim`: its white space and line terminators off both ends. */
    private fun jsTrim(text: String): String {
        fun space(c: Char) = c == '\t' || c == '\n' || c == '\u000B' || c == '\u000C' || c == '\r' || c == ' ' || c == ' ' || c == ' ' ||
            c in ' '..' ' || c == ' ' || c == ' ' || c == ' ' || c == ' ' || c == '　' || c == '﻿'
        var start = 0
        var end = text.length
        while (start < end && space(text[start])) start++
        while (end > start && space(text[end - 1])) end--
        return text.substring(start, end)
    }
}
