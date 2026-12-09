package ditto.ide

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import kotlin.io.path.exists
import kotlin.io.path.isRegularFile
import kotlin.io.path.readText

/** What a name a shader declares is: completion's icon for it, and what going to it finds. */
enum class SlangSymbolKind { TYPE, FUNCTION, FIELD, VARIABLE, CONSTANT }

/**
 * A name a shader or module declares: its [kind], its [type] (a variable's or field's, a function's result; empty for
 * a type) and a [detail] to show, as `float4 tint(float3 c)`. It lies at offset [at] of its file's text, on [line] at
 * [column] (both from 1), in [file], or in the shader itself where that is null. A field or method belongs to its
 * [owner] type; a local or parameter is seen only within [scope], offsets of its text. Its declaration runs from
 * [start] to [end] (a type's or function's body included), as an outline covers it.
 */
data class SlangSymbol(
    val name: String,
    val kind: SlangSymbolKind,
    val type: String,
    val detail: String,
    val at: Int,
    val line: Int,
    val column: Int,
    val owner: String? = null,
    val scope: IntRange? = null,
    val file: Path? = null,
    val start: Int = at,
    val end: Int = at + name.length,
)

/**
 * A file's declarations, and the modules it imports as written: `render.material` or `"common.slang"`; and where its
 * comments and strings are, [quiet]: pairs of a start and the last offset a caret in it may be at.
 */
class SlangDeclarations(val symbols: List<SlangSymbol>, val imports: List<String>, private val quiet: IntArray = IntArray(0)) {
    /** Whether a caret at [offset] is in a comment or a string, where no names are completed. */
    fun inCommentOrString(offset: Int): Boolean {
        var low = 0
        var high = quiet.size / 2 - 1
        while (low <= high) {
            val middle = (low + high) ushr 1
            when {
                quiet[2 * middle] >= offset -> high = middle - 1
                quiet[2 * middle + 1] < offset -> low = middle + 1
                else -> return true
            }
        }
        return false
    }
}

/** A word completion offers: put in place of what was typed of it, with what it is and its detail beside it. */
data class SlangCompletion(val text: String, val kind: SlangSymbolKind?, val detail: String)

/**
 * The declarations of Slang source, read leniently from its tokens as the shader editor needs them for completion and
 * going to definitions: structs, interfaces, enums and type aliases; functions and methods with their parameters;
 * fields; globals and constants; locals in function bodies; and imports. Unfinished code reads as far as it goes.
 */
object SlangDeclarationReader {
    private enum class Token { NAME, NUMBER, STRING, MARK }

    private class Lexeme(val kind: Token, val text: String, val at: Int)

    /** Words that start a statement and declare nothing by themselves, or qualify a declaration before its type. */
    private val QUALIFIERS = setOf(
        "static", "const", "in", "out", "inout", "uniform", "public", "private", "internal", "groupshared", "nointerpolation",
        "row_major", "column_major", "export", "extern", "override", "inline", "precise", "linear", "centroid", "sample",
        "noperspective", "let", "var", "mutating", "__exported", "no_diff", "differentiable", "fwd_diff", "bwd_diff",
    )
    private val STATEMENTS = setOf(
        "return", "if", "else", "for", "while", "do", "switch", "case", "default", "break", "continue", "discard", "import",
        "module", "implementing", "__include", "using", "throw", "try", "defer", "true", "false", "this", "new",
    )

    /** Words that begin a type's declaration, or a scope of declarations. */
    private val DECLARES_TYPES = setOf("struct", "class", "interface", "enum", "extension", "namespace", "cbuffer")

    private enum class Body { DECLARATIONS, ENUM, CODE }

    private class Scope(val body: Body, val owner: String?, val start: Int, val end: Int)

