package ditto.ide.code.languages

import ditto.ide.code.DefaultKeys
import ditto.ide.code.FoldingProvider
import ditto.ide.code.HighlightKey
import ditto.ide.code.Language
import ditto.ide.code.Lexer
import ditto.ide.code.LineTokens
import ditto.ide.code.kotlin.KotlinDialectFiles

/**
 * Kotlin, coloured as IntelliJ IDEA's Kotlin plugin colours what its lexer reads
 * (`KotlinHighlighter`, read from IntelliJ IDEA 2025.3): hard keywords (`val` and `var` with keys of their own),
 * numbers, strings with their templates and escapes, comments and KDoc with its tags, and each operator and bracket
 * by its kind. Soft keywords (`override`, `data`), declarations, calls and properties are coloured by IntelliJ's
 * analysis of the code, not its lexer. Languages written in Kotlin's grammar under extensions of their own
 * ([ditto.ide.code.kotlin.KotlinDialect], [KotlinDialectFiles]) are read as it is.
 */
object KotlinLanguage : Language("kotlin", "Kotlin", "kt", "kts", "kotl") {
    private val withFound = (super.extensions + LanguageParsers.kotlinDialectExtensions).distinct()

    // Asked anew each time: a program may give its dialects after this language is first read.
    override val extensions: List<String>
        get() = KotlinDialectFiles.all.let { given -> if (given.isEmpty()) withFound else (withFound + given.flatMap { it.extensions }).distinct() }

    override val folding: FoldingProvider? get() = LanguageParsers.kotlinFolding

    val KEYWORD = ditto.ide.code.kotlin.kotlinKeyword
    val VAL_KEYWORD = HighlightKey.of("KOTLIN_KEYWORD_VAL", KEYWORD)
    val VAR_KEYWORD = HighlightKey.of("KOTLIN_KEYWORD_VAR", KEYWORD)
    val NUMBER = HighlightKey.of("KOTLIN_NUMBER", DefaultKeys.NUMBER)
    val STRING = HighlightKey.of("KOTLIN_STRING", DefaultKeys.STRING)
    val STRING_ESCAPE = HighlightKey.of("KOTLIN_STRING_ESCAPE", DefaultKeys.VALID_STRING_ESCAPE)
    val OPERATION_SIGN = HighlightKey.of("KOTLIN_OPERATION_SIGN", DefaultKeys.OPERATION_SIGN)
    val PARENTHESIS = HighlightKey.of("KOTLIN_PARENTHESIS", DefaultKeys.PARENTHESES)
    val BRACES = HighlightKey.of("KOTLIN_BRACES", DefaultKeys.BRACES)
    val BRACKETS = HighlightKey.of("KOTLIN_BRACKETS", DefaultKeys.BRACKETS)
    val COMMA = HighlightKey.of("KOTLIN_COMMA", DefaultKeys.COMMA)
    val SEMICOLON = HighlightKey.of("KOTLIN_SEMICOLON", DefaultKeys.SEMICOLON)
    val COLON = HighlightKey.of("KOTLIN_COLON")
    val DOUBLE_COLON = HighlightKey.of("KOTLIN_DOUBLE_COLON")
    val DOT = HighlightKey.of("KOTLIN_DOT", DefaultKeys.DOT)
    val QUEST = HighlightKey.of("KOTLIN_QUEST")
    val ARROW = HighlightKey.of("KOTLIN_ARROW", PARENTHESIS)
    val LINE_COMMENT = HighlightKey.of("KOTLIN_LINE_COMMENT", DefaultKeys.LINE_COMMENT)
    val BLOCK_COMMENT = HighlightKey.of("KOTLIN_BLOCK_COMMENT", DefaultKeys.BLOCK_COMMENT)
    val DOC_COMMENT = HighlightKey.of("KOTLIN_DOC_COMMENT", DefaultKeys.DOC_COMMENT)
    val KDOC_TAG = HighlightKey.of("KDOC_TAG_NAME", DefaultKeys.DOC_COMMENT_TAG)
    val BAD_CHARACTER = HighlightKey.of("KOTLIN_BAD_CHARACTER", DefaultKeys.BAD_CHARACTER)

