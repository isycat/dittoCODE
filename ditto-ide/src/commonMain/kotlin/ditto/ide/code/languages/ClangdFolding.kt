// Ported from clangd 23.1.0 (llvm-project llvmorg-23.1.0, clang-tools-extra/clangd), part of the LLVM Project, under the
// Apache License v2.0 with LLVM Exceptions (SPDX-License-Identifier: Apache-2.0 WITH LLVM-exception). Notices:
// ditto/ide/licenses/THIRD-PARTY.txt.
package ditto.ide.code.languages

/**
 * Fold regions of C-family code (Slang) as clangd finds them (its `getFoldingRanges`, with its pseudo-lexer, directive
 * tree and bracket pairing, read from clangd 23.1.0's sources, Apache 2.0 with LLVM exceptions), for a client that folds
 * whole lines, as VS Code is: each `#if` branch up to the next directive of its conditional; each bracket pair (`{}`,
 * `()`, `[]`) across lines, of the code its chosen preprocessor branches leave; each run of comments; each
 * `#pragma region` to its `#pragma endregion`. Given as the first and last line (counted from 0) of each, one after
 * another, in clangd's order; for a client that folds whole lines ([lineFoldingOnly], as VS Code is), each ending a
 * line before the line its end lies on, which then shows.
 */
object ClangdFolding {
    private enum class Kind { COMMENT, HASH, L_PAREN, R_PAREN, L_BRACE, R_BRACE, L_SQUARE, R_SQUARE, IDENTIFIER, OTHER, EOF }

    private class Token(val kind: Kind, val start: Int, val length: Int, val line: Int, val startsLine: Boolean, val index: Int) {
        val end: Int get() = start + length
    }

    private class Lexed(val tokens: List<Token>, val lineStarts: IntArray, val lineCount: Int)

    fun lineFolds(text: String): IntArray = lineFolds(text, lineFoldingOnly = true)

    fun lineFolds(text: String, lineFoldingOnly: Boolean): IntArray {
        val last = if (lineFoldingOnly) 1 else 0
        val lexed = lex(text)
        val tokens = lexed.tokens
        val lineStarts = lexed.lineStarts
        val lineCount = lexed.lineCount
        val tree = Parser(tokens, text).parse()
        Chooser(tokens, text).walk(tree)
        var out = IntArray(64)
        var outSize = 0
        fun lineOf(offset: Int): Int {
            var lo = 0
            var hi = lineCount - 1
            while (lo < hi) {
                val mid = (lo + hi + 1) ushr 1
                if (lineStarts[mid] <= offset) lo = mid else hi = mid - 1
            }
            return lo
        }
        fun add(start: Int, end: Int) {
            if (start >= end) return
            if (outSize + 2 > out.size) out = out.copyOf(out.size * 2)
            out[outSize++] = start
            out[outSize++] = end
        }
        // Preprocessor directives: each branch of a conditional to the next directive of it.
        for ((begin, end) in pairDirectiveRanges(tree, tokens)) {
            val b = tokens[begin]
            val e = tokens[end]
            if (e.kind == Kind.EOF || b.line >= e.line) continue
            add(lineOf(b.end), e.line - last)
        }
        // The code the chosen branches leave, its brackets paired.
        val parseable = ArrayList<Token>(tokens.size).also { strip(tree, tokens, it) }
        val pairs = pairBrackets(parseable)
        for (i in parseable.indices) {
            val paired = pairs[i]
            if (paired < 0) continue
            val open = parseable[i]
            val close = parseable[paired]
            if (open.line < close.line) add(open.line, close.line - last)
        }
        // Runs of comments.
        var t = 0
        while (t < parseable.size) {
            if (parseable[t].kind != Kind.COMMENT) {
                t++
                continue
            }
            val first = parseable[t]
            val start = lineOf(2 + first.start)
            var end = lineOf(first.end)
            while (t < parseable.size && parseable[t].kind == Kind.COMMENT && parseable[t].line <= end + 1) {
                end = lineOf(parseable[t].end)
                t++
            }
            // A run that begins with a block comment shows its last line.
            add(start, if (block(first, text)) end - last else end)
        }
        // `#pragma region` to its `#pragma endregion`.
        for ((begin, end) in pragmaRegions(tree, tokens, text)) add(lineOf(tokens[begin].end), tokens[end].line - last)
        return out.copyOf(outSize)
    }