    fun read(text: String, file: Path? = null): SlangDeclarations {
        val quiet = IntArrayList()
        val tokens = lex(text, quiet)
        val lines = lineStarts(text)
        val symbols = ArrayList<SlangSymbol>()
        val imports = ArrayList<String>()
        // Where each brace closes, so a body's locals are seen until its end.
        val closes = HashMap<Int, Int>()
        run {
            val open = ArrayDeque<Int>()
            for ((index, token) in tokens.withIndex()) {
                if (token.kind != Token.MARK) continue
                if (token.text == "{") open.addLast(index)
                if (token.text == "}") open.removeLastOrNull()?.let { closes[it] = token.at }
            }
            while (open.isNotEmpty()) closes[open.removeLast()] = text.length
        }
        fun symbol(name: Lexeme, kind: SlangSymbolKind, type: String, detail: String, owner: String?, scope: IntRange?, start: Int = name.at, end: Int = name.at + name.text.length) {
            val line = lines.binarySearch(name.at).let { if (it >= 0) it else -it - 2 }
            symbols += SlangSymbol(name.text, kind, type, detail, name.at, line + 1, name.at - lines[line] + 1, owner, scope, file, start, end)
        }

        val scopes = ArrayDeque<Scope>()
        // What the next brace opens, as a struct's name or a function's parameters said.
        var opens: Scope? = null
        var pendingParameters: List<Pair<Lexeme, String>> = emptyList()
        var i = 0
        var statementStart = true
        fun at(index: Int) = tokens.getOrNull(index)
        fun isMark(index: Int, mark: String) = at(index)?.let { it.kind == Token.MARK && it.text == mark } == true

        /** Where a declaration that stops at token [stop] ends: past the body that brace opens, or past that `;`. */
        fun endAt(stop: Int): Int = when {
            stop >= tokens.size -> text.length
            isMark(stop, "{") -> (closes[stop] ?: text.length).let { if (it < text.length) it + 1 else it }
            else -> tokens[stop].at + tokens[stop].text.length
        }

        /** The index past the bracket closing the one at [index], `(`, `[` or `<`, or the end. */
        fun skipBalanced(index: Int): Int {
            val open = at(index)?.text ?: return index
            val close = when (open) { "(" -> ")"; "[" -> "]"; "<" -> ">"; "{" -> "}"; else -> return index + 1 }
            var depth = 0
            var j = index
            while (j < tokens.size) {
                val t = tokens[j]
                if (t.kind == Token.MARK) {
                    if (t.text == open) depth++
                    if (t.text == close) {
                        depth--
                        if (depth == 0) return j + 1
                    }
                    // A `<` that meets a statement's end was a comparison, not a generic's arguments.
                    if (open == "<" && (t.text == ";" || t.text == "{" || t.text == "}" || t.text == "(")) return index + 1
                }
                j++
            }
            return j
        }

        /** The index of the next `;` at this depth, or of a `{` or `}` that ends the statement first. */
        fun statementEnd(index: Int): Int {
            var j = index
            while (j < tokens.size) {
                val t = tokens[j]
                if (t.kind == Token.MARK) when (t.text) {
                    ";", "{", "}" -> return j
                    "(", "[" -> {
                        j = skipBalanced(j)
                        continue
                    }
                }
                j++
            }
            return j
        }

        /** The text from token [from] to just before token [to], its spaces folded. */
        fun source(from: Int, to: Int): String {
            if (from >= to || from >= tokens.size) return ""
            val start = tokens[from].at
            val end = tokens.getOrNull(to - 1)?.let { it.at + it.text.length } ?: text.length
            return text.substring(start, end.coerceAtLeast(start)).replace(SPACES, " ").trim()
        }

        /** A type at [index]: a name with its generic arguments, as `ConstantBuffer<Glow>`; the index past it, or null. */
        fun typeAt(index: Int): Int? {
            val t = at(index) ?: return null
            if (t.kind != Token.NAME || t.text in STATEMENTS || t.text in QUALIFIERS) return null
            var j = index + 1
            // Qualified names: `Outer.Inner`, `ns::Name`.
            while ((isMark(j, ".") || isMark(j, ":") && isMark(j + 1, ":")) && at(j + if (isMark(j, ":")) 2 else 1)?.kind == Token.NAME) {
                j += if (isMark(j, ":")) 3 else 2
            }
            if (isMark(j, "<")) {
                val past = skipBalanced(j)
                if (past > j + 1 && isMark(past - 1, ">")) j = past
            }
            return j
        }

        /** The parameters between the parentheses at [index]: each one's name and type. */
        fun parameters(index: Int): List<Pair<Lexeme, String>> {
            val end = skipBalanced(index) - 1
            val found = ArrayList<Pair<Lexeme, String>>()
            var j = index + 1
            while (j < end) {
                var k = j
                while (at(k)?.text in QUALIFIERS) k++
                val typeEnd = typeAt(k)
                val name = typeEnd?.let(::at)
                if (typeEnd != null && name?.kind == Token.NAME) found += name to source(k, typeEnd)
                // On to the next parameter, past its semantic, default and any brackets.
                while (j < end && !isMark(j, ",")) j = if (isMark(j, "(") || isMark(j, "[")) skipBalanced(j) else j + 1
                j++
            }
            return found
        }

        while (i < tokens.size) {
            val token = tokens[i]
            val scope = scopes.lastOrNull()
            if (token.kind == Token.MARK) {
                when (token.text) {
                    "{" -> {
                        val end = closes[i] ?: text.length
                        val made = opens?.let { Scope(it.body, it.owner, token.at, end) } ?: Scope(Body.CODE, scope?.owner?.takeIf { scope.body == Body.CODE }, token.at, end)
                        scopes.addLast(made)
                        for ((name, type) in pendingParameters) symbol(name, SlangSymbolKind.VARIABLE, type, type, null, token.at..end)
                        pendingParameters = emptyList()
                        opens = null
                        statementStart = true
                    }
                    "}" -> {
                        scopes.removeLastOrNull()
                        statementStart = true
                    }
                    ";" -> {
                        statementStart = true
                        opens = null
                        pendingParameters = emptyList()
                    }
                    // An attribute before a declaration, `[shader("vertex")]`, leaves the statement still to start.
                    "[" -> if (statementStart) {
                        i = skipBalanced(i)
                        continue
                    }
                }
                i++
                continue
            }
            if (!statementStart) {
                i++
                continue
            }
            statementStart = false
            val body = scope?.body ?: Body.DECLARATIONS
            val owner = scope?.owner?.takeIf { body == Body.DECLARATIONS }
            // What the statement is, past its qualifiers: `public struct`, `__exported import`.
            var head = i
            while (at(head)?.text in QUALIFIERS) head++
            val keyword = at(head)?.takeIf { it.kind == Token.NAME }?.text
            when {
                body == Body.ENUM -> {
                    // Constants separated by commas, each perhaps with a value.
                    var j = i
                    while (j < tokens.size && !isMark(j, "}")) {
                        if (at(j)?.kind == Token.NAME) symbol(tokens[j], SlangSymbolKind.CONSTANT, scope!!.owner.orEmpty(), "${scope.owner}.${tokens[j].text}", scope.owner, null)
                        while (j < tokens.size && !isMark(j, ",") && !isMark(j, "}")) j = if (isMark(j, "(")) skipBalanced(j) else j + 1
                        if (isMark(j, ",")) j++
                    }
                    i = j
                    continue
                }
                keyword == "import" || keyword == "__include" -> {
                    val end = statementEnd(head)
                    val words = tokens.subList(head + 1, end.coerceAtMost(tokens.size))
                    words.firstOrNull { it.kind == Token.STRING }?.let { imports += it.text }
                        ?: words.filter { it.kind == Token.NAME }.joinToString(".") { it.text }.takeIf { it.isNotEmpty() }?.let { imports += it }
                    i = end
                    continue
                }
                keyword in DECLARES_TYPES -> {
                    var j = head + 1
                    if (keyword == "enum" && at(j)?.text == "class") j++
                    val name = at(j)?.takeIf { it.kind == Token.NAME }
                    if (name == null) {
                        i = j
                        continue
                    }
                    val kind = keyword!!
                    // On to its body, past generic arguments and what it inherits.
                    var k = j + 1
                    while (k < tokens.size && !isMark(k, "{") && !isMark(k, ";")) k = if (isMark(k, "<") || isMark(k, "(")) skipBalanced(k) else k + 1
                    if (kind != "extension" && kind != "namespace" && kind != "cbuffer") {
                        symbol(name, SlangSymbolKind.TYPE, "", "$kind ${source(j, (typeAt(j) ?: j + 1))}", owner, null, tokens[i].at, endAt(k))
                    }
                    opens = when (kind) {
                        "enum" -> Scope(Body.ENUM, name.text, 0, 0)
                        "namespace", "cbuffer" -> Scope(Body.DECLARATIONS, owner, 0, 0)
                        else -> Scope(Body.DECLARATIONS, name.text, 0, 0)
                    }
                    i = k
                    continue
                }
                keyword == "typealias" -> {
                    at(head + 1)?.takeIf { it.kind == Token.NAME }?.let { name ->
                        val end = statementEnd(head)
                        symbol(name, SlangSymbolKind.TYPE, "", source(head, end), owner, null)
                        i = end
                        continue
                    }
                }
                keyword == "typedef" -> {
                    val end = statementEnd(head)
                    at(end - 1)?.takeIf { it.kind == Token.NAME && end - 1 > head + 1 }?.let { name -> symbol(name, SlangSymbolKind.TYPE, "", source(head, end), owner, null) }
                    i = end
                    continue
                }
                keyword == "for" && isMark(head + 1, "(") -> {
                    // Its first clause declares, as a statement does: `for (int i = 0; …)`.
                    statementStart = true
                    i = head + 2
                    continue
                }
            }
            // A declaration: qualifiers, a type and a name, then what says what it is.
            var j = i
            val constant = generateSequence(j) { it + 1 }.takeWhile { at(it)?.text in QUALIFIERS }.any { at(it)?.text == "const" }
            while (at(j)?.text in QUALIFIERS) j++
            val typeStart = j
            val typeEnd = typeAt(j)
            val name = typeEnd?.let(::at)?.takeIf { it.kind == Token.NAME && it.text !in STATEMENTS && it.text !in QUALIFIERS }
            if (typeEnd == null || name == null) {
                i = maxOf(i + 1, j)
                continue
            }
            val type = source(typeStart, typeEnd)
            val after = typeEnd + 1
            val locals = scope?.takeIf { body == Body.CODE }?.let { name.at..it.end }
            if (isMark(after, "(")) {
                val close = skipBalanced(after)
                // A body follows, perhaps after a semantic, `throws` or `where`, or a `;` ends a declaration alone.
                var k = close
                while (k < tokens.size && !isMark(k, "{") && !isMark(k, ";") && !isMark(k, "}")) k++
                symbol(name, SlangSymbolKind.FUNCTION, type, source(typeStart, close), owner, locals, tokens[i].at, endAt(k))
                pendingParameters = parameters(after)
                if (isMark(k, "{")) opens = Scope(Body.CODE, owner, 0, 0)
                i = k
                continue
            }
            val declares = isMark(after, ";") || isMark(after, "=") || isMark(after, ",") || isMark(after, "[") || isMark(after, ":")
            if (!declares) {
                i = after
                continue
            }
            val kind = when {
                body == Body.CODE -> SlangSymbolKind.VARIABLE
                owner != null -> SlangSymbolKind.FIELD
                constant -> SlangSymbolKind.CONSTANT
                else -> SlangSymbolKind.VARIABLE
            }
            symbol(name, kind, type, type, owner, locals, tokens[i].at, endAt(statementEnd(after)))
            // More names of the type after commas: `float a, b = 1;`.
            var k = after
            while (k < tokens.size && !isMark(k, ";") && !isMark(k, "{") && !isMark(k, "}")) {
                if (isMark(k, "(") || isMark(k, "[")) {
                    k = skipBalanced(k)
                    continue
                }
                if (isMark(k, ",")) at(k + 1)?.takeIf { it.kind == Token.NAME }?.let { next ->
                    symbol(next, kind, type, type, owner, scope?.takeIf { body == Body.CODE }?.let { next.at..it.end })
                }
                k++
            }
            i = k
        }
        return SlangDeclarations(symbols, imports, quiet.toArray())
    }

