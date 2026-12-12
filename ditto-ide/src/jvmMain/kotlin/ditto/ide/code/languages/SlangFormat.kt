// Ported from Slang's language server (shader-slang/slang: source/slang/slang-language-server-auto-format.cpp,
// findClangFormatTool, extractFormattingExclusionRanges and formatSource) as its VS Code extension 2.0.10 runs it
// (Apache License 2.0 WITH LLVM-exception, by the Slang authors). Notices: ditto/ide/licenses/THIRD-PARTY.txt.
package ditto.ide.code.languages

import ditto.ide.code.FormatterNames
import toolkit.files.path
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import ditto.ide.code.CodeFormat
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Slang's formatter: clang-format, run as Slang's own language server (slangd) runs it for VS Code's Format Document,
 * with the Slang extension's default settings: the file taken as C# (`--assume-filename <file>.cs`), its
 * `.clang-format` where one is in its directory or above (style `file`), else the extension's fallback style
 * ([FALLBACK_STYLE]); clang-format's replacements applied except inside `spirv_asm` blocks and except one putting a
 * `;` after a `}` on a line of its own. clang-format is found as slangd finds it ([tool]).
 */
object SlangFormat : CodeFormat.Formatter {
    override val name = FormatterNames.CLANG_FORMAT

    /** The Slang extension's `slang.format.clangFormatFallbackStyle`, by default. */
    const val FALLBACK_STYLE = "{BasedOnStyle: Microsoft, BreakBeforeBraces: Allman, ColumnLimit: 0}"

    private val thread = Executors.newSingleThreadExecutor { task -> Thread(task, "ditto-ide-clang-format").apply { isDaemon = true } }
    private val dispatcher = thread.asCoroutineDispatcher()

    /** Why clang-format left the text as it was. */
    class Failure(message: String) : Exception(message)