    private fun block(token: Token, text: String) = token.length >= 2 && text.startsWith("/*", token.start)

    // The lexer: clang's in raw mode, keeping comments, as far as folding sees its tokens.

    private fun isIdentStart(c: Char): Boolean =
        c in 'a'..'z' || c in 'A'..'Z' || c == '_' || c == '$' || c.code >= 0x80

    private fun isIdentPart(c: Char): Boolean =
        c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '_' || c == '$' || c.code >= 0x80

    private fun isAsciiDigit(c: Char): Boolean = c in '0'..'9'

    private fun lex(text: String): Lexed {
        val n = text.length
        val out = ArrayList<Token>(n / 6 + 8)
        var lineStarts = IntArray(n / 32 + 8)
        var lineCount = 1
        var i = 0
        var line = 0
        var atLineStart = true
        var lastScanned = 0
        fun recordLines(until: Int) {
            var k = lastScanned
            while (k < until) {
                if (text[k] == '\n') {
                    line++
                    if (lineCount == lineStarts.size) lineStarts = lineStarts.copyOf(lineStarts.size * 2)
                    lineStarts[lineCount++] = k + 1
                }
                k++
            }
            lastScanned = until
        }
        fun splice(at: Int): Int {
            // A backslash, any spaces or tabs, and a line break: nothing at all, as clang reads a line splice.
            if (at >= n || text[at] != '\\') return 0
            var j = at + 1
            while (j < n && (text[j] == ' ' || text[j] == '\t')) j++
            return when {
                j < n && text[j] == '\n' -> j + 1 - at
                j + 1 < n && text[j] == '\r' && text[j + 1] == '\n' -> j + 2 - at
                j < n && text[j] == '\r' -> j + 1 - at
                else -> 0
            }
        }
        fun emit(kind: Kind, start: Int, end: Int) {
            recordLines(start)
            out += Token(kind, start, end - start, line, atLineStart, out.size)
            atLineStart = false
        }
        while (i < n) {
            val c = text[i]
            when {
                c == '\n' -> { atLineStart = true; i++ }
                c == ' ' || c == '\t' || c == '\r' || c == '\u000B' || c == '\u000C' -> i++
                c == '\\' && splice(i) > 0 -> i += splice(i)
                c == '/' && i + 1 < n && text[i + 1] == '/' -> {
                    val start = i
                    i += 2
                    while (i < n) {
                        val d = text[i]
                        if (d == '\\') {
                            val s = splice(i)
                            if (s > 0) { i += s; continue }
                        }
                        if (d == '\n' || (d == '\r' && i + 1 < n && text[i + 1] == '\n')) break
                        i++
                    }
                    emit(Kind.COMMENT, start, i)
                }
                c == '/' && i + 1 < n && text[i + 1] == '*' -> {
                    val start = i
                    val close = text.indexOf("*/", i + 2)
                    i = if (close < 0) n else close + 2
                    emit(Kind.COMMENT, start, i)
                }
                isIdentStart(c) -> {
                    val start = i
                    i++
                    while (i < n && isIdentPart(text[i])) i++
                    // The word made only where a literal follows it, as one of its prefixes (`u8"…"`).
                    if (i < n && (text[i] == '"' || text[i] == '\'') && i - start <= 3 && text.substring(start, i) in PREFIXES) {
                        i = literal(text, start, i)
                        emit(Kind.OTHER, start, i)
                    } else {
                        emit(Kind.IDENTIFIER, start, i)
                    }
                }
                isAsciiDigit(c) || (c == '.' && i + 1 < n && isAsciiDigit(text[i + 1])) -> {
                    val start = i
                    i++
                    while (i < n) {
                        val d = text[i]
                        if (d in 'a'..'z' || d in 'A'..'Z' || d in '0'..'9' || d == '_' || d == '.') {
                            i++
                        } else if ((d == '+' || d == '-') && (text[i - 1] == 'e' || text[i - 1] == 'E' || text[i - 1] == 'p' || text[i - 1] == 'P')) {
                            i++
                        } else if (d == '\'' && i + 1 < n && (text[i + 1] in 'a'..'z' || text[i + 1] in 'A'..'Z' || text[i + 1] in '0'..'9' || text[i + 1] == '_')) {
                            i++
                        } else if (d.code >= 0x80 && d.isLetterOrDigit()) {
                            i++
                        } else {
                            break
                        }
                    }
                    emit(Kind.OTHER, start, i)
                }
                c == '"' || c == '\'' -> {
                    val start = i
                    i = literal(text, start, i)
                    emit(Kind.OTHER, start, i)
                }
                c == '#' -> if (i + 1 < n && text[i + 1] == '#') { emit(Kind.OTHER, i, i + 2); i += 2 } else { emit(Kind.HASH, i, i + 1); i++ }
                c == '%' && text.startsWith("%:%:", i) -> { emit(Kind.OTHER, i, i + 4); i += 4 }
                c == '%' && text.startsWith("%:", i) -> { emit(Kind.HASH, i, i + 2); i += 2 }
                c == '%' && text.startsWith("%>", i) -> { emit(Kind.R_BRACE, i, i + 2); i += 2 }
                c == '<' && text.startsWith("<%", i) -> { emit(Kind.L_BRACE, i, i + 2); i += 2 }
                // `<:` is `[`, but for `<::` not followed by `:` or `>`, as C++11 reads it.
                c == '<' && text.startsWith("<:", i) && !(text.startsWith("<::", i) && !text.startsWith("<:::", i) && !text.startsWith("<::>", i)) -> {
                    emit(Kind.L_SQUARE, i, i + 2)
                    i += 2
                }
                c == ':' && text.startsWith(":>", i) -> { emit(Kind.R_SQUARE, i, i + 2); i += 2 }
                c == '(' -> { emit(Kind.L_PAREN, i, i + 1); i++ }
                c == ')' -> { emit(Kind.R_PAREN, i, i + 1); i++ }
                c == '{' -> { emit(Kind.L_BRACE, i, i + 1); i++ }
                c == '}' -> { emit(Kind.R_BRACE, i, i + 1); i++ }
                c == '[' -> { emit(Kind.L_SQUARE, i, i + 1); i++ }
                c == ']' -> { emit(Kind.R_SQUARE, i, i + 1); i++ }
                else -> { emit(Kind.OTHER, i, i + 1); i++ }
            }
        }
        recordLines(n)
        out += Token(Kind.EOF, n, 0, line, true, out.size)
        return Lexed(out, lineStarts, lineCount)
    }