    private class IntArrayList {
        private var items = IntArray(16)
        private var size = 0

        fun add(start: Int, last: Int) {
            if (size + 2 > items.size) items = items.copyOf(items.size * 2)
            items[size++] = start
            items[size++] = last
        }

        fun toArray(): IntArray = items.copyOf(size)
    }

    private val SPACES = Regex("\\s+")
    private val INCLUDE = Regex("""^#\s*include\s*"([^"]+)"""")

    private fun lineStarts(text: String): IntArray {
        val starts = ArrayList<Int>().apply { add(0) }
        for ((index, c) in text.withIndex()) if (c == '\n') starts += index + 1
        return starts.toIntArray()
    }

    /** Slang's tokens: names, numbers, strings (their text without quotes) and single marks; no comments or directives but `#include`. */
    private fun lex(text: String, quiet: IntArrayList): List<Lexeme> {
        val tokens = ArrayList<Lexeme>()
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
                text.startsWith("//", i) -> {
                    val end = text.indexOf('\n', i).let { if (it < 0) text.length else it }
                    quiet.add(i, end)
                    i = end
                }
                text.startsWith("/*", i) -> {
                    val close = text.indexOf("*/", i + 2)
                    quiet.add(i, if (close < 0) text.length else close + 1)
                    i = if (close < 0) text.length else close + 2
                }
                c == '#' && lineStart -> {
                    val end = text.indexOf('\n', i).let { if (it < 0) text.length else it }
                    INCLUDE.find(text.substring(i, end))?.let { match ->
                        tokens += Lexeme(Token.NAME, "__include", i)
                        tokens += Lexeme(Token.STRING, match.groupValues[1], i + match.groups[1]!!.range.first)
                        tokens += Lexeme(Token.MARK, ";", end)
                    }
                    i = end
                }
                c == '"' -> {
                    var j = i + 1
                    while (j < text.length && text[j] != '"' && text[j] != '\n') j += if (text[j] == '\\') 2 else 1
                    quiet.add(i, j.coerceAtMost(text.length))
                    tokens += Lexeme(Token.STRING, text.substring(i + 1, j.coerceAtMost(text.length)), i + 1)
                    i = (j + 1).coerceAtMost(text.length)
                }
                SlangSyntax.isIdentifierStart(c) -> {
                    var j = i + 1
                    while (j < text.length && SlangSyntax.isIdentifierPart(text[j])) j++
                    tokens += Lexeme(Token.NAME, text.substring(i, j), i)
                    i = j
                }
                c.isDigit() -> {
                    var j = i + 1
                    while (j < text.length && (text[j].isLetterOrDigit() || text[j] == '.')) j++
                    tokens += Lexeme(Token.NUMBER, text.substring(i, j), i)
                    i = j
                }
                else -> {
                    tokens += Lexeme(Token.MARK, c.toString(), i)
                    i++
                }
            }
            lineStart = false
        }
        return tokens
    }
}

