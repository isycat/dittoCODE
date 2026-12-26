package ditto.ide.toml

import ditto.ide.Disk
import ditto.ide.code.CodeFormat
import ditto.ide.code.FormatterNames
import ditto.ide.code.SharedMap
import ditto.ide.library.ParserLibrary
import ditto.ide.schema.SchemaUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import toolkit.files.FilePath

/**
 * TOML's formatter: Taplo's own (the taplo crate, in the native IDE library, ditto-ide-native), run as Even Better TOML runs it for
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
    override val name = FormatterNames.TAPLO

    /** Whether Taplo is there: always but in a page whose program did not start the native IDE library. */
    val available: Boolean get() = ParserLibrary.available

    private class Read(val modified: Long, val answer: TomlConfigSchema?)

    private val schemas = SharedMap<Pair<FilePath, FilePath>, Read>()

    /**
     * What the nearest Taplo configuration says of [file]'s schema, as Taplo reads it (its `[[rule]]`s without `keys`,
     * then its `[schema]`); null where there is no configuration or it cannot be read. Read again as it changes.
     */
    fun configSchema(file: FilePath): TomlConfigSchema? {
        val config = config(file) ?: return null
        val modified = Disk.modified(config)
        schemas[config to file]?.takeIf { it.modified == modified }?.let { return it.answer }
        val answer = Disk.bytes(config)?.let { ParserLibrary.tomlSchema(utf8(file), it, utf8(config.parent!!)) }
        val read = answer?.let {
            val rest = it.decodeToString(1, it.size)
            when (it[0].toInt().toChar()) {
                'n' -> TomlConfigSchema(false, null)
                'o' -> TomlConfigSchema(true, null)
                'u' -> TomlConfigSchema(false, runCatching { SchemaUri(rest) }.getOrNull())
                'p' -> TomlConfigSchema(false, TomlSchema.reference(rest, config))
                else -> null
            }
        }
        schemas[config to file] = Read(modified, read)
        return read
    }

    private fun utf8(path: FilePath) = path.text.encodeToByteArray()

    /** Why Taplo left the text as it was. */
    class Failure(message: String) : Exception(message)

    /** Taplo's configuration names, looked for in this order in each directory. */
    private val CONFIG_NAMES = listOf(".taplo.toml", "taplo.toml")

    /** The configuration that holds for the file at [path]: the nearest from its directory up; null where none is. */
    fun config(path: FilePath): FilePath? = generateSequence(path.parent) { it.parent }
        .flatMap { dir -> CONFIG_NAMES.asSequence().map(dir::resolve) }
        .firstOrNull { Disk.isFile(it) }

    override fun format(text: String, path: FilePath?, indent: String): Result<String> = runCatching {
        TomlSyntax.read(text).linedTables.firstOrNull()?.let { at ->
            throw Failure("Taplo would join the lines of the inline table on line ${text.lineAt(at) + 1} (TOML 1.1), so it is left as it is")
        }
        val config = path?.let(::config)
        val answer = ParserLibrary.formatToml(
            text.encodeToByteArray(),
            path?.let(::utf8),
            indent.encodeToByteArray(),
            config?.let { Disk.bytes(it) ?: throw Failure("the Taplo configuration could not be read ($it)") },
            config?.parent?.let(::utf8),
        ) ?: throw Failure("Taplo failed")
        val result = answer.decodeToString(1, answer.size)
        if (answer[0] == '1'.code.toByte()) throw Failure("${config?.name ?: "the configuration"}: $result")
        result
    }

    override suspend fun formatOffThread(text: String, path: FilePath?, indent: String): Result<Pair<String, List<CodeFormat.Edit>>> = withContext(Dispatchers.Default) {
        format(text, path, indent).map { it to CodeFormat.edits(text, it) }
    }

    override fun reason(failure: Throwable): String = when (failure) {
        is Failure -> failure.message.orEmpty()
        else -> "Taplo failed (${failure.message ?: failure::class.simpleName})"
    }
}

/** The line (from 0) of [offset]. */
private fun String.lineAt(offset: Int): Int = (0 until offset).count { this[it] == '\n' }
