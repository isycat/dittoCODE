// Ported from jsonc-parser (microsoft/node-jsonc-parser: src/impl/format.ts and src/impl/scanner.ts), as VS Code
// 1.144's JSON language server formats with it (MIT, Copyright (c) Microsoft Corporation). Notices: ditto/ide/licenses/THIRD-PARTY.txt.
package ditto.ide.code.languages

import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import ditto.ide.code.CodeFormat
import java.nio.file.Path
import java.util.concurrent.Executors

/**
 * JSON's formatter, as VS Code formats JSON and JSON with comments with its own JSON language server: a port of
 * jsonc-parser's `format`, over the whole text as VS Code's Format Document asks it, with the editor's indent (its tab
 * size, spaces or a tab), no final line break added (`files.insertFinalNewline` off) and line breaks not kept
 * (`json.format.keepLines` off). Each value goes on its own line, `"key": value` takes one space after the colon,
 * comments stay where they are; around a token it cannot read, the text stays as it is.
 */
object JsonFormat : CodeFormat.Formatter {
    override val name = "VS Code's JSON formatter"

    private val thread = Executors.newSingleThreadExecutor { task -> Thread(task, "ditto-ide-json-format").apply { isDaemon = true } }
    private val dispatcher = thread.asCoroutineDispatcher()

    override fun format(text: String, path: Path?, indent: String): Result<String> = runCatching { apply(text, edits(text, indent)) }

    override suspend fun formatOffThread(text: String, path: Path?, indent: String): Result<Pair<String, List<CodeFormat.Edit>>> = withContext(dispatcher) {
        format(text, path, indent).map { it to CodeFormat.edits(text, it) }
    }

    override fun reason(failure: Throwable): String = "the JSON formatter failed (${failure.message ?: failure::class.simpleName})"

    /** [edits] made to [text], each in place of what it covers. */
    private fun apply(text: String, edits: List<CodeFormat.Edit>): String {
        val out = StringBuilder(text.length + text.length / 4)
        var at = 0
        for (edit in edits) {
            out.append(text, at, edit.start).append(edit.text)
            at = edit.end
        }
        return out.append(text, at, text.length).toString()
    }

