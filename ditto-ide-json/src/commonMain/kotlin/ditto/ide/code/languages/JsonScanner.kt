// Ported from jsonc-parser (microsoft/node-jsonc-parser: src/impl/scanner.ts), as VS Code 1.144's JSON language server
// reads JSON with it (MIT, Copyright (c) Microsoft Corporation). Notices: ditto/ide/licenses/THIRD-PARTY.txt.
package ditto.ide.code.languages

internal enum class JsonToken { OPEN_BRACE, CLOSE_BRACE, OPEN_BRACKET, CLOSE_BRACKET, COMMA, COLON, NULL, TRUE, FALSE, STRING, NUMBER, LINE_COMMENT, BLOCK_COMMENT, LINE_BREAK, TRIVIA, UNKNOWN, EOF }

/** What went wrong reading a token, as jsonc-parser's JsonScanError names it. */
internal enum class JsonScanError { NONE, UNEXPECTED_END_OF_COMMENT, UNEXPECTED_END_OF_STRING, UNEXPECTED_END_OF_NUMBER, INVALID_UNICODE, INVALID_ESCAPE_CHARACTER, INVALID_CHARACTER }

/**
 * jsonc-parser's scanner, trivia included: each token's kind, where it starts and how long it is, and what went wrong
 * reading it ([scanError]), for JSON's formatter ([JsonFormat]) and its checks ([JsonChecks]).
 */
internal class JsonScanner(val text: CharSequence) {
    private val length = text.length
    private var pos = 0
    var tokenOffset = 0
        private set
    var scanError = JsonScanError.NONE
        private set
    val error: Boolean get() = scanError != JsonScanError.NONE
    val tokenLength: Int get() = pos - tokenOffset

    private fun at(i: Int): Int = if (i < length) text[i].code else -1

    fun scan(): JsonToken {
        scanError = JsonScanError.NONE
        tokenOffset = pos
        if (pos >= length) {
            tokenOffset = length
            return JsonToken.EOF
        }
        var code = at(pos)
        if (isWhiteSpace(code)) {
            do {
                pos++
                code = at(pos)
            } while (isWhiteSpace(code))
            return JsonToken.TRIVIA
        }
        if (isLineBreak(code)) {
            pos++
            if (code == CR && at(pos) == LF) pos++
            return JsonToken.LINE_BREAK
        }
        when (code) {
            '{'.code -> { pos++; return JsonToken.OPEN_BRACE }
            '}'.code -> { pos++; return JsonToken.CLOSE_BRACE }
            '['.code -> { pos++; return JsonToken.OPEN_BRACKET }
            ']'.code -> { pos++; return JsonToken.CLOSE_BRACKET }
            ':'.code -> { pos++; return JsonToken.COLON }
            ','.code -> { pos++; return JsonToken.COMMA }
            '"'.code -> {
                pos++
                scanString()
                return JsonToken.STRING
            }
            '/'.code -> {
                if (at(pos + 1) == '/'.code) {
                    pos += 2
                    while (pos < length && !isLineBreak(at(pos))) pos++
                    return JsonToken.LINE_COMMENT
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
                        scanError = JsonScanError.UNEXPECTED_END_OF_COMMENT
                    }
                    if (pos > length) pos = length
                    return JsonToken.BLOCK_COMMENT
                }
                pos++
                return JsonToken.UNKNOWN
            }
            '-'.code -> {
                pos++
                if (pos == length || !isDigit(at(pos))) return JsonToken.UNKNOWN
                scanNumber()
                return JsonToken.NUMBER
            }
            in '0'.code..'9'.code -> {
                scanNumber()
                return JsonToken.NUMBER
            }
            else -> {
                while (pos < length && isUnknownContentCharacter(code)) {
                    pos++
                    code = at(pos)
                }
                if (tokenOffset != pos) {
                    return when {
                        matches(tokenOffset, pos, "true") -> JsonToken.TRUE
                        matches(tokenOffset, pos, "false") -> JsonToken.FALSE
                        matches(tokenOffset, pos, "null") -> JsonToken.NULL
                        else -> JsonToken.UNKNOWN
                    }
                }
                pos++
                return JsonToken.UNKNOWN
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
                scanError = JsonScanError.UNEXPECTED_END_OF_NUMBER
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
                scanError = JsonScanError.UNEXPECTED_END_OF_NUMBER
            }
        }
    }

    private fun scanString() {
        while (true) {
            if (pos >= length) {
                scanError = JsonScanError.UNEXPECTED_END_OF_STRING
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
                    scanError = JsonScanError.UNEXPECTED_END_OF_STRING
                    return
                }
                when (at(pos++)) {
                    '"'.code, '\\'.code, '/'.code, 'b'.code, 'f'.code, 'n'.code, 'r'.code, 't'.code -> {}
                    'u'.code -> if (!scanHexDigits(4)) scanError = JsonScanError.INVALID_UNICODE
                    else -> scanError = JsonScanError.INVALID_ESCAPE_CHARACTER
                }
                continue
            }
            if (ch in 0..0x1f) {
                if (isLineBreak(ch)) {
                    scanError = JsonScanError.UNEXPECTED_END_OF_STRING
                    return
                }
                // Marked as an error, but the string goes on.
                scanError = JsonScanError.INVALID_CHARACTER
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

    private fun matches(from: Int, to: Int, word: String): Boolean {
        if (to - from != word.length) return false
        for (i in 0 until word.length) if (text[from + i] != word[i]) return false
        return true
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
