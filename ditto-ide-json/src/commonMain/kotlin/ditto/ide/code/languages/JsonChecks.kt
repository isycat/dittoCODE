// Ported from vscode-json-languageservice 5.4.4 (microsoft/vscode-json-languageservice: src/parser/jsonParser.ts `parse`,
// src/services/jsonValidation.ts), as VS Code's JSON language server checks a document with it (MIT, Copyright (c)
// Microsoft Corporation). Notices: ditto/ide/licenses/THIRD-PARTY.txt.
package ditto.ide.code.languages

/**
 * JSON's problems, as VS Code's JSON language server finds them without a schema: what cannot be read (a missing comma,
 * colon, value or closing bracket, a bad string or number), a trailing comma, a key given twice (a warning), and in JSON
 * itself, not JSON with comments, each comment. With comments ([comments]: the files [allowsComments] names), a trailing comma
 * is a warning and comments are allowed, as VS Code's `jsonc` has them.
 */
object JsonChecks {
    /** One problem: the text it is about, from [start] to [end], what it says, and whether it is an error or a warning. */
    class Problem(val start: Int, val end: Int, val message: String, val error: Boolean = true)

    /**
     * Whether the file at [path] is JSON with comments, as VS Code reads it: the `jsonc` (and `snippets`) associations of
     * its json, configuration-editing and typescript-basics extensions (VS Code 1.107).
     */
    fun allowsComments(path: String): Boolean {
        val full = path.replace('\\', '/')
        val name = full.substringAfterLast('/')
        val lower = name.lowercase()
        if (commentEndings.any { lower.endsWith(it) }) return true
        if (name in commentNames) return true
        if (commentPatterns.matches(name)) return true
        val dir = full.substringBeforeLast('/', "")
        return dir.endsWith(".github/hooks") || dir.endsWith("User/snippets") || profileSnippets.matches(dir)
    }

    private val commentPatterns = Regex("(tsconfig|jsconfig)[.-].*\\.json|snippets.*\\.json")
    private val profileSnippets = Regex(".*/User/profiles/[^/]+/snippets")

    private val commentEndings = listOf(
        ".jsonc", ".eslintrc", ".eslintrc.json", ".jsfmtrc", ".jshintrc", ".swcrc", ".hintrc", ".babelrc", ".toolset.jsonc",
        ".code-workspace", "language-configuration.json", "icon-theme.json", "color-theme.json", ".code-snippets",
    )

    private val commentNames = setOf(
        "babel.config.json", "bun.lock", ".babelrc.json", ".ember-cli", "typedoc.json",
        "settings.json", "launch.json", "tasks.json", "mcp.json", "keybindings.json", "extensions.json", "argv.json", "profiles.json",
        "devcontainer.json", ".devcontainer.json", "tsconfig.json", "jsconfig.json",
    )

    /** [text]'s problems, in the order they are read; [comments] where it is JSON with comments. */
    fun problems(text: CharSequence, comments: Boolean = false): List<Problem> {
        val parser = Parser(text)
        try {
            parser.parse()
        } catch (_: TooDeep) {
            // Past [MAX_DEPTH] nested arrays and objects the rest is not read: what was found before it stands.
        }
        val found = ArrayList<Problem>()
        for (problem in parser.problems) {
            found += if (problem.trailingComma && comments) Problem(problem.start, problem.end, problem.message, error = false) else problem.problem
        }
        if (!comments) for ((start, end) in parser.comments) found += Problem(start, end, "Comments are not permitted in JSON.")
        return found
    }

    /** Nesting no real file reaches; reading deeper could overflow the thread's stack, natively 512 KB on macOS, which 650 levels fill. */
    private const val MAX_DEPTH = 256
    /** Objects with fewer keys scan their LIFO key slice linearly with zero allocations; larger ones promote to a primitive hash table. */
    private const val LINEAR_KEY_LIMIT = 16

    private class TooDeep : RuntimeException()

    private class Found(val problem: Problem, val trailingComma: Boolean = false) {
        val start get() = problem.start
        val end get() = problem.end
        val message get() = problem.message
    }

    private val ARRAY_UNTIL = setOf(JsonToken.CLOSE_BRACKET, JsonToken.COMMA)
    private val OBJECT_UNTIL = setOf(JsonToken.CLOSE_BRACE, JsonToken.COMMA)

    private class Parser(private val text: CharSequence) {
        private val scanner = JsonScanner(text)
        private var token = JsonToken.EOF
        val problems = ArrayList<Found>()
        val comments = ArrayList<Pair<Int, Int>>()
        private var lastProblemOffset = -1

        fun parse() {
            if (scanNext() == JsonToken.EOF) return
            if (!parseValue()) error("Expected a JSON object, array or literal.")
            else if (token != JsonToken.EOF) error("End of file expected.")
        }