    /**
     * The edits jsonc-parser's `format` makes to [document] with the range the whole of it, as VS Code asks: [indent]
     * a tab, or so many spaces; in order, none overlapping.
     */
    fun edits(document: String, indent: String): List<CodeFormat.Edit> {
        val insertSpaces = indent != "\t"
        val tabSize = if (insertSpaces) indent.length.coerceAtLeast(1) else ditto.ide.code.CodeActions.TAB_SIZE
        // The range is the whole text: it starts at a line's start and ends at the text's end.
        val rangeStart = 0
        val rangeEnd = document.length
        val formatTextStart = 0
        val initialIndentLevel = computeIndentLevel(document, tabSize)
        val eol = eolOf(document)
        val indentValue = if (insertSpaces) " ".repeat(tabSize) else "\t"
        val scanner = Scanner(document)
        var numberLineBreaks = 0
        var indentLevel = 0
        var hasError = false

        // Line breaks are not kept, so one, and the indent; none where more closes than opens came before.
        fun newLinesAndIndent(): String = eol + indentValue.repeat((initialIndentLevel + indentLevel).coerceAtLeast(0))

        fun scanNext(): Kind {
            var token = scanner.scan()
            numberLineBreaks = 0
            while (token == Kind.TRIVIA || token == Kind.LINE_BREAK) {
                // Line breaks are not kept: a run of them counts as one.
                if (token == Kind.LINE_BREAK) numberLineBreaks = 1
                token = scanner.scan()
            }
            hasError = token == Kind.UNKNOWN || scanner.error
            return token
        }

        val edits = ArrayList<CodeFormat.Edit>()
        fun addEdit(text: String, startOffset: Int, endOffset: Int) {
            val same = endOffset - startOffset == text.length && document.regionMatches(startOffset, text, 0, text.length)
            if (!hasError && startOffset < rangeEnd && endOffset > rangeStart && !same) {
                edits += CodeFormat.Edit(startOffset, endOffset, text)
            }
        }

        var firstToken = scanNext()
        if (firstToken != Kind.EOF) {
            val firstTokenStart = scanner.tokenOffset + formatTextStart
            addEdit(indentValue.repeat(initialIndentLevel), formatTextStart, firstTokenStart)
        }
        while (firstToken != Kind.EOF) {
            var firstTokenEnd = scanner.tokenOffset + scanner.tokenLength + formatTextStart
            var secondToken = scanNext()
            var replaceContent = ""
            var needsLineBreak = false
            while (numberLineBreaks == 0 && (secondToken == Kind.LINE_COMMENT || secondToken == Kind.BLOCK_COMMENT)) {
                val commentTokenStart = scanner.tokenOffset + formatTextStart
                addEdit(" ", firstTokenEnd, commentTokenStart)
                firstTokenEnd = scanner.tokenOffset + scanner.tokenLength + formatTextStart
                needsLineBreak = secondToken == Kind.LINE_COMMENT
                replaceContent = if (needsLineBreak) newLinesAndIndent() else ""
                secondToken = scanNext()
            }
            if (secondToken == Kind.CLOSE_BRACE) {
                if (firstToken != Kind.OPEN_BRACE) indentLevel--
                if (firstToken != Kind.OPEN_BRACE) replaceContent = newLinesAndIndent()
            } else if (secondToken == Kind.CLOSE_BRACKET) {
                if (firstToken != Kind.OPEN_BRACKET) indentLevel--
                if (firstToken != Kind.OPEN_BRACKET) replaceContent = newLinesAndIndent()
            } else {
                when (firstToken) {
                    Kind.OPEN_BRACKET, Kind.OPEN_BRACE -> {
                        indentLevel++
                        replaceContent = newLinesAndIndent()
                    }
                    Kind.COMMA -> replaceContent = newLinesAndIndent()
                    Kind.LINE_COMMENT -> replaceContent = newLinesAndIndent()
                    Kind.BLOCK_COMMENT -> if (numberLineBreaks > 0) replaceContent = newLinesAndIndent() else if (!needsLineBreak) replaceContent = " "
                    Kind.COLON -> if (!needsLineBreak) replaceContent = " "
                    Kind.STRING -> if (secondToken == Kind.COLON && !needsLineBreak) replaceContent = ""
                    Kind.NULL, Kind.TRUE, Kind.FALSE, Kind.NUMBER, Kind.CLOSE_BRACE, Kind.CLOSE_BRACKET ->
                        if ((secondToken == Kind.LINE_COMMENT || secondToken == Kind.BLOCK_COMMENT) && !needsLineBreak) replaceContent = " "
                        else if (secondToken != Kind.COMMA && secondToken != Kind.EOF) hasError = true
                    Kind.UNKNOWN -> hasError = true
                    else -> {}
                }
                if (numberLineBreaks > 0 && (secondToken == Kind.LINE_COMMENT || secondToken == Kind.BLOCK_COMMENT)) replaceContent = newLinesAndIndent()
            }
            // No final line break added, as files.insertFinalNewline is off by default.
            if (secondToken == Kind.EOF) replaceContent = ""
            val secondTokenStart = scanner.tokenOffset + formatTextStart
            addEdit(replaceContent, firstTokenEnd, secondTokenStart)
            firstToken = secondToken
        }
        return edits
    }

    /** How many indents the text's first line starts with, a tab counting as [tabSize] columns. */
    private fun computeIndentLevel(content: String, tabSize: Int): Int {
        var chars = 0
        for (c in content) {
            when (c) {
                ' ' -> chars++
                '\t' -> chars += tabSize
                else -> break
            }
        }
        return chars / tabSize
    }

    /** The first line break the text has, `\n` where it has none. */
    private fun eolOf(text: String): String {
        for (i in text.indices) {
            when (text[i]) {
                '\r' -> return if (i + 1 < text.length && text[i + 1] == '\n') "\r\n" else "\r"
                '\n' -> return "\n"
            }
        }
        return "\n"
    }

    private enum class Kind { OPEN_BRACE, CLOSE_BRACE, OPEN_BRACKET, CLOSE_BRACKET, COMMA, COLON, NULL, TRUE, FALSE, STRING, NUMBER, LINE_COMMENT, BLOCK_COMMENT, LINE_BREAK, TRIVIA, UNKNOWN, EOF }

    /** jsonc-parser's scanner, trivia included: each token's kind, where it starts and how long it is, and whether it was read with an error. */
    private class Scanner(val text: String) {
        private val length = text.length
        private var pos = 0
        var tokenOffset = 0
            private set
        var error = false
            private set
        val tokenLength: Int get() = pos - tokenOffset

        private fun at(i: Int): Int = if (i < length) text[i].code else -1