    /** The prefixes a string or character literal may carry. */
    private val PREFIXES = setOf("u8", "u", "U", "L", "R", "u8R", "uR", "UR", "LR")

    /** Where the literal whose quote is at [quote] (its prefix from [start]) ends: past its closing quote, or its line's end. */
    private fun literal(text: String, start: Int, quote: Int): Int {
        val n = text.length
        val q = text[quote]
        val prefix = text.substring(start, quote)
        if (q == '"' && prefix.endsWith('R')) {
            // A raw string: R"delimiter( ... )delimiter".
            val open = text.indexOf('(', quote + 1)
            if (open < 0 || open - quote - 1 > 16) return quote + 1
            val delimiter = text.substring(quote + 1, open)
            val close = text.indexOf(")$delimiter\"", open + 1)
            return if (close < 0) n else close + delimiter.length + 2
        }
        var i = quote + 1
        while (i < n) {
            when (text[i]) {
                '\\' -> i += 2
                q -> return i + 1
                '\n' -> return i
                else -> i++
            }
        }
        return n
    }

    // The directive tree.

    private class Directive(val begin: Int, val end: Int, val name: String?)
    private class Conditional(val branches: MutableList<Pair<Directive, Tree>>) {
        var end: Directive? = null
        var taken: Int? = null
    }
    private class Code(val begin: Int, val end: Int)
    private class Tree {
        val chunks = ArrayList<Any>()
    }

    private enum class Cond { NONE, IF, ELSE, END }

