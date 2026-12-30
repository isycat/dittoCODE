package ditto.ide.code.kotlin

import org.jetbrains.kotlin.com.intellij.psi.tree.IElementType
import org.jetbrains.kotlin.lexer.KotlinLexer
import org.jetbrains.kotlin.lexer.KtTokens

/**
 * Blanks the `{ ... }` bodies of functions, secondary constructors, property accessors and `init` blocks in Kotlin
 * source text in a single [KotlinLexer] pass, preserving newlines and offsets, so [KotlinAnalysis.parseDeclarations]
 * parses each peer or dependency file once instead of twice.
 *
 * Conservative by design: expression bodies (`= ...`), property initializers/delegates, annotations, parameter
 * defaults, class/interface/object/enum bodies, anonymous `fun(...)` expressions and any body mentioning `contract`
 * are always kept intact.
 */
internal object KotlinBodyBlanker {
    private const val DECL_NONE = 0
    private const val DECL_CLASS = 1
    private const val DECL_BODY = 2
    private const val DECL_PROP = 3
    private const val DECL_EXPR = 4

    /** Returns [text] with declaration block bodies blanked (spaces, keeping `\n`), or null if nothing was blanked. */
    fun blank(text: String): String? {
        if ('{' !in text) return null
        val lexer = KotlinLexer()
        lexer.start(text)
        var chars: CharArray? = null
        var blanked = false

        // Brace stack: true = class/interface/object/enum declaration body; false = skipped expression/nested block.
        var braceTop = 0
        var braces = BooleanArray(16)
        var decl = DECL_NONE
        var parenDepth = 0
        var bracketDepth = 0
        var sawNewline = true
        var prevType: IElementType? = null
        var prevWasModifier = false
        var sawGetterOrSetter = false

        while (true) {
            val type = lexer.tokenType ?: break
            val start = lexer.tokenStart
            val end = lexer.tokenEnd

            if (type === KtTokens.WHITE_SPACE) {
                if (!sawNewline && hasNewline(text, start, end)) sawNewline = true
                lexer.advance()
                continue
            }
            if (type in KtTokens.COMMENTS) {
                if (!sawNewline && hasNewline(text, start, end)) sawNewline = true
                lexer.advance()
                continue
            }

            // Inside any SKIP brace (e.g. expression initializer `{ ... }` or object literal), only track nested `{`/`}`.
            if (braceTop > 0 && !braces[braceTop - 1]) {
                if (type === KtTokens.LBRACE) {
                    if (braceTop == braces.size) braces = braces.copyOf(braces.size * 2)
                    braces[braceTop++] = false
                } else if (type === KtTokens.RBRACE) {
                    braceTop--
                }
                lexer.advance()
                continue
            }

            // Track parentheses and brackets at declaration level so `fun f(x: () -> Unit = { 1 })` ignores inner `=`/`{`.
            if (type === KtTokens.LPAR) {
                parenDepth++
                prevType = type
                sawNewline = false
                prevWasModifier = false
                lexer.advance()
                continue
            }
            if (type === KtTokens.RPAR) {
                if (parenDepth > 0) parenDepth--
                prevType = type
                sawNewline = false
                prevWasModifier = false
                lexer.advance()
                continue
            }
            if (type === KtTokens.LBRACKET) {
                bracketDepth++
                prevType = type
                sawNewline = false
                prevWasModifier = false
                lexer.advance()
                continue
            }
            if (type === KtTokens.RBRACKET) {
                if (bracketDepth > 0) bracketDepth--
                prevType = type
                sawNewline = false
                prevWasModifier = false
                lexer.advance()
                continue
            }

            if (parenDepth > 0 || bracketDepth > 0) {
                if (type === KtTokens.LBRACE) {
                    if (braceTop == braces.size) braces = braces.copyOf(braces.size * 2)
                    braces[braceTop++] = false
                } else if (type === KtTokens.RBRACE && braceTop > 0) {
                    braceTop--
                }
                prevType = type
                sawNewline = false
                prevWasModifier = false
                lexer.advance()
                continue
            }

            when (type) {
                KtTokens.LBRACE -> {
                    if (decl == DECL_BODY) {
                        // Scan to matching `}` using the lexer (handles strings, templates, raw strings, nested comments).
                        var depth = 1
                        var bodyEnd = -1
                        lexer.advance()
                        while (true) {
                            val inner = lexer.tokenType ?: break
                            if (inner === KtTokens.LBRACE) depth++
                            else if (inner === KtTokens.RBRACE) {
                                depth--
                                if (depth == 0) {
                                    bodyEnd = lexer.tokenEnd
                                    lexer.advance()
                                    break
                                }
                            }
                            lexer.advance()
                        }
                        if (bodyEnd > start + 2) {
                            val hit = text.indexOf("contract", start)
                            if (hit !in start until bodyEnd) {
                                val out = chars ?: text.toCharArray().also { chars = it }
                                for (i in start + 1 until bodyEnd - 1) {
                                    if (out[i] != '\n') {
                                        out[i] = ' '
                                        blanked = true
                                    }
                                }
                            }
                        }
                        decl = DECL_NONE
                        prevType = KtTokens.RBRACE
                        sawNewline = false
                        prevWasModifier = false
                        sawGetterOrSetter = false
                        continue
                    } else {
                        val isClassBody = decl == DECL_CLASS || decl == DECL_NONE
                        if (braceTop == braces.size) braces = braces.copyOf(braces.size * 2)
                        braces[braceTop++] = isClassBody
                        if (isClassBody) decl = DECL_NONE
                        prevType = type
                        sawNewline = false
                        prevWasModifier = false
                        sawGetterOrSetter = false
                        lexer.advance()
                        continue
                    }
                }
                KtTokens.RBRACE -> {
                    if (braceTop > 0) braceTop--
                    decl = DECL_NONE
                    prevType = type
                    sawNewline = false
                    prevWasModifier = false
                    sawGetterOrSetter = false
                    lexer.advance()
                    continue
                }
                KtTokens.SEMICOLON -> {
                    decl = DECL_NONE
                    prevType = type
                    sawNewline = false
                    prevWasModifier = false
                    sawGetterOrSetter = false
                    lexer.advance()
                    continue
                }
                KtTokens.EQ -> {
                    if (decl == DECL_BODY || decl == DECL_PROP || decl == DECL_NONE) decl = DECL_EXPR
                    prevType = type
                    sawNewline = false
                    prevWasModifier = false
                    lexer.advance()
                    continue
                }
                KtTokens.CLASS_KEYWORD, KtTokens.INTERFACE_KEYWORD, KtTokens.OBJECT_KEYWORD -> {
                    // `val x = object : Foo { ... }` is an expression initializer, not a class declaration.
                    if (decl != DECL_EXPR || canStartDecl(sawNewline, prevType, prevWasModifier)) {
                        if (type !== KtTokens.OBJECT_KEYWORD || prevType !== KtTokens.EQ) decl = DECL_CLASS
                    }
                    prevType = type
                    sawNewline = false
                    prevWasModifier = false
                    sawGetterOrSetter = false
                    lexer.advance()
                    continue
                }
                KtTokens.FUN_KEYWORD -> {
                    // Ignore anonymous function expressions (`val f = fun(x: Int) { ... }`).
                    if (decl != DECL_EXPR || canStartDecl(sawNewline, prevType, prevWasModifier)) {
                        if (prevType !== KtTokens.EQ && prevType !== KtTokens.ARROW && prevType !== KtTokens.COMMA && prevType !== KtTokens.COLON) {
                            decl = DECL_BODY
                        }
                    }
                    prevType = type
                    sawNewline = false
                    prevWasModifier = false
                    sawGetterOrSetter = false
                    lexer.advance()
                    continue
                }
                KtTokens.VAL_KEYWORD, KtTokens.VAR_KEYWORD -> {
                    decl = DECL_PROP
                    prevType = type
                    sawNewline = false
                    prevWasModifier = false
                    sawGetterOrSetter = false
                    lexer.advance()
                    continue
                }
                KtTokens.TYPE_ALIAS_KEYWORD, KtTokens.PACKAGE_KEYWORD, KtTokens.IMPORT_KEYWORD -> {
                    decl = DECL_EXPR
                    prevType = type
                    sawNewline = false
                    prevWasModifier = false
                    sawGetterOrSetter = false
                    lexer.advance()
                    continue
                }
                KtTokens.IDENTIFIER -> {
                    val len = end - start
                    val canStart = canStartDecl(sawNewline, prevType, prevWasModifier)
                    if (len == 4 && text.regionMatches(start, "init", 0, 4) && canStart && nextNonTriviaIs(text, end, '{')) {
                        decl = DECL_BODY
                        prevWasModifier = false
                    } else if (len == 11 && text.regionMatches(start, "constructor", 0, 11) && decl != DECL_CLASS && canStart && nextNonTriviaIs(text, end, '(')) {
                        decl = DECL_BODY
                        prevWasModifier = false
                    } else if (len == 3 && (text.regionMatches(start, "get", 0, 3) || text.regionMatches(start, "set", 0, 3)) &&
                        (decl == DECL_PROP || canStart || sawGetterOrSetter) &&
                        prevType !== KtTokens.DOT && prevType !== KtTokens.SAFE_ACCESS && prevType !== KtTokens.COLONCOLON && prevType !== KtTokens.EQ &&
                        nextNonTriviaIs(text, end, '(')
                    ) {
                        decl = DECL_BODY
                        sawGetterOrSetter = true
                        prevWasModifier = false
                    } else if (len == 2 && text.regionMatches(start, "by", 0, 2) && decl == DECL_PROP) {
                        decl = DECL_EXPR
                        prevWasModifier = false
                    } else {
                        prevWasModifier = isModifier(text, start, len)
                    }
                    prevType = type
                    sawNewline = false
                    lexer.advance()
                    continue
                }
                else -> {
                    prevType = type
                    sawNewline = false
                    prevWasModifier = false
                    lexer.advance()
                    continue
                }
            }
        }
        return if (blanked) String(chars!!) else null
    }