/**
 * What a shader sees: its own declarations and those of every module it imports, however deep, found as slangc finds
 * them, beside the shader, in the project's `shaders` directory, in its [assets] directory and in the engine's shader
 * [modules]. Each module is read once until its file changes; [unsaved] gives the text of a module edited and not yet
 * saved, which is read in its file's place.
 */
class SlangIndex(private val assets: Path, private val modules: List<Path>, private val unsaved: (Path) -> String? = { null }) {
    private val read = HashMap<Path, Pair<FileTime, SlangDeclarations>>()

    /** The file [reference], as an import names it, is in, imported from [directory]; null where none is found. */
    fun resolve(reference: String, directory: Path): Path? {
        val relative = if (reference.endsWith(".slang")) reference else reference.replace('.', '/') + ".slang"
        for (base in listOf(directory, assets.resolve("shaders"), assets) + modules) {
            for (candidate in listOf(relative, relative.replace('_', '-'))) {
                val path = runCatching { base.resolve(candidate).normalize() }.getOrNull() ?: continue
                if (path.exists() && path.isRegularFile()) return path
            }
        }
        return null
    }

    /** [file]'s declarations, read from its unsaved text or its file; null if it cannot be read. */
    fun declarations(file: Path): SlangDeclarations? {
        unsaved(file)?.let { return SlangDeclarationReader.read(it, file) }
        val time = runCatching { Files.getLastModifiedTime(file) }.getOrNull() ?: return null
        synchronized(read) { read[file]?.takeIf { it.first == time }?.let { return it.second } }
        // As the editor holds it, its line ends `\n`, so a declaration's offset is where the editor opens it.
        val declarations = runCatching { SlangDeclarationReader.read(file.readText().replace("\r\n", "\n").replace('\r', '\n'), file) }.getOrNull() ?: return null
        synchronized(read) { read[file] = time to declarations }
        return declarations
    }