    private fun classify(name: String?): Cond = when (name) {
        "if", "ifdef", "ifndef" -> Cond.IF
        "elif", "elifdef", "elifndef", "else" -> Cond.ELSE
        "endif" -> Cond.END
        else -> Cond.NONE
    }

    private class Parser(private val tokens: List<Token>, private val text: String) {
        private var at = 0
        private var allowAt = -1

        fun parse(): Tree = Tree().also { parse(it, top = true) }

        private fun startsDirective(): Boolean {
            val t = tokens[at]
            if (t.startsLine) {
                // A comment at a line's start starts no directive, but one may start after it.
                if (t.kind == Kind.COMMENT) allowAt = at + 1
                return t.kind == Kind.HASH
            }
            return t.kind == Kind.HASH && allowAt == at
        }

        private fun parse(tree: Tree, top: Boolean): Directive? {
            while (tokens[at].kind != Kind.EOF) {
                if (!startsDirective()) {
                    val start = at
                    do at++ while (tokens[at].kind != Kind.EOF && !startsDirective())
                    tree.chunks += Code(start, at)
                    continue
                }
                val directive = directive()
                when (classify(directive.name)) {
                    Cond.IF -> tree.chunks += Conditional(mutableListOf(directive to Tree())).also(::conditional)
                    Cond.ELSE, Cond.END -> if (!top) return directive else tree.chunks += directive
                    Cond.NONE -> tree.chunks += directive
                }
            }
            return null
        }

        private fun conditional(c: Conditional) {
            while (tokens[at].kind != Kind.EOF) {
                val terminator = parse(c.branches.last().second, top = false)
                if (terminator == null) {
                    c.end = Directive(at, at, null)
                    return
                }
                if (classify(terminator.name) == Cond.END) {
                    c.end = terminator
                    return
                }
                c.branches += terminator to Tree()
            }
        }

        private fun directive(): Directive {
            val begin = at++
            while (tokens[at].kind != Kind.EOF && !tokens[at].startsLine) at++
            var name: String? = null
            for (k in begin + 1 until at) {
                if (tokens[k].kind == Kind.COMMENT) continue
                name = text.substring(tokens[k].start, tokens[k].end)
                break
            }
            return Directive(begin, at, name)
        }
    }

    /** clangd's choice of the branch each conditional takes: `#if 1`, else the one leaving the most code, no `#error`. */
    private class Chooser(private val tokens: List<Token>, private val text: String) {
        private class Score(var tokens: Int = 0, var directives: Int = 0, var errors: Int = 0) {
            fun better(other: Score): Boolean = when {
                -errors != -other.errors -> -errors > -other.errors
                tokens != other.tokens -> tokens > other.tokens
                else -> directives > other.directives
            }

            operator fun plusAssign(other: Score) {
                tokens += other.tokens
                directives += other.directives
                errors += other.errors
            }
        }

        fun walk(tree: Tree): Score {
            val score = Score()
            for (chunk in tree.chunks) score += when (chunk) {
                is Code -> Score(tokens = (chunk.begin until chunk.end).count { tokens[it].kind != Kind.COMMENT })
                is Directive -> Score(directives = 1, errors = if (chunk.name == "error") 1 else 0)
                is Conditional -> choose(chunk)
                else -> error("not a chunk")
            }
            return score
        }

        private fun choose(c: Conditional): Score {
            var best = Score()
            var mayTakeTrivial = true
            var tookTrivial = false
            for ((i, branch) in c.branches.withIndex()) {
                val score = walk(branch.second)
                if (tookTrivial) continue
                val trivially = takenWhenReached(branch.first)
                if (trivially != null) {
                    if (!trivially) continue
                    if (mayTakeTrivial) tookTrivial = true
                } else {
                    mayTakeTrivial = false
                }
                if (tookTrivial || c.taken == null || score.better(best)) {
                    best = score
                    c.taken = i
                }
            }
            return best
        }

        private fun takenWhenReached(d: Directive): Boolean? {
            when (d.name) {
                "if", "elif" -> Unit
                "else" -> return true
                else -> return null
            }
            fun nextNC(from: Int): Int {
                var k = from + 1
                while (tokens[k].kind == Kind.COMMENT) k++
                return k
            }
            val name = nextNC(d.begin)
            val value = nextNC(name)
            if (value >= d.end || nextNC(value) < d.end) return null
            return when (text.substring(tokens[value].start, tokens[value].end)) {
                "true", "1" -> true
                "false", "0" -> false
                else -> null
            }
        }
    }

