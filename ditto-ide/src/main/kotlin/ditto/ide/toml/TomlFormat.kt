package ditto.ide.toml

import ditto.ide.code.CodeFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import toolkit.libraries.NativeLibraries
import java.nio.file.Files
import java.nio.file.Path

/**
 * TOML's formatter: Taplo's own (the taplo crate, in the IDE's native library), run as Even Better TOML runs it for
 * VS Code's Format Document: the editor's indent, then the `[formatting]` of the nearest `.taplo.toml` or `taplo.toml`
 * (from the file's directory up), then that of each `[[rule]]` whose `include` and not `exclude` match the file, a rule
 * with `keys` for those keys alone, laid over the rest. A file the configuration's own `include` / `exclude` leaves out
 * is not formatted, as Taplo leaves it. Parts that do not parse are left as they are. Taplo reads TOML 1.0, and joins
 * the lines of an inline table over lines (TOML 1.1), dropping its comments: a text with one is left as it is, and the
 * reason says on which line. The nearest configuration is read, its globs joined to its own directory; Taplo reads
 * the workspace root's alone, so the two agree where it sits at the project's root, and a nested one holds here too, as
 * a nested `.editorconfig` does. Unlike VS Code, which tells Taplo
 * `files.insertFinalNewline` (off by default, so Taplo there removes the last line break), the text keeps Taplo's own
 * default: one final line break, unless the configuration says `trailing_newline = false`.
 */
object TomlFormat : CodeFormat.Formatter {
    override val name = "Taplo"

    init {
        val library = NativeLibraries.file(TomlFormat::class.java, "ditto/ide/native", "ditto-ide")
            ?: throw IllegalStateException("this build carries no native IDE library for ${NativeLibraries.platform()}")
        System.load(library.toAbsolutePath().toString())
    }

    /**
     * [text] formatted by Taplo, with the file's [path], the editor's [indent] and the configuration's text and directory
     * (null where there is none), all UTF-8: `0` and the formatted text, or `1` and why the configuration could not be
     * read; null where a text is not UTF-8 or the formatter failed.
     */
    @JvmStatic
    external fun taplo(text: ByteArray, path: ByteArray?, indent: ByteArray, config: ByteArray?, configDir: ByteArray?): ByteArray?

    /** Why Taplo left the text as it was. */
    class Failure(message: String) : Exception(message)

    /** Taplo's configuration names, looked for in this order in each directory. */
    private val CONFIG_NAMES = listOf(".taplo.toml", "taplo.toml")

    /** The configuration that holds for the file at [path]: the nearest from its directory up; null where none is. */
    fun config(path: Path): Path? = generateSequence(path.toAbsolutePath().parent) { it.parent }
        .flatMap { dir -> CONFIG_NAMES.asSequence().map(dir::resolve) }
        .firstOrNull { Files.isRegularFile(it) }

    override fun format(text: String, path: Path?, indent: String): Result<String> = runCatching {
        TomlSyntax.read(text).linedTables.firstOrNull()?.let { at ->
            throw Failure("Taplo would join the lines of the inline table on line ${text.lineAt(at) + 1} (TOML 1.1), so it is left as it is")
        }
        val config = path?.let(::config)
        val answer = taplo(
            text.encodeToByteArray(),
            path?.toAbsolutePath()?.toString()?.encodeToByteArray(),
            indent.encodeToByteArray(),
            config?.let { Files.readAllBytes(it) },
            config?.parent?.toString()?.encodeToByteArray(),
        ) ?: throw Failure("Taplo failed")
        val result = answer.decodeToString(1, answer.size)
        if (answer[0] == '1'.code.toByte()) throw Failure("${config?.fileName ?: "the configuration"}: $result")
        result
    }

    override suspend fun formatOffThread(text: String, path: Path?, indent: String): Result<Pair<String, List<CodeFormat.Edit>>> = withContext(Dispatchers.Default) {
        format(text, path, indent).map { it to CodeFormat.edits(text, it) }
    }

    override fun reason(failure: Throwable): String = when (failure) {
        is Failure -> failure.message.orEmpty()
        is java.io.IOException -> "the Taplo configuration could not be read (${failure.message})"
        else -> "Taplo failed (${failure.message ?: failure::class.simpleName})"
    }
}

/** The line (from 0) of [offset]. */
private fun String.lineAt(offset: Int): Int = (0 until offset).count { this[it] == '\n' }