        fun scan(): Kind {
            error = false
            tokenOffset = pos
            if (pos >= length) {
                tokenOffset = length
                return Kind.EOF
            }
            var code = at(pos)
            if (isWhiteSpace(code)) {
                do {
                    pos++
                    code = at(pos)
                } while (isWhiteSpace(code))
                return Kind.TRIVIA
            }
            if (isLineBreak(code)) {
                pos++
                if (code == CR && at(pos) == LF) pos++
                return Kind.LINE_BREAK
            }
            when (code) {
                '{'.code -> { pos++; return Kind.OPEN_BRACE }
                '}'.code -> { pos++; return Kind.CLOSE_BRACE }
                '['.code -> { pos++; return Kind.OPEN_BRACKET }
                ']'.code -> { pos++; return Kind.CLOSE_BRACKET }
                ':'.code -> { pos++; return Kind.COLON }
                ','.code -> { pos++; return Kind.COMMA }
                '"'.code -> {
                    pos++
                    scanString()
                    return Kind.STRING
                }
                '/'.code -> {
                    if (at(pos + 1) == '/'.code) {
                        pos += 2
                        while (pos < length && !isLineBreak(at(pos))) pos++
                        return Kind.LINE_COMMENT
                    }
                    if (at(pos + 1) == '*'.code) {
                        pos += 2
                        val safeLength = length - 1
                        var closed = false
                        while (pos < safeLength) {
                            val ch = at(pos)
                            if (ch == '*'.code && at(pos + 1) == '/'.code) {
                                pos += 2
                                closed = true
                                break
                            }
                            pos++
                            if (ch == CR && at(pos) == LF) pos++
                        }
                        if (!closed) {
                            // As jsonc-parser, one past the last character, cut back to the text's end below.
                            pos++
                            error = true
                        }
                        if (pos > length) pos = length
                        return Kind.BLOCK_COMMENT
                    }
                    pos++
                    return Kind.UNKNOWN
                }
                '-'.code -> {
                    pos++
                    if (pos == length || !isDigit(at(pos))) return Kind.UNKNOWN
                    scanNumber()
                    return Kind.NUMBER
                }
                in '0'.code..'9'.code -> {
                    scanNumber()
                    return Kind.NUMBER
                }
                else -> {
                    while (pos < length && isUnknownContentCharacter(code)) {
                        pos++
                        code = at(pos)
                    }
                    if (tokenOffset != pos) {
                        return when (text.substring(tokenOffset, pos)) {
                            "true" -> Kind.TRUE
                            "false" -> Kind.FALSE
                            "null" -> Kind.NULL
                            else -> Kind.UNKNOWN
                        }
                    }
                    pos++
                    return Kind.UNKNOWN
                }
            }
        }

        private fun scanNumber() {
            if (at(pos) == '0'.code) pos++ else {
                pos++
                while (pos < length && isDigit(at(pos))) pos++
            }
            if (pos < length && at(pos) == '.'.code) {
                pos++
                if (pos < length && isDigit(at(pos))) {
                    pos++
                    while (pos < length && isDigit(at(pos))) pos++
                } else {
                    error = true
                    return
                }
            }
            if (pos < length && (at(pos) == 'E'.code || at(pos) == 'e'.code)) {
                pos++
                if (pos < length && at(pos) == '+'.code || at(pos) == '-'.code) pos++
                if (pos < length && isDigit(at(pos))) {
                    pos++
                    while (pos < length && isDigit(at(pos))) pos++
                } else {
                    error = true
                }
            }
        }

        private fun scanString() {
            while (true) {
                if (pos >= length) {
                    error = true
                    return
                }
                val ch = at(pos)
                if (ch == '"'.code) {
                    pos++
                    return
                }
                if (ch == '\\'.code) {
                    pos++
                    if (pos >= length) {
                        error = true
                        return
                    }
                    when (at(pos++)) {
                        '"'.code, '\\'.code, '/'.code, 'b'.code, 'f'.code, 'n'.code, 'r'.code, 't'.code -> {}
                        'u'.code -> if (!scanHexDigits(4)) error = true
                        else -> error = true
                    }
                    continue
                }
                if (ch in 0..0x1f) {
                    if (isLineBreak(ch)) {
                        error = true
                        return
                    }
                    // Marked as an error, but the string goes on.
                    error = true
                }
                pos++
            }
        }

        /** Whether [count] hex digits follow, read past as far as they go. */
        private fun scanHexDigits(count: Int): Boolean {
            var digits = 0
            while (digits < count) {
                val ch = at(pos)
                if (ch in '0'.code..'9'.code || ch in 'A'.code..'F'.code || ch in 'a'.code..'f'.code) {
                    pos++
                    digits++
                } else break
            }
            return digits >= count
        }

        private fun isUnknownContentCharacter(code: Int): Boolean {
            if (isWhiteSpace(code) || isLineBreak(code)) return false
            return when (code) {
                '}'.code, ']'.code, '{'.code, '['.code, '"'.code, ':'.code, ','.code, '/'.code -> false
                else -> true
            }
        }

        private companion object {
            const val CR = 0x0D
            const val LF = 0x0A
            fun isWhiteSpace(ch: Int) = ch == ' '.code || ch == '\t'.code
            fun isLineBreak(ch: Int) = ch == LF || ch == CR
            fun isDigit(ch: Int) = ch in '0'.code..'9'.code
        }
    }
}