        private fun scanNext(): JsonToken {
            while (true) {
                token = scanner.scan()
                checkScanError()
                when (token) {
                    JsonToken.LINE_COMMENT, JsonToken.BLOCK_COMMENT -> comments += scanner.tokenOffset to scanner.tokenOffset + scanner.tokenLength
                    JsonToken.TRIVIA, JsonToken.LINE_BREAK -> {}
                    else -> return token
                }
            }
        }

        private fun errorAt(message: String, start: Int, end: Int, error: Boolean = true, trailingComma: Boolean = false) {
            if (problems.isEmpty() || start != lastProblemOffset) {
                problems += Found(Problem(start, end, message, error), trailingComma)
                lastProblemOffset = start
            }
        }

        /** A problem at the token read, or just after what came before it where that is nothing; then skips past [after] or up to [until]. */
        private fun error(message: String, after: Set<JsonToken> = emptySet(), until: Set<JsonToken> = emptySet()) {
            var start = scanner.tokenOffset
            var end = scanner.tokenOffset + scanner.tokenLength
            if (start == end && start > 0) {
                start--
                while (start > 0 && text[start].isWhitespace()) start--
                end = start + 1
            }
            errorAt(message, start, end)
            if (after.isNotEmpty() || until.isNotEmpty()) {
                while (token != JsonToken.EOF) {
                    if (token in after) {
                        scanNext()
                        break
                    } else if (token in until) break
                    scanNext()
                }
            }
        }

        private fun checkScanError() {
            when (scanner.scanError) {
                JsonScanError.INVALID_UNICODE -> error("Invalid unicode sequence in string.")
                JsonScanError.INVALID_ESCAPE_CHARACTER -> error("Invalid escape character in string.")
                JsonScanError.UNEXPECTED_END_OF_NUMBER -> error("Unexpected end of number.")
                JsonScanError.UNEXPECTED_END_OF_COMMENT -> error("Unexpected end of comment.")
                JsonScanError.UNEXPECTED_END_OF_STRING -> error("Unexpected end of string.")
                JsonScanError.INVALID_CHARACTER -> error("Invalid characters in string. Control characters must be escaped.")
                JsonScanError.NONE -> {}
            }
        }

        private fun parseArray(): Boolean {
            if (token != JsonToken.OPEN_BRACKET) return false
            scanNext()
            var needsComma = false
            while (token != JsonToken.CLOSE_BRACKET && token != JsonToken.EOF) {
                if (token == JsonToken.COMMA) {
                    if (!needsComma) error("Value expected")
                    val comma = scanner.tokenOffset
                    scanNext()
                    if (token == JsonToken.CLOSE_BRACKET) {
                        if (needsComma) errorAt("Trailing comma", comma, comma + 1, trailingComma = true)
                        continue
                    }
                } else if (needsComma) {
                    error("Expected comma")
                }
                if (!parseValue()) error("Value expected", until = ARRAY_UNTIL)
                needsComma = true
            }
            if (token != JsonToken.CLOSE_BRACKET) {
                error("Expected comma or closing bracket")
                return true
            }
            scanNext()
            return true
        }

        // LIFO stack of keys for open objects (avoiding per-object HashMap/IntArray/String allocations on huge files).
        private var keyStarts = IntArray(64)
        private var keyEnds = IntArray(64)
        private var keyInnerStarts = IntArray(64)
        private var keyInnerEnds = IntArray(64)
        private var keyHashes = IntArray(64)
        private var keyReported = BooleanArray(64)
        private var keyCount = 0
        private val escapedKeys = ArrayList<String>()
        private val objectTables = arrayOfNulls<IntArray>(MAX_DEPTH + 1)
        private val objectTableCounts = IntArray(MAX_DEPTH + 1)