    /** The code the chosen branches leave, without directives. */
    private fun strip(tree: Tree, tokens: List<Token>, out: MutableList<Token>) {
        for (chunk in tree.chunks) when (chunk) {
            is Code -> for (k in chunk.begin until chunk.end) out += tokens[k]
            is Conditional -> chunk.taken?.let { strip(chunk.branches[it].second, tokens, out) }
        }
    }

    /** Each branch of each conditional, from the last token on its directive's line to the next directive of it. */
    private fun pairDirectiveRanges(tree: Tree, tokens: List<Token>): List<Pair<Int, Int>> {
        val ranges = ArrayList<Pair<Int, Int>>()
        fun walk(t: Tree) {
            for (chunk in t.chunks) if (chunk is Conditional) {
                var last = -1
                for ((directive, _) in chunk.branches) {
                    if (last >= 0) ranges += last to directive.begin
                    last = directive.begin
                }
                chunk.end?.takeIf { it.name != null }?.let { ranges += last to it.begin }
                for ((_, sub) in chunk.branches) walk(sub)
            }
        }
        walk(tree)
        return ranges.map { (begin, end) ->
            var k = begin + 1
            while (tokens[k].kind != Kind.EOF && !tokens[k].startsLine) k++
            (k - 1) to end
        }
    }

    /** Each bracket's partner among [tokens], by index, or -1: paired as a stack would pair them, a stray closer emptying it. */
    private fun pairBrackets(tokens: List<Token>): IntArray {
        val pairs = IntArray(tokens.size) { -1 }
        var stack = IntArray(64)
        var top = 0
        fun kindOf(t: Token): Int = when (t.kind) {
            Kind.L_PAREN, Kind.R_PAREN -> 0
            Kind.L_BRACE, Kind.R_BRACE -> 1
            Kind.L_SQUARE, Kind.R_SQUARE -> 2
            else -> -1
        }
        for (i in tokens.indices) {
            val t = tokens[i]
            val kind = kindOf(t)
            if (kind < 0) continue
            if (t.kind == Kind.L_PAREN || t.kind == Kind.L_BRACE || t.kind == Kind.L_SQUARE) {
                if (top == stack.size) stack = stack.copyOf(stack.size * 2)
                stack[top++] = i
            } else if (top > 0 && kindOf(tokens[stack[top - 1]]) == kind) {
                val open = stack[--top]
                pairs[open] = i
                pairs[i] = open
            } else {
                top = 0
            }
        }
        return pairs
    }

    /** Each `#pragma region`, from the last token on its line, to its `#pragma endregion`'s `#`, in every branch. */
    private fun pragmaRegions(tree: Tree, tokens: List<Token>, text: String): List<Pair<Int, Int>> {
        val ranges = ArrayList<Pair<Int, Int>>()
        val stack = ArrayList<Int>()
        fun word(k: Int) = text.substring(tokens[k].start, tokens[k].end)
        fun nextNC(from: Int): Int {
            var k = from + 1
            while (tokens[k].kind == Kind.COMMENT) k++
            return k
        }
        fun walk(t: Tree) {
            for (chunk in t.chunks) when (chunk) {
                is Directive -> {
                    if (chunk.end <= chunk.begin) continue
                    val pragma = nextNC(chunk.begin)
                    if (pragma >= tokens.size || word(pragma) != "pragma") continue
                    val value = nextNC(pragma)
                    when (word(value)) {
                        "region" -> {
                            var k = value + 1
                            while (k < chunk.end && tokens[k].line == tokens[pragma].line) k++
                            stack += k - 1
                        }
                        "endregion" -> if (stack.isNotEmpty()) ranges += stack.removeAt(stack.lastIndex) to chunk.begin
                    }
                }
                is Conditional -> for ((_, sub) in chunk.branches) walk(sub)
            }
        }
        walk(tree)
        return ranges
    }
}