    /** A KDoc tag's name, as IntelliJ colours it: the doc comment's colour under the tag's. */
    val DOC_TAG_LAYERED = HighlightKey.layered(DOC_COMMENT, KDOC_TAG)

    /** Kotlin's hard keywords (`KtTokens.KEYWORDS`): those that are never names. */
    val HARD_KEYWORDS = setOf(
        "as", "break", "class", "continue", "do", "else", "false", "for", "fun", "if", "in", "interface", "is", "null", "object",
        "package", "return", "super", "this", "throw", "true", "try", "typealias", "typeof", "val", "var", "when", "while",
    )

    /** Modifier keywords (`KtTokens.MODIFIER_KEYWORDS` that are soft): names unless used as modifiers. */
    val MODIFIERS = setOf(
        "abstract", "actual", "annotation", "companion", "const", "crossinline", "data", "enum", "expect", "external", "final",
        "infix", "inline", "inner", "internal", "lateinit", "noinline", "open", "operator", "out", "override", "private",
        "protected", "public", "reified", "sealed", "suspend", "tailrec", "value", "vararg",
    )

    /** Words a modifier list can be followed by: declarations, accessors, and other modifiers. */
    private val DECLARATIONS = setOf("fun", "val", "var", "class", "interface", "object", "typealias", "constructor", "get", "set", "init")

    /** The lexer's layer of a soft keyword (an identifier, no attributes), with the keyword colour IntelliJ's analysis paints over it. */
    private val IDENTIFIER = HighlightKey.of("KOTLIN_IDENTIFIER_LEXED")
    val SOFT_KEYWORD: HighlightKey = HighlightKey.stacked(IDENTIFIER, KEYWORD)

    /**
     * Whether the name [word], at [start]..[end] of [line], is a soft keyword used as a keyword, as IntelliJ's Kotlin
     * highlighting paints it: a modifier before a declaration or another modifier, `import` starting a line, an
     * annotation's use-site target, `constructor(`, `init {`, `by` in a property or class header, an accessor's
     * `get`/`set`, `where` before a constraint, `catch (` and `finally {`, `out`/`reified` in type parameters, and the
     * parameter modifiers `vararg`, `crossinline`, `noinline`.
     */
    internal fun isSoftKeyword(line: String, start: Int, end: Int, word: String): Boolean {
        var a = end
        while (a < line.length && (line[a] == ' ' || line[a] == '\t')) a++
        val nextChar = line.getOrNull(a)
        var b = a
        while (b < line.length && (line[b] == '_' || line[b].isLetterOrDigit())) b++
        val next = line.substring(a, b)
        var p = start - 1
        while (p >= 0 && (line[p] == ' ' || line[p] == '\t')) p--
        val prevChar = line.getOrNull(p)
        val first = p < 0
        // Words before this one on the line, as far as they are all modifiers.
        val before = line.substring(0, start).trim().split(WHITESPACE).filter { it.isNotEmpty() }
        val afterModifiers = before.isNotEmpty() && before.all { it in MODIFIERS || it.startsWith("@") }
        if (prevChar == '@' && nextChar == ':') return word in setOf("file", "field", "property", "get", "set", "receiver", "param", "setparam", "delegate")
        return when (word) {
            "import" -> first && next.isNotEmpty()
            "constructor" -> nextChar == '('
            "init" -> first && nextChar == '{'
            "catch" -> nextChar == '(' && (first || prevChar == '}')
            "finally" -> nextChar == '{' && (first || prevChar == '}')
            "get", "set" -> (first || afterModifiers) && (nextChar == null || nextChar == '(' || nextChar == '=' || nextChar == '{')
            "where" -> next.isNotEmpty() && line.indexOf(':', b) > b && line.substring(b).trimStart().startsWith(":")
            "by" -> next.isNotEmpty() || nextChar == '(' || nextChar == '{'
            "out", "reified" -> (prevChar == '<' || prevChar == ',') && next.isNotEmpty()
            "vararg", "crossinline", "noinline" -> next.isNotEmpty() && line.substring(b).trimStart().startsWith(":")
            in MODIFIERS -> next in MODIFIERS || next in DECLARATIONS || nextChar == '@' || (word == "suspend" && nextChar == '(')
            else -> false
        }.let { keyword ->
            // `by` delegates only in a property or class header, never as a name.
            if (word == "by" && keyword) {
                val head = line.substring(0, start)
                (PROPERTY_NAMED.containsMatchIn(head) && !PROPERTY_UNNAMED.containsMatchIn(head)) || CLASS_HEADER.containsMatchIn(head)
            } else keyword
        }
    }