    private fun hasNewline(text: String, start: Int, end: Int): Boolean {
        for (i in start until end) if (text[i] == '\n') return true
        return false
    }

    private fun canStartDecl(sawNewline: Boolean, prevType: IElementType?, prevWasModifier: Boolean): Boolean =
        sawNewline || prevWasModifier || prevType == null || prevType === KtTokens.SEMICOLON || prevType === KtTokens.RBRACE || prevType === KtTokens.LBRACE || prevType === KtTokens.RPAR

    private fun nextNonTriviaIs(text: String, from: Int, wanted: Char): Boolean {
        var i = from
        val n = text.length
        while (i < n) {
            val c = text[i]
            if (c == ' ' || c == '\t' || c == '\r' || c == '\n') { i++; continue }
            if (c == '/' && i + 1 < n) {
                if (text[i + 1] == '/') {
                    val nl = text.indexOf('\n', i + 2)
                    i = if (nl < 0) n else nl + 1
                    continue
                }
                if (text[i + 1] == '*') {
                    var depth = 1
                    i += 2
                    while (i + 1 < n && depth > 0) {
                        if (text[i] == '/' && text[i + 1] == '*') { depth++; i += 2 }
                        else if (text[i] == '*' && text[i + 1] == '/') { depth--; i += 2 }
                        else i++
                    }
                    continue
                }
            }
            return c == wanted
        }
        return false
    }