    override fun format(text: String, file: toolkit.files.FilePath?, indent: String): Result<String> = runCatching {
        val path = file?.path
        val bytes = text.toByteArray(Charsets.UTF_8)
        val tool = tool() ?: throw Failure("clang-format was not found (it comes with LLVM, Visual Studio and VS Code's C/C++ extension)")
        val file = (path ?: Path.of(System.getProperty("user.dir"), "untitled.slang")).toAbsolutePath()
        val command = arrayListOf(tool, "--assume-filename", "$file.cs", "--output-replacements-xml")
        if (useFallbackStyle(file)) command += listOf("-style", FALLBACK_STYLE) else command += listOf("-style", "file")
        val process = ProcessBuilder(command).directory(File(System.getProperty("user.dir"))).start()
        // The text and, as slangd writes it, a NUL after it, while the output is read, so neither waits on the other.
        val writer = Thread({ process.outputStream.use { it.write(bytes); it.write(0) } }, "ditto-ide-clang-format-input").apply { isDaemon = true; start() }
        val errors = ByteArrayOutputStream()
        val reader = Thread({ process.errorStream.transferTo(errors) }, "ditto-ide-clang-format-errors").apply { isDaemon = true; start() }
        val out = process.inputStream.readAllBytes()
        if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            throw Failure("clang-format took over $TIMEOUT_SECONDS seconds")
        }
        writer.join()
        reader.join()
        if (process.exitValue() != 0) {
            throw Failure("clang-format failed: ${errors.toString(Charsets.UTF_8).lineSequence().firstOrNull { it.isNotBlank() }?.trim() ?: "exit ${process.exitValue()}"}")
        }
        val edits = replacements(out, bytes, exclusionRanges(bytes))
        apply(bytes, edits).toString(Charsets.UTF_8)
    }

    override suspend fun formatOffThread(text: String, file: toolkit.files.FilePath?, indent: String): Result<Pair<String, List<CodeFormat.Edit>>> = withContext(dispatcher) {
        format(text, file, indent).map { it to CodeFormat.edits(text, it) }
    }

    override fun reason(failure: Throwable): String = when (failure) {
        is Failure -> failure.message.orEmpty()
        else -> "clang-format failed (${failure.message ?: failure::class.simpleName})"
    }

    /** One replacement clang-format names: [length] bytes from byte [offset] put as [text] (UTF-8). */
    class Edit(val offset: Int, val length: Int, val text: ByteArray)

    private fun apply(bytes: ByteArray, edits: List<Edit>): ByteArray {
        val out = ByteArrayOutputStream(bytes.size + bytes.size / 4)
        var at = 0
        for (edit in edits.sortedBy { it.offset }) {
            if (edit.offset < at) continue
            out.write(bytes, at, minOf(edit.offset, bytes.size) - at)
            out.write(edit.text)
            at = minOf(edit.offset + edit.length, bytes.size)
        }
        out.write(bytes, at, bytes.size - at)
        return out.toByteArray()
    }

    /**
     * Where slangd finds clang-format (`findClangFormatTool`): on `PATH`; beside Slang (here, the compiler the host program
     * carries, `ditto.ide.slangc`); else, as the Slang extension's slangd finds it from VS Code's extensions directory, the
     * clang-format of VS Code's C/C++ extension (the last `ms-vscode.cpptools-*` directory by name). Null where none is.
     */
    fun tool(): String? {
        val windows = System.getProperty("os.name").startsWith("Windows")
        val name = if (windows) "clang-format.exe" else "clang-format"
        System.getenv("PATH").orEmpty().split(File.pathSeparatorChar).filter { it.isNotEmpty() }
            .map { File(it, name) }.firstOrNull { it.isFile }?.let { return it.path }
        System.getProperty("ditto.ide.slangc")?.let { File(it).parentFile?.resolve(name) }?.takeIf { it.isFile }?.let { return it.path }
        val extensions = System.getenv("VSCODE_EXTENSIONS")?.let(::File) ?: File(System.getProperty("user.home"), ".vscode/extensions")
        return extensions.listFiles { file -> "ms-vscode.cpptools-" in file.name }.orEmpty()
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
            .map { File(it, "LLVM/bin/$name") }.lastOrNull { it.isFile }?.path
    }

    /** Whether no `.clang-format` (or `_clang_format`) is in the directory of [file] or any above it (`shouldUseFallbackStyle`). */
    private fun useFallbackStyle(file: Path): Boolean =
        generateSequence(file.parent) { it.parent }.none { Files.exists(it.resolve(".clang-format")) || Files.exists(it.resolve("_clang_format")) }

    /**
     * clang-format's replacements, from its `--output-replacements-xml` [xml], as slangd reads them: each that does
     * not start in one of the [exclusions] (byte ranges of `spirv_asm` blocks), and none putting a `;` that follows a
     * `}` onto a line of its own.
     */
    internal fun replacements(xml: ByteArray, text: ByteArray, exclusions: List<IntRange>): List<Edit> {
        val edits = ArrayList<Edit>()
        for (raw in xml.toString(Charsets.UTF_8).split('\n')) {
            var line = raw.trim()
            if (!line.startsWith("<replacement ")) continue
            line = line.substring("<replacement ".length)
            var pos = line.indexOf("offset=")
            if (pos == -1) continue
            pos += "offset=".length
            if (pos < line.length && line[pos] == '\'') pos++
            val offset = number(line, pos).first
            pos = line.indexOf("length=")
            if (pos == -1) continue
            // The ranges start a byte late, as slangd's lexer counts its first byte as 1.
            if (exclusions.any { offset >= it.first && offset < it.last }) continue
            pos += "length=".length
            if (pos < line.length && line[pos] == '\'') pos++
            val (length, after) = number(line, pos)
            line = line.substring(after)
            pos = line.indexOf('>')
            if (pos == -1) continue
            line = line.substring(pos + 1)
            val end = line.indexOf("</replacement>")
            if (end == -1) continue
            val replacement = xmlText(line.substring(0, end))
            if (offset < text.size && length == 0 && text[offset] == ';'.code.toByte() && offset > 0 && text[offset - 1] == '}'.code.toByte()) continue
            edits += Edit(offset, length, replacement)
        }
        return edits
    }

    /** The decimal number at [from] in [line], and where it ends (`StringUtil::parseIntAndAdvancePos`). */
    private fun number(line: String, from: Int): Pair<Int, Int> {
        var at = from
        var negative = false
        if (at < line.length && line[at] == '-') {
            negative = true
            at++
        }
        var value = 0
        while (at < line.length && line[at].isDigit()) value = value * 10 + (line[at++] - '0')
        return (if (negative) -value else value) to at
    }

    /** XML text with its escapes read as slangd reads them (`parseXmlText`): `&#N;` as the byte N, and the named five. */
    private fun xmlText(text: String): ByteArray {
        val out = ByteArrayOutputStream()
        var pos = 0
        while (pos < text.length) {
            if (text[pos] == '&') {
                pos++
                var end = pos
                while (end < text.length && text[end] != ';') end++
                val token = text.substring(pos, end)
                pos = end + 1
                when {
                    token.isEmpty() -> {}
                    token[0] == '#' -> number(token, 1).first.takeIf { it != 0 }?.let { out.write(it) }
                    token == "lt" -> out.write('<'.code)
                    token == "gt" -> out.write('>'.code)
                    token == "amp" -> out.write('&'.code)
                    token == "apos" -> out.write('\''.code)
                    token == "quot" -> out.write('"'.code)
                }
            } else {
                val end = text.indexOf('&', pos).let { if (it < 0) text.length else it }
                out.write(text.substring(pos, end).toByteArray(Charsets.UTF_8))
                pos = end
            }
        }
        return out.toByteArray()
    }

    /**
     * The `spirv_asm` blocks of [text] that slangd leaves alone (`extractFormattingExclusionRanges`): for each
     * `spirv_asm` followed, past spaces and comments, by a braced block, the bytes from its `{` to its `}`, each a byte
     * later, as slangd's lexer counts the text's first byte as 1.
     */
    internal fun exclusionRanges(text: ByteArray): List<IntRange> {
        val tokens = SlangTokens(text)
        val out = ArrayList<IntRange>()
        while (true) {
            val header = tokens.next() ?: break
            if (header.kind != SlangTokens.Kind.IDENTIFIER || !tokens.textIs(header, "spirv_asm")) continue
            var depth = 0
            var start: SlangTokens.Token? = null
            var end: SlangTokens.Token? = null
            while (true) {
                val token = tokens.next() ?: break
                when (token.kind) {
                    SlangTokens.Kind.RIGHT_BRACE -> {
                        depth--
                        if (depth == 0) {
                            end = token
                            break
                        }
                    }
                    SlangTokens.Kind.LEFT_BRACE -> {
                        if (depth == 0) start = token
                        depth++
                    }
                    SlangTokens.Kind.TRIVIA -> {}
                    else -> if (depth == 0) break
                }
            }
            if (end != null && start != null) out += (start.offset + 1)..(end.offset + 1)
        }
        return out
    }

    /** Slang's tokens as far as finding `spirv_asm` blocks needs: names, braces, the rest, and spaces and comments as trivia. */
    private class SlangTokens(val text: ByteArray) {
        enum class Kind { IDENTIFIER, LEFT_BRACE, RIGHT_BRACE, TRIVIA, OTHER }

        class Token(val kind: Kind, val offset: Int, val end: Int)

        private var at = 0

        fun textIs(token: Token, word: String): Boolean =
            token.end - token.offset == word.length && word.indices.all { text[token.offset + it] == word[it].code.toByte() }

        private fun byte(i: Int): Int = if (i < text.size) text[i].toInt() and 0xFF else -1

        fun next(): Token? {
            if (at >= text.size) return null
            val start = at
            val c = byte(at)
            when {
                c == ' '.code || c == '\t'.code || c == '\r'.code || c == '\n'.code -> {
                    while (byte(at).let { it == ' '.code || it == '\t'.code || it == '\r'.code || it == '\n'.code }) at++
                    return Token(Kind.TRIVIA, start, at)
                }
                c == '/'.code && byte(at + 1) == '/'.code -> {
                    while (at < text.size && byte(at) != '\n'.code) {
                        // A line comment goes on past a backslash at its line's end, as C's does.
                        if (byte(at) == '\\'.code && (byte(at + 1) == '\n'.code || byte(at + 1) == '\r'.code && byte(at + 2) == '\n'.code)) at += if (byte(at + 1) == '\r'.code) 2 else 1
                        at++
                    }
                    return Token(Kind.TRIVIA, start, at)
                }
                c == '/'.code && byte(at + 1) == '*'.code -> {
                    at += 2
                    while (at < text.size && !(byte(at) == '*'.code && byte(at + 1) == '/'.code)) at++
                    at = minOf(at + 2, text.size)
                    return Token(Kind.TRIVIA, start, at)
                }
                c == '"'.code || c == '\''.code -> {
                    at++
                    while (at < text.size && byte(at) != c && byte(at) != '\n'.code) at += if (byte(at) == '\\'.code) 2 else 1
                    at = minOf(at + 1, text.size)
                    return Token(Kind.OTHER, start, at)
                }
                c == '_'.code || c in 'a'.code..'z'.code || c in 'A'.code..'Z'.code || c >= 0x80 -> {
                    while (byte(at).let { it == '_'.code || it in 'a'.code..'z'.code || it in 'A'.code..'Z'.code || it in '0'.code..'9'.code || it >= 0x80 }) at++
                    return Token(Kind.IDENTIFIER, start, at)
                }
                c == '{'.code -> { at++; return Token(Kind.LEFT_BRACE, start, at) }
                c == '}'.code -> { at++; return Token(Kind.RIGHT_BRACE, start, at) }
                else -> { at++; return Token(Kind.OTHER, start, at) }
            }
        }
    }

    private const val TIMEOUT_SECONDS = 30L
}