    private val WHITESPACE = Regex("""\s+""")
    private val PROPERTY_NAMED = Regex("""\b(val|var)\s+\S""")
    private val PROPERTY_UNNAMED = Regex("""\b(val|var)\s*$""")
    private val CLASS_HEADER = Regex("""^\s*(\w+\s+)*(class|object)\b.*:""")

    override fun lexer(): Lexer = KotlinLexer

    override val quotes: String = "\"'"
}

/**
 * Kotlin read line by line. A state is what the line before left open: block comments (nested, as Kotlin nests them,
 * KDoc or not), a raw string, and the template expressions inside strings, each with how deep its braces go.
 */
private object KotlinLexer : Lexer {
    /** What is open where a line ends: the innermost last. */
    data class State(val modes: List<Mode>)

    sealed interface Mode
    data class Comment(val depth: Int, val doc: Boolean) : Mode
    data object RawString : Mode
    /** Code inside `${…}` in a string, [braces] deep in braces of its own. */
    data class Template(val braces: Int) : Mode

    private val BLOCK_COMMENT_1 = State(listOf(Comment(1, false)))
    private val DOC_COMMENT_1 = State(listOf(Comment(1, true)))
    private val RAW_STRING = State(listOf(RawString))

    override val start: Any = State(emptyList())
    // Keeps nothing but its locals: a long line may be read on a thread of its own.
    override val concurrent: Boolean get() = true