    /**
     * What [text], the content of the shader at [file], sees: its own declarations, with no file, then those of the
     * modules it imports and theirs, each with its file.
     */
    fun visible(file: Path, text: String): List<SlangSymbol> {
        val own = own(text)
        val found = ArrayList(own.symbols)
        val seen = HashSet<Path>().apply { add(file.toAbsolutePath().normalize()) }
        val pending = ArrayDeque(own.imports.map { it to file.parent })
        while (pending.isNotEmpty() && seen.size < MAX_MODULES) {
            val (reference, directory) = pending.removeFirst()
            val module = resolve(reference, directory)?.toAbsolutePath()?.normalize() ?: continue
            if (!seen.add(module)) continue
            val declarations = declarations(module) ?: continue
            found += declarations.symbols.filter { it.scope == null }
            for (next in declarations.imports) pending.addLast(next to module.parent)
        }
        return found
    }

    /** Whether a caret at [offset] in [text], a shader's content, is in a comment or a string. */
    fun inCommentOrString(text: String, offset: Int): Boolean = own(text).inCommentOrString(offset)

    /** The shader text last read and what it declares: completion and Ctrl+hover ask again and again of one text. */
    private class Own(val text: String, val declarations: SlangDeclarations)

    @Volatile
    private var lastOwn: Own? = null