        /** A property: its key, colon and value; false where no key starts here. */
        private fun parseProperty(base: Int, objectDepth: Int): Boolean {
            val keyStart = scanner.tokenOffset
            val keyEnd: Int
            val innerStart: Int
            val innerEnd: Int
            val hash: Int
            val escaped: String?
            val isCommentKey: Boolean
            if (token == JsonToken.STRING) {
                keyEnd = (keyStart + scanner.tokenLength).coerceAtMost(text.length)
                val start = keyStart + 1
                val inner = if (keyEnd - keyStart >= 2 && text[keyEnd - 1] == '"') keyEnd - 1 else keyEnd
                var escape = -1
                var h = 0
                for (i in start until inner) {
                    val c = text[i]
                    if (c == '\\') {
                        escape = i
                        break
                    }
                    h = 31 * h + c.code
                }
                if (escape < 0) {
                    innerStart = start
                    innerEnd = inner
                    hash = h
                    escaped = null
                    isCommentKey = inner - start == 2 && text[start] == '/' && text[start + 1] == '/'
                } else {
                    val decoded = unescape(start, inner, escape)
                    innerStart = -1
                    innerEnd = -1
                    hash = hashString(decoded)
                    escaped = decoded
                    isCommentKey = decoded == "//"
                }
                scanNext()
            } else if (token == JsonToken.UNKNOWN) {
                error("Property keys must be doublequoted")
                keyEnd = (keyStart + scanner.tokenLength).coerceAtMost(text.length)
                innerStart = keyStart
                innerEnd = keyEnd
                var h = 0
                for (i in innerStart until innerEnd) h = 31 * h + text[i].code
                hash = h
                escaped = null
                isCommentKey = innerEnd - innerStart == 2 && text[innerStart] == '/' && text[innerStart + 1] == '/'
                scanNext()
            } else return false
            // For JSON that has no comments, "//" is the usual key for one: given many times, it is no duplicate.
            if (!isCommentKey) recordKey(base, objectDepth, keyStart, keyEnd, innerStart, innerEnd, hash, escaped)
            if (token == JsonToken.COLON) {
                scanNext()
            } else {
                error("Colon expected")
                // A string on a later line is the next property's key, not this one's value.
                if (token == JsonToken.STRING && lineBreakBetween(keyEnd, scanner.tokenOffset)) return true
            }
            if (!parseValue()) error("Value expected", until = OBJECT_UNTIL)
            return true
        }

        private fun recordKey(
            base: Int, objectDepth: Int, keyStart: Int, keyEnd: Int, innerStart: Int, innerEnd: Int, hash: Int, escaped: String?,
        ) {
            val table = objectTables[objectDepth]
            if (table == null) {
                for (i in base until keyCount) {
                    if (keyHashes[i] == hash && keyMatches(i, innerStart, innerEnd, escaped)) {
                        reportDuplicate(i, keyStart, keyEnd)
                        return
                    }
                }
                pushKey(keyStart, keyEnd, innerStart, innerEnd, hash, escaped)
                if (keyCount - base >= LINEAR_KEY_LIMIT) promoteKeyTable(base, objectDepth)
                return
            }
            val mask = table.size - 1
            var slot = hash and mask
            while (true) {
                val entry = table[slot]
                if (entry == 0) {
                    val index = pushKey(keyStart, keyEnd, innerStart, innerEnd, hash, escaped)
                    table[slot] = index + 1
                    val count = ++objectTableCounts[objectDepth]
                    if (count * 2 >= table.size) rehashKeyTable(base, objectDepth, table.size * 2)
                    return
                }
                val i = entry - 1
                if (keyHashes[i] == hash && keyMatches(i, innerStart, innerEnd, escaped)) {
                    reportDuplicate(i, keyStart, keyEnd)
                    return
                }
                slot = (slot + 1) and mask
            }
        }

        private fun reportDuplicate(firstIndex: Int, keyStart: Int, keyEnd: Int) {
            errorAt("Duplicate object key", keyStart, keyEnd, error = false)
            if (!keyReported[firstIndex]) {
                errorAt("Duplicate object key", keyStarts[firstIndex], keyEnds[firstIndex], error = false)
                keyReported[firstIndex] = true
            }
        }

        private fun pushKey(keyStart: Int, keyEnd: Int, innerStart: Int, innerEnd: Int, hash: Int, escaped: String?): Int {
            val index = keyCount++
            if (index >= keyStarts.size) {
                val grown = keyStarts.size * 2
                keyStarts = keyStarts.copyOf(grown)
                keyEnds = keyEnds.copyOf(grown)
                keyInnerStarts = keyInnerStarts.copyOf(grown)
                keyInnerEnds = keyInnerEnds.copyOf(grown)
                keyHashes = keyHashes.copyOf(grown)
                keyReported = keyReported.copyOf(grown)
            }
            keyStarts[index] = keyStart
            keyEnds[index] = keyEnd
            if (escaped == null) {
                keyInnerStarts[index] = innerStart
                keyInnerEnds[index] = innerEnd
            } else {
                keyInnerStarts[index] = -1
                keyInnerEnds[index] = escapedKeys.size
                escapedKeys += escaped
            }
            keyHashes[index] = hash
            keyReported[index] = false
            return index
        }

        private fun promoteKeyTable(base: Int, objectDepth: Int) {
            objectTableCounts[objectDepth] = keyCount - base
            rehashKeyTable(base, objectDepth, 64)
        }