    override fun line(line: String, state: Any, out: LineTokens): Any {
        val prev = state as State
        var modes: ArrayList<Mode>? = if (prev.modes.isEmpty()) null else ArrayList(prev.modes)
        var i = 0
        val n = line.length
        while (i < n) {
            when (val mode = modes?.lastOrNull()) {
                is Comment -> {
                    i = comment(line, i, modes, mode, out)
                    continue
                }
                RawString -> {
                    i = rawString(line, i, modes, out)
                    continue
                }
                else -> {}
            }
            val c = line[i]
            when {
                c == ' ' || c == '\t' -> i++
                c == '/' && line.startsWith("//", i) -> {
                    out.add(i, n, KotlinLanguage.LINE_COMMENT)
                    i = n
                }
                c == '#' && i == 0 && line.startsWith("#!") && (modes == null || modes.isEmpty()) -> {
                    out.add(i, n, KotlinLanguage.LINE_COMMENT)
                    i = n
                }
                c == '/' && line.startsWith("/*", i) -> {
                    val doc = line.startsWith("/**", i) && !line.startsWith("/**/", i)
                    val mode = Comment(1, doc)
                    (modes ?: ArrayList<Mode>(2).also { modes = it }) += mode
                    val key = if (doc) KotlinLanguage.DOC_COMMENT else KotlinLanguage.BLOCK_COMMENT
                    out.add(i, i + 2 + if (doc) 1 else 0, key)
                    i += 2 + if (doc) 1 else 0
                }
                c == '"' && line.startsWith("\"\"\"", i) -> {
                    out.add(i, i + 3, KotlinLanguage.STRING)
                    i += 3
                    (modes ?: ArrayList<Mode>(2).also { modes = it }) += RawString
                }
                c == '"' -> i = string(line, i, out) {
                    (modes ?: ArrayList<Mode>(2).also { modes = it }) += Template(0)
                }
                c == '\'' -> i = character(line, i, out)
                c.isDigit() || (c == '.' && i + 1 < n && line[i + 1].isDigit() && (i == 0 || line[i - 1] != '.')) -> i = number(line, i, out)
                c == '`' -> {
                    val close = line.indexOf('`', i + 1)
                    i = if (close < 0) n else close + 1
                }
                isNameStart(c) -> {
                    var j = i + 1
                    while (j < n && isNamePart(line[j])) j++
                    val word = line.substring(i, j)
                    // `as?`, `!in` and `!is` are keywords of their own.
                    if (word == "as" && j < n && line[j] == '?') {
                        out.add(i, j + 1, KotlinLanguage.KEYWORD)
                        i = j + 1
                    } else {
                        when (word) {
                            "val" -> out.add(i, j, KotlinLanguage.VAL_KEYWORD)
                            "var" -> out.add(i, j, KotlinLanguage.VAR_KEYWORD)
                            in KotlinLanguage.HARD_KEYWORDS -> out.add(i, j, KotlinLanguage.KEYWORD)
                            else -> if (KotlinLanguage.isSoftKeyword(line, i, j, word)) out.add(i, j, KotlinLanguage.SOFT_KEYWORD)
                        }
                        i = j
                    }
                }
                c == '{' -> {
                    val list = modes
                    if (list != null) {
                        (list.lastOrNull() as? Template)?.let { list[list.lastIndex] = Template(it.braces + 1) }
                    }
                    out.add(i, i + 1, KotlinLanguage.BRACES)
                    i++
                }
                c == '}' -> {
                    val list = modes
                    val template = list?.lastOrNull() as? Template
                    if (template != null && template.braces == 0) {
                        // The template's end, back in the string around it.
                        list.removeAt(list.lastIndex)
                        out.add(i, i + 1, KotlinLanguage.STRING_ESCAPE)
                        i++
                        if (list.lastOrNull() != RawString) i = stringBody(line, i, out) { list += Template(0) }
                    } else {
                        if (template != null) list[list.lastIndex] = Template(template.braces - 1)
                        out.add(i, i + 1, KotlinLanguage.BRACES)
                        i++
                    }
                }
                else -> i = operator(line, i, out)
            }
        }
        val list = modes
        if (list == null || list.isEmpty()) return start
        if (list == prev.modes) return prev
        if (list.size == 1) {
            when (val only = list[0]) {
                RawString -> return RAW_STRING
                is Comment -> if (only.depth == 1) return if (only.doc) DOC_COMMENT_1 else BLOCK_COMMENT_1
                else -> {}
            }
        }
        return State(list)
    }

    /** A regular string from its opening quote, its templates and escapes coloured as theirs. */
    private inline fun string(line: String, from: Int, out: LineTokens, onTemplate: () -> Unit): Int {
        out.add(from, from + 1, KotlinLanguage.STRING)
        return stringBody(line, from + 1, out, onTemplate)
    }

    /** The rest of a regular string from [from]: to its closing quote, a template's start, or the line's end. */
    private inline fun stringBody(line: String, from: Int, out: LineTokens, onTemplate: () -> Unit): Int {
        var i = from
        val n = line.length
        var run = i
        while (i < n) {
            val c = line[i]
            when {
                c == '"' -> {
                    out.add(run, i + 1, KotlinLanguage.STRING)
                    return i + 1
                }
                c == '\\' -> {
                    out.add(run, i, KotlinLanguage.STRING)
                    val end = escapeEnd(line, i)
                    out.add(i, end, KotlinLanguage.STRING_ESCAPE)
                    i = end
                    run = i
                }
                c == '$' && i + 1 < n && line[i + 1] == '{' -> {
                    out.add(run, i, KotlinLanguage.STRING)
                    out.add(i, i + 2, KotlinLanguage.STRING_ESCAPE)
                    onTemplate()
                    return i + 2
                }
                c == '$' && i + 1 < n && (isNameStart(line[i + 1]) || line[i + 1] == '`') -> {
                    out.add(run, i, KotlinLanguage.STRING)
                    out.add(i, i + 1, KotlinLanguage.STRING_ESCAPE)
                    i = shortTemplate(line, i + 1, out)
                    run = i
                }
                else -> i++
            }
        }
        out.add(run, n, KotlinLanguage.STRING)
        return n
    }