    private fun own(text: String): SlangDeclarations =
        lastOwn?.takeIf { it.text === text }?.declarations ?: SlangDeclarationReader.read(text).also { lastOwn = Own(text, it) }

    /** The modules the shader at [file] imports, and theirs, however deep: the project's and the engine's, absolute. */
    fun imports(file: Path): Set<Path> {
        val start = file.toAbsolutePath().normalize()
        val seen = LinkedHashSet<Path>()
        val pending = ArrayDeque((declarations(start)?.imports ?: return seen).map { it to start.parent })
        while (pending.isNotEmpty() && seen.size < MAX_MODULES) {
            val (reference, directory) = pending.removeFirst()
            val module = resolve(reference, directory)?.toAbsolutePath()?.normalize() ?: continue
            if (module == start || !seen.add(module)) continue
            for (next in declarations(module)?.imports.orEmpty()) pending.addLast(next to module.parent)
        }
        return seen
    }

    companion object {
        /** How many modules a shader's imports are followed through, however they loop. */
        private const val MAX_MODULES = 256
    }
}

/**
 * Completion and going to definitions over a shader's [symbols] (see [SlangIndex.visible]): what fits where the caret
 * is, the names in scope or the members of what is before a dot, and where a name was declared.
 */
object SlangCompletions {
    private val VECTOR = Regex("""^(?:bool|int|uint|half|float|double)([234])$""")
    private val WRAPPERS = Regex("""^(?:ConstantBuffer|ParameterBlock|StructuredBuffer|RWStructuredBuffer|Optional|Ptr)<\s*([\w.]+)\s*>$""")

    /** The type whose members [type] has: what a buffer or block wraps, and a generic's name without its arguments. */
    fun memberType(type: String): String {
        WRAPPERS.find(type.trim())?.let { return it.groupValues[1].substringAfterLast('.') }
        return type.substringBefore('<').trim().substringAfterLast('.')
    }

    /** What was typed of the word the caret at [caret] ends, as the range completion replaces. */
    fun typed(text: String, caret: Int): IntRange {
        var start = caret.coerceIn(0, text.length)
        while (start > 0 && SlangSyntax.isIdentifierPart(text[start - 1])) start--
        return start until caret
    }