        private fun rehashKeyTable(base: Int, objectDepth: Int, size: Int) {
            val table = IntArray(size)
            val mask = size - 1
            for (i in base until keyCount) {
                var slot = keyHashes[i] and mask
                while (table[slot] != 0) slot = (slot + 1) and mask
                table[slot] = i + 1
            }
            objectTables[objectDepth] = table
        }

        private fun keyMatches(index: Int, innerStart: Int, innerEnd: Int, escaped: String?): Boolean {
            val existingStart = keyInnerStarts[index]
            if (escaped == null) {
                val len = innerEnd - innerStart
                if (existingStart >= 0) {
                    if (keyInnerEnds[index] - existingStart != len) return false
                    for (k in 0 until len) if (text[existingStart + k] != text[innerStart + k]) return false
                    return true
                }
                val s = escapedKeys[keyInnerEnds[index]]
                if (s.length != len) return false
                for (k in 0 until len) if (s[k] != text[innerStart + k]) return false
                return true
            }
            if (existingStart >= 0) {
                val len = keyInnerEnds[index] - existingStart
                if (escaped.length != len) return false
                for (k in 0 until len) if (escaped[k] != text[existingStart + k]) return false
                return true
            }
            return escaped == escapedKeys[keyInnerEnds[index]]
        }

        private fun hashString(s: String): Int {
            var h = 0
            for (i in 0 until s.length) h = 31 * h + s[i].code
            return h
        }

        private fun parseObject(): Boolean {
            if (token != JsonToken.OPEN_BRACE) return false
            val base = keyCount
            val escBase = escapedKeys.size
            val objectDepth = depth
            try {
                scanNext()
                var needsComma = false
                while (token != JsonToken.CLOSE_BRACE && token != JsonToken.EOF) {
                    if (token == JsonToken.COMMA) {
                        if (!needsComma) error("Property expected")
                        val comma = scanner.tokenOffset
                        scanNext()
                        if (token == JsonToken.CLOSE_BRACE) {
                            if (needsComma) errorAt("Trailing comma", comma, comma + 1, trailingComma = true)
                            continue
                        }
                    } else if (needsComma) {
                        error("Expected comma")
                    }
                    if (!parseProperty(base, objectDepth)) error("Property expected", until = OBJECT_UNTIL)
                    needsComma = true
                }
                if (token != JsonToken.CLOSE_BRACE) {
                    error("Expected comma or closing brace")
                    return true
                }
                scanNext()
                return true
            } finally {
                keyCount = base
                while (escapedKeys.size > escBase) escapedKeys.removeAt(escapedKeys.lastIndex)
                objectTables[objectDepth] = null
                objectTableCounts[objectDepth] = 0
            }
        }

        private var depth = 0

        private fun parseValue(): Boolean {
            if (token == JsonToken.OPEN_BRACKET || token == JsonToken.OPEN_BRACE) {
                if (++depth > MAX_DEPTH) throw TooDeep()
                try {
                    return parseArray() || parseObject()
                } finally {
                    depth--
                }
            }
            return when (token) {
                JsonToken.STRING, JsonToken.NUMBER, JsonToken.NULL, JsonToken.TRUE, JsonToken.FALSE -> { scanNext(); true }
                else -> false
            }
        }

        private fun lineBreakBetween(start: Int, end: Int): Boolean {
            for (i in start until end.coerceAtMost(text.length)) if (text[i] == '\n' || text[i] == '\r') return true
            return false
        }

        /** Decodes a string token's inner content from [start] to [inner] starting at its first backslash [escape]. */
        private fun unescape(start: Int, inner: Int, escape: Int): String {
            val out = StringBuilder(inner - start)
            out.append(text, start, escape)
            var i = escape
            while (i < inner) {
                val c = text[i]
                if (c == '\\' && i + 1 < inner) {
                    when (val e = text[i + 1]) {
                        'b' -> out.append('\b')
                        'f' -> out.append('\u000C')
                        'n' -> out.append('\n')
                        'r' -> out.append('\r')
                        't' -> out.append('\t')
                        'u' -> if (i + 6 <= inner) {
                            val code = hex4(i + 2)
                            if (code >= 0) {
                                out.append(code.toChar())
                                i += 4
                            }
                        }
                        else -> out.append(e)
                    }
                    i += 2
                } else {
                    out.append(c)
                    i++
                }
            }
            return out.toString()
        }

        private fun hex4(from: Int): Int {
            var value = 0
            for (i in 0 until 4) {
                val c = text[from + i]
                val digit = when (c) {
                    in '0'..'9' -> c - '0'
                    in 'a'..'f' -> c - 'a' + 10
                    in 'A'..'F' -> c - 'A' + 10
                    else -> return -1
                }
                value = (value shl 4) or digit
            }
            return value
        }
    }
}