    /** A raw string's text from [from], to its closing quotes, a template, or the line's end. */
    private fun rawString(line: String, from: Int, modes: MutableList<Mode>, out: LineTokens): Int {
        var i = from
        val n = line.length
        var run = i
        while (i < n) {
            val c = line[i]
            when {
                c == '"' && line.startsWith("\"\"\"", i) -> {
                    // Quotes beyond the three that close it belong to the string, as Kotlin reads `""""`.
                    var end = i + 3
                    while (end < n && line[end] == '"') end++
                    out.add(run, end, KotlinLanguage.STRING)
                    modes.removeAt(modes.lastIndex)
                    return end
                }
                c == '$' && i + 1 < n && line[i + 1] == '{' -> {
                    out.add(run, i, KotlinLanguage.STRING)
                    out.add(i, i + 2, KotlinLanguage.STRING_ESCAPE)
                    modes += Template(0)
                    return i + 2
                }
                c == '$' && i + 1 < n && (isNameStart(line[i + 1]) || line[i + 1] == '`') -> {
                    out.add(run, i, KotlinLanguage.STRING)
                    out.add(i, i + 1, KotlinLanguage.STRING_ESCAPE)
                    i = shortTemplate(line, i + 1, out)
                    run = i
                }
                else -> i++
            }
        }
        out.add(run, n, KotlinLanguage.STRING)
        return n
    }

    /** `$name` in a string: the name, a keyword's colour where it is one (`$this`). */
    private fun shortTemplate(line: String, from: Int, out: LineTokens): Int {
        if (line[from] == '`') {
            val close = line.indexOf('`', from + 1)
            return if (close < 0) line.length else close + 1
        }
        var j = from + 1
        while (j < line.length && isNamePart(line[j])) j++
        if (line.substring(from, j) in KotlinLanguage.HARD_KEYWORDS) out.add(from, j, KotlinLanguage.KEYWORD)
        return j
    }

    private fun escapeEnd(line: String, at: Int): Int {
        if (at + 1 >= line.length) return line.length
        if (line[at + 1] == 'u') {
            var j = at + 2
            while (j < line.length && j < at + 6 && line[j].isLetterOrDigit()) j++
            return j
        }
        return at + 2
    }

    /**
     * A character literal: a string's colour, but for an escape in it, which IntelliJ's highlighting lexer splits out
     * as a token of its own and gives no colour.
     */
    private fun character(line: String, from: Int, out: LineTokens): Int {
        var j = from + 1
        var run = from
        while (j < line.length && line[j] != '\'') {
            if (line[j] == '\\') {
                out.add(run, j, KotlinLanguage.STRING)
                j = escapeEnd(line, j)
                run = j
            } else {
                j++
            }
        }
        val end = minOf(line.length, j + 1)
        out.add(run, end, KotlinLanguage.STRING)
        return end
    }

    private fun number(line: String, from: Int, out: LineTokens): Int {
        val n = line.length
        var j = from
        if (line.startsWith("0x", from) || line.startsWith("0X", from) || line.startsWith("0b", from) || line.startsWith("0B", from)) {
            j += 2
            while (j < n && (line[j].isLetterOrDigit() || line[j] == '_')) j++
            out.add(from, j, KotlinLanguage.NUMBER)
            return j
        }
        while (j < n && (line[j].isDigit() || line[j] == '_')) j++
        // A dot followed by a digit continues the number; `1..2` and `1.foo` do not.
        if (j + 1 < n && line[j] == '.' && line[j + 1].isDigit()) {
            j++
            while (j < n && (line[j].isDigit() || line[j] == '_')) j++
        }
        if (j < n && (line[j] == 'e' || line[j] == 'E')) {
            var k = j + 1
            if (k < n && (line[k] == '+' || line[k] == '-')) k++
            if (k < n && line[k].isDigit()) {
                j = k
                while (j < n && (line[j].isDigit() || line[j] == '_')) j++
            }
        }
        while (j < n && line[j] in "fFdDlLuU") j++
        out.add(from, j, KotlinLanguage.NUMBER)
        return j
    }