    private fun isModifier(text: String, start: Int, len: Int): Boolean = when (len) {
        4 -> text.regionMatches(start, "open", 0, 4) || text.regionMatches(start, "enum", 0, 4) || text.regionMatches(start, "data", 0, 4)
        5 -> text.regionMatches(start, "final", 0, 5) || text.regionMatches(start, "inner", 0, 5) || text.regionMatches(start, "infix", 0, 5) ||
            text.regionMatches(start, "const", 0, 5) || text.regionMatches(start, "value", 0, 5)
        6 -> text.regionMatches(start, "public", 0, 6) || text.regionMatches(start, "inline", 0, 6) || text.regionMatches(start, "sealed", 0, 6) ||
            text.regionMatches(start, "expect", 0, 6) || text.regionMatches(start, "actual", 0, 6)
        7 -> text.regionMatches(start, "private", 0, 7) || text.regionMatches(start, "suspend", 0, 7) || text.regionMatches(start, "tailrec", 0, 7)
        8 -> text.regionMatches(start, "internal", 0, 8) || text.regionMatches(start, "override", 0, 8) || text.regionMatches(start, "abstract", 0, 8) ||
            text.regionMatches(start, "operator", 0, 8) || text.regionMatches(start, "external", 0, 8) || text.regionMatches(start, "lateinit", 0, 8)
        9 -> text.regionMatches(start, "protected", 0, 9) || text.regionMatches(start, "companion", 0, 9)
        10 -> text.regionMatches(start, "annotation", 0, 10)
        else -> false
    }
}
