package ditto.ide.slang

import ditto.ide.code.isIdentifierPart

/** What a span of Slang source is, for its colour in the shader editor. */
enum class SlangToken { KEYWORD, TYPE, NUMBER, STRING, COMMENT, ATTRIBUTE, PREPROCESSOR }

/** A span of Slang source, from [start] to just before [end], that the shader editor colours as its [kind] is. */
data class SlangSpan(val kind: SlangToken, val start: Int, val end: Int)

/**
 * Slang's lexical shape, as the shader editor colours it and completes words from it: comments, strings, numbers,
 * attributes (`[shader("vertex")]`, `[Color]`), preprocessor lines, keywords and the language's own types. Plain text
 * scanning, quick enough to run as every key is typed; it never fails on unfinished code.
 */
object SlangSyntax {
    val KEYWORDS: Set<String> = setOf(
        "import", "module", "implementing", "__include", "struct", "interface", "extension", "typedef", "typealias", "enum",
        "class", "return", "if", "else", "for", "while", "do", "switch", "case", "default", "break", "continue", "discard",
        "in", "out", "inout", "const", "static", "uniform", "public", "private", "internal", "let", "var", "func", "this",
        "This", "true", "false", "namespace", "using", "where", "associatedtype", "property", "get", "set", "groupshared",
        "nointerpolation", "row_major", "column_major", "export", "extern", "override", "throws", "try", "sizeof", "alignof",
        "inline", "precise", "linear", "centroid", "sample", "noperspective", "__generic", "__subscript", "__init", "init",
    )

    val TYPES: Set<String> = buildSet {
        addAll(listOf("void", "bool", "int", "uint", "half", "float", "double", "int64_t", "uint64_t", "int16_t", "uint16_t", "float16_t"))
        for (base in listOf("bool", "int", "uint", "half", "float", "double")) {
            for (n in 2..4) add("$base$n")
            for (r in 2..4) for (c in 2..4) add("$base${r}x$c")
        }
        addAll(
            listOf(
                "vector", "matrix", "Texture1D", "Texture2D", "Texture3D", "TextureCube", "Texture2DArray", "TextureCubeArray",
                "Texture2DMS", "RWTexture1D", "RWTexture2D", "RWTexture3D", "RWTexture2DArray", "SamplerState",
                "SamplerComparisonState", "ConstantBuffer", "ParameterBlock", "StructuredBuffer", "RWStructuredBuffer",
                "ByteAddressBuffer", "RWByteAddressBuffer", "Buffer", "RWBuffer", "Sampler2D", "Optional", "Array", "Tuple",
            ),
        )
    }

    /** The spans of [text] worth colouring, in order; what lies between them is plain. */
    fun spans(text: String): List<SlangSpan> {
        val spans = ArrayList<SlangSpan>()
        var i = 0
        var lineStart = true
        while (i < text.length) {
            val c = text[i]
            when {
                c == '\n' -> {
                    lineStart = true
                    i++
                    continue
                }
                c.isWhitespace() -> {
                    i++
                    continue
                }
                c == '/' && text.startsWith("//", i) -> {
                    val end = text.indexOf('\n', i).let { if (it < 0) text.length else it }
                    spans += SlangSpan(SlangToken.COMMENT, i, end)
                    i = end
                }
                c == '/' && text.startsWith("/*", i) -> {
                    val end = text.indexOf("*/", i + 2).let { if (it < 0) text.length else it + 2 }
                    spans += SlangSpan(SlangToken.COMMENT, i, end)
                    i = end
                }
                c == '#' && lineStart -> {
                    val end = text.indexOf('\n', i).let { if (it < 0) text.length else it }
                    spans += SlangSpan(SlangToken.PREPROCESSOR, i, end)
                    i = end
                }
                c == '"' -> {
                    var j = i + 1
                    while (j < text.length && text[j] != '"' && text[j] != '\n') j += if (text[j] == '\\' && j + 1 < text.length) 2 else 1
                    val end = if (j < text.length && text[j] == '"') j + 1 else j
                    spans += SlangSpan(SlangToken.STRING, i, end)
                    i = end
                }
                c.isDigit() || (c == '.' && i + 1 < text.length && text[i + 1].isDigit()) -> {
                    var j = i
                    if (text.startsWith("0x", i) || text.startsWith("0X", i)) {
                        j += 2
                        while (j < text.length && (text[j].isLetterOrDigit())) j++
                    } else {
                        while (j < text.length && (text[j].isDigit() || text[j] == '.')) j++
                        if (j < text.length && (text[j] == 'e' || text[j] == 'E')) {
                            j++
                            if (j < text.length && (text[j] == '+' || text[j] == '-')) j++
                            while (j < text.length && text[j].isDigit()) j++
                        }
                        while (j < text.length && text[j] in "fFhHuUlL") j++
                    }
                    spans += SlangSpan(SlangToken.NUMBER, i, j)
                    i = j
                }
                c == '[' && i + 1 < text.length && isIdentifierStart(text[i + 1]) && attributeAt(text, i) -> {
                    val start = i + 1
                    var j = start
                    while (j < text.length && isIdentifierPart(text[j])) j++
                    spans += SlangSpan(SlangToken.ATTRIBUTE, start, j)
                    i = j
                }
                isIdentifierStart(c) -> {
                    var j = i + 1
                    while (j < text.length && isIdentifierPart(text[j])) j++
                    val word = text.substring(i, j)
                    when (word) {
                        in KEYWORDS -> spans += SlangSpan(SlangToken.KEYWORD, i, j)
                        in TYPES -> spans += SlangSpan(SlangToken.TYPE, i, j)
                    }
                    i = j
                }
                else -> i++
            }
            lineStart = false
        }
        return spans
    }

    /** The word, a name, that the offset [at] in [text] lies in or just after, as completion and go-to look for. */
    fun wordAt(text: String, at: Int): IntRange? {
        var start = at.coerceIn(0, text.length)
        while (start > 0 && isIdentifierPart(text[start - 1])) start--
        var end = at.coerceIn(0, text.length)
        while (end < text.length && isIdentifierPart(text[end])) end++
        if (start == end || !isIdentifierStart(text[start])) return null
        return start until end
    }

    fun isIdentifierStart(c: Char) = c == '_' || c.isLetter()
    fun isIdentifierPart(c: Char) = c == '_' || c.isLetterOrDigit()

    /**
     * Whether the `[` at [at] opens an attribute rather than an index: one that begins a line's code, or follows
     * another attribute, a `(`, a `,` or a `;`, as `[shader("vertex")]` and `[Color] float4 tint;` do.
     */
    private fun attributeAt(text: String, at: Int): Boolean {
        var j = at - 1
        while (j >= 0 && text[j] != '\n' && text[j].isWhitespace()) j--
        return j < 0 || text[j] == '\n' || text[j] in "(,;{}]"
    }
}