    /** A comment's text from [from] in [mode]: nested comments open and close; KDoc tags stand out. */
    private fun comment(line: String, from: Int, modes: MutableList<Mode>, mode: Comment, out: LineTokens): Int {
        val key = if (mode.doc) KotlinLanguage.DOC_COMMENT else KotlinLanguage.BLOCK_COMMENT
        var depth = mode.depth
        var i = from
        val n = line.length
        var run = i
        while (i < n) {
            when {
                line.startsWith("*/", i) -> {
                    depth--
                    i += 2
                    if (depth == 0) {
                        out.add(run, i, key)
                        modes.removeAt(modes.lastIndex)
                        return i
                    }
                }
                line.startsWith("/*", i) -> {
                    depth++
                    i += 2
                }
                mode.doc && line[i] == '@' && (i == 0 || !isNamePart(line[i - 1])) && i + 1 < n && isNameStart(line[i + 1]) -> {
                    out.add(run, i, key)
                    var j = i + 1
                    while (j < n && isNamePart(line[j])) j++
                    out.add(i, j, KotlinLanguage.DOC_TAG_LAYERED)
                    i = j
                    run = i
                }
                else -> i++
            }
        }
        out.add(run, n, key)
        if (depth != mode.depth) modes[modes.lastIndex] = Comment(depth, mode.doc)
        return n
    }

    /** An operator or punctuation, by Kotlin's longest token at [from], coloured by its kind. */
    private fun operator(line: String, from: Int, out: LineTokens): Int {
        for (op in OPERATORS) {
            if (line.startsWith(op, from)) {
                val key = when (op) {
                    "(", ")" -> KotlinLanguage.PARENTHESIS
                    "[", "]" -> KotlinLanguage.BRACKETS
                    "," -> KotlinLanguage.COMMA
                    ";" -> KotlinLanguage.SEMICOLON
                    ":" -> KotlinLanguage.COLON
                    "::" -> KotlinLanguage.DOUBLE_COLON
                    "?" -> KotlinLanguage.QUEST
                    "." -> KotlinLanguage.DOT
                    "->" -> KotlinLanguage.ARROW
                    // `&` (a definitely non-null type's) and `@` have no colour of their own.
                    "@", "&" -> null
                    "!in", "!is" -> KotlinLanguage.KEYWORD
                    else -> KotlinLanguage.OPERATION_SIGN
                }
                if (key != null) {
                    // `!in` and `!is` are keywords only before a word's end.
                    if ((op == "!in" || op == "!is") && from + 3 < line.length && isNamePart(line[from + 3])) continue
                    out.add(from, from + op.length, key)
                }
                return from + op.length
            }
        }
        out.add(from, from + 1, KotlinLanguage.BAD_CHARACTER)
        return from + 1
    }

    /** Kotlin's operators and punctuation, longest first, as its lexer takes the longest. */
    private val OPERATORS = listOf(
        "!==", "===", "..<", "!in", "!is",
        "++", "--", "&&", "||", "==", "!=", "<=", ">=", "+=", "-=", "*=", "/=", "%=", "?.", "?:", "!!", "..", "::", "->",
        "+", "-", "*", "/", "%", "=", "<", ">", "!", "?", ":", ".", ",", ";", "(", ")", "[", "]", "@", "&",
    )
}

/** Whether [c] may begin a Kotlin name: a letter or `_`, as Kotlin's lexer reads names (never `$`). */
private fun isNameStart(c: Char) = c == '_' || c.isLetter()

/** Whether [c] may go on a Kotlin name. */
private fun isNamePart(c: Char) = c == '_' || c.isLetterOrDigit()