    /**
     * What completes the word being typed at [caret] in [text]: after a dot, the members of the type before it, or a
     * vector's components; otherwise the locals in scope, then the shader's and its modules' names, keywords and types.
     * Those starting with what was typed come first, then those holding it.
     */
    fun at(text: String, caret: Int, symbols: List<SlangSymbol>): List<SlangCompletion> {
        val typed = typed(text, caret)
        val prefix = text.substring(typed.first, caret)
        val dot = typed.first - 1
        val candidates: List<SlangCompletion> = if (dot >= 0 && text[dot] == '.') {
            val type = receiverType(text, dot, symbols) ?: return emptyList()
            members(type, symbols)
        } else {
            val locals = symbols.filter { it.file == null && it.scope != null && caret in it.scope && it.at < caret }.sortedByDescending { it.at }
            val names = symbols.filter { it.scope == null && it.owner == null }
            (locals + names).map { SlangCompletion(it.name, it.kind, it.detail) } +
                SlangSyntax.TYPES.map { SlangCompletion(it, SlangSymbolKind.TYPE, "built-in type") } +
                SlangSyntax.KEYWORDS.map { SlangCompletion(it, null, "keyword") }
        }
        val first = candidates.distinctBy { it.text }
        val starting = first.filter { it.text.startsWith(prefix, ignoreCase = true) }
        val holding = if (prefix.isEmpty()) emptyList() else first.filter { !it.text.startsWith(prefix, ignoreCase = true) && it.text.contains(prefix, ignoreCase = true) }
        // Those matching what was typed exactly first, names before keywords, shorter first; with nothing typed, by name.
        val order = compareBy<SlangCompletion>({ !it.text.startsWith(prefix) }, { it.kind == null }, { if (prefix.isEmpty()) 0 else it.text.length }, { it.text.lowercase() })
        return (starting.sortedWith(order) + holding.sortedWith(order)).filter { it.text != prefix }.take(MAX)
    }

    /** Where the name at [offset] in [text] was declared: a local in scope, a member of what is before its dot, or a name. */
    fun definition(text: String, offset: Int, symbols: List<SlangSymbol>): SlangSymbol? {
        val word = SlangSyntax.wordAt(text, offset) ?: return null
        val name = text.substring(word.first, word.last + 1)
        val dot = word.first - 1
        if (dot >= 0 && text[dot] == '.') {
            val type = receiverType(text, dot, symbols) ?: return null
            return symbols.firstOrNull { it.owner == type && it.name == name }
        }
        symbols.filter { it.name == name && it.file == null && it.scope != null && word.first in it.scope && it.at <= word.first }.maxByOrNull { it.at }?.let { return it }
        val named = symbols.filter { it.name == name && it.scope == null }
        return named.firstOrNull { it.owner == null && it.file == null } ?: named.firstOrNull { it.owner == null } ?: named.firstOrNull()
    }

    /** The members of [type]: its fields and methods, however many extensions add them, or a vector's components. */
    private fun members(type: String, symbols: List<SlangSymbol>): List<SlangCompletion> {
        VECTOR.find(type)?.let { match ->
            val size = match.groupValues[1].toInt()
            val xyzw = "xyzw".take(size)
            val rgba = "rgba".take(size)
            return (xyzw.map { it.toString() } + rgba.map { it.toString() } + listOf(xyzw, rgba, xyzw.take(2), xyzw.take(3), rgba.take(3)).filter { it.length in 2..size })
                .distinct().map { SlangCompletion(it, SlangSymbolKind.FIELD, "$type component") }
        }
        return symbols.filter { it.owner == type && (it.kind == SlangSymbolKind.FIELD || it.kind == SlangSymbolKind.FUNCTION || it.kind == SlangSymbolKind.CONSTANT) }
            .map { SlangCompletion(it.name, it.kind, it.detail) }
    }

    /**
     * The type of what stands before the dot at [dot]: a chain of names, `inputs.lighting.view`, each a variable,
     * parameter, field or enum, resolved one after another; null where one cannot be.
     */
    private fun receiverType(text: String, dot: Int, symbols: List<SlangSymbol>): String? {
        val chain = ArrayList<String>()
        var end = dot
        while (true) {
            var start = end
            while (start > 0 && SlangSyntax.isIdentifierPart(text[start - 1])) start--
            if (start == end) return null
            chain.add(0, text.substring(start, end))
            if (start > 0 && text[start - 1] == '.') end = start - 1 else break
        }
        val first = chain.first()
        var type = symbols.filter { it.name == first && it.file == null && it.scope != null && dot in it.scope && it.at < dot }.maxByOrNull { it.at }?.type
            ?: symbols.firstOrNull { it.name == first && it.scope == null && it.owner == null && it.kind != SlangSymbolKind.FUNCTION }?.let { if (it.kind == SlangSymbolKind.TYPE) it.name else it.type }
            ?: return null
        for (member in chain.drop(1)) {
            val owner = memberType(type)
            type = symbols.firstOrNull { it.owner == owner && it.name == member && it.kind != SlangSymbolKind.FUNCTION }?.type ?: return null
        }
        return memberType(type)
    }

    /** The most completion offers at once. */
    private const val MAX = 60
}
