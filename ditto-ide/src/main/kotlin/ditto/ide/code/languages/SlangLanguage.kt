package ditto.ide.code.languages

import ditto.ide.SlangSyntax
import ditto.ide.code.DefaultKeys
import ditto.ide.code.HighlightKey
import ditto.ide.code.Language
import ditto.ide.code.Lexer
import ditto.ide.code.LineTokens

/**
 * Slang, the engine's shader language: comments, strings, numbers, attributes (`[shader("vertex")]`, `[Color]`),
 * preprocessor lines, keywords and the language's own types, as [SlangSyntax] knows them. No JetBrains IDE knows Slang,
 * so its kinds fall back to the general ones: a JetBrains scheme colours it as it colours any C-like language.
 */
object SlangLanguage : Language("slang", "Slang", "slang") {
    /**
     * From its code, as clangd folds C-family code ([ClangdFolding]): no tool folds Slang from its code (its own language
     * server folds nothing, so VS Code folds it by indentation), and clangd is the C-family's own; folded as VS Code folds
     * a provider's ranges.
     */
    override val folding: ditto.ide.code.FoldingProvider = ditto.ide.code.ProviderFolding { ClangdFolding.lineFolds(it) }
    override val structure: ditto.ide.structure.StructureProvider get() = ditto.ide.structure.SlangStructure

    val KEYWORD = HighlightKey.of("SLANG_KEYWORD", DefaultKeys.KEYWORD)
    val TYPE = HighlightKey.of("SLANG_BUILTIN_TYPE", DefaultKeys.KEYWORD)
    val NUMBER = HighlightKey.of("SLANG_NUMBER", DefaultKeys.NUMBER)
    val STRING = HighlightKey.of("SLANG_STRING", DefaultKeys.STRING)
    val LINE_COMMENT = HighlightKey.of("SLANG_LINE_COMMENT", DefaultKeys.LINE_COMMENT)
    val BLOCK_COMMENT = HighlightKey.of("SLANG_BLOCK_COMMENT", DefaultKeys.BLOCK_COMMENT)
    val ATTRIBUTE = HighlightKey.of("SLANG_ATTRIBUTE", DefaultKeys.METADATA)
    val PREPROCESSOR = HighlightKey.of("SLANG_PREPROCESSOR", DefaultKeys.METADATA)

    override fun lexer(): Lexer = SlangLexer
}

/** Slang read line by line. A state says what the line before left open: nothing, a block comment, or a directive. */
private object SlangLexer : Lexer {
    private const val CODE = 0
    private const val IN_COMMENT = 1
    private const val IN_DIRECTIVE = 2

    override val start: Any = CODE
    // Keeps nothing but its locals: a long line may be read on a thread of its own.
    override val concurrent: Boolean get() = true

    override fun line(line: String, state: Any, out: LineTokens): Any {
        var i = 0
        val n = line.length
        when (state as Int) {
            IN_COMMENT -> {
                val close = line.indexOf("*/")
                if (close < 0) {
                    out.add(0, n, SlangLanguage.BLOCK_COMMENT)
                    return IN_COMMENT
                }
                out.add(0, close + 2, SlangLanguage.BLOCK_COMMENT)
                i = close + 2
            }
            IN_DIRECTIVE -> {
                out.add(0, n, SlangLanguage.PREPROCESSOR)
                return if (line.endsWith('\\')) IN_DIRECTIVE else CODE
            }
        }
        var codeStarted = i > 0 && line.substring(0, i).isNotBlank()
        while (i < n) {
            val c = line[i]
            when {
                c == ' ' || c == '\t' -> {
                    i++
                    continue
                }
                c == '/' && i + 1 < n && line[i + 1] == '/' -> {
                    out.add(i, n, SlangLanguage.LINE_COMMENT)
                    return CODE
                }
                c == '/' && i + 1 < n && line[i + 1] == '*' -> {
                    val close = line.indexOf("*/", i + 2)
                    if (close < 0) {
                        out.add(i, n, SlangLanguage.BLOCK_COMMENT)
                        return IN_COMMENT
                    }
                    out.add(i, close + 2, SlangLanguage.BLOCK_COMMENT)
                    i = close + 2
                }
                c == '#' && !codeStarted -> {
                    out.add(i, n, SlangLanguage.PREPROCESSOR)
                    return if (line.endsWith('\\')) IN_DIRECTIVE else CODE
                }
                c == '"' -> {
                    var j = i + 1
                    while (j < n && line[j] != '"') j += if (line[j] == '\\' && j + 1 < n) 2 else 1
                    val end = if (j < n) j + 1 else n
                    out.add(i, end, SlangLanguage.STRING)
                    i = end
                }
                c.isDigit() || (c == '.' && i + 1 < n && line[i + 1].isDigit()) -> {
                    val end = numberEnd(line, i)
                    out.add(i, end, SlangLanguage.NUMBER)
                    i = end
                }
                c == '[' && i + 1 < n && SlangSyntax.isIdentifierStart(line[i + 1]) && attributeAt(line, i) -> {
                    var j = i + 1
                    while (j < n && SlangSyntax.isIdentifierPart(line[j])) j++
                    out.add(i + 1, j, SlangLanguage.ATTRIBUTE)
                    i = j
                }
                SlangSyntax.isIdentifierStart(c) -> {
                    var j = i + 1
                    while (j < n && SlangSyntax.isIdentifierPart(line[j])) j++
                    val word = line.substring(i, j)
                    when (word) {
                        in SlangSyntax.KEYWORDS -> out.add(i, j, SlangLanguage.KEYWORD)
                        in SlangSyntax.TYPES -> out.add(i, j, SlangLanguage.TYPE)
                    }
                    i = j
                }
                else -> i++
            }
            codeStarted = true
        }
        return CODE
    }

    private fun numberEnd(line: String, from: Int): Int {
        val n = line.length
        var j = from
        if (line.startsWith("0x", from) || line.startsWith("0X", from)) {
            j += 2
            while (j < n && line[j].isLetterOrDigit()) j++
            return j
        }
        while (j < n && (line[j].isDigit() || line[j] == '.')) j++
        if (j < n && (line[j] == 'e' || line[j] == 'E')) {
            j++
            if (j < n && (line[j] == '+' || line[j] == '-')) j++
            while (j < n && line[j].isDigit()) j++
        }
        while (j < n && line[j] in "fFhHuUlL") j++
        return j
    }

    /**
     * Whether the `[` at [at] opens an attribute rather than an index: one that begins the line's code, or follows
     * another attribute, a `(`, a `,` or a `;`, as `[shader("vertex")]` and `[Color] float4 tint;` do.
     */
    private fun attributeAt(line: String, at: Int): Boolean {
        var j = at - 1
        while (j >= 0 && line[j].isWhitespace()) j--
        return j < 0 || line[j] in "(,;{}]"
    }
}
