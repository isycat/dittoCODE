package ditto.ide.code

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import toolkit.files.FilePath

/**
 * Where the program [name] is, found on the `PATH` as a terminal finds it (a Windows script of an npm tool, `.cmd`,
 * too); null where it is not installed. For a language server's [ditto.ide.lsp.ServerKind.command], which is null then.
 */
fun findProgram(name: String): String? = Programs.tool(name).takeIf { it != name }

/**
 * A formatter that is a program (gofmt, shfmt, clang-format, prettier): the text on its standard input, the formatted
 * text on its output, run in the file's directory as a terminal there would run it, found on the `PATH` as a terminal
 * finds it. [command] is the program's name and arguments for the file at a path (its name told, as `prettier
 * --stdin-filepath` takes it) with the editor's indent.
 */
class ProgramFormatter(
    override val name: String,
    private val timeoutMillis: Long = 30_000,
    private val command: (path: FilePath?, indent: String) -> List<String>,
) : CodeFormat.Formatter {
    /** Why a program left the text as it was: it could not run, or it said why. */
    class Failed(message: String) : Exception(message)

    override fun format(text: String, path: FilePath?, indent: String): Result<String> {
        val given = command(path, indent)
        val ran = Programs.run(listOf(Programs.tool(given.first())) + given.drop(1), path?.parent, input = text.encodeToByteArray(), timeoutMillis = timeoutMillis)
            ?: return Result.failure(Failed("$name could not be run (is it installed?)"))
        if (ran.exit != 0) return Result.failure(Failed(ran.err.trim().lines().firstOrNull { it.isNotBlank() } ?: "$name ended with ${ran.exit}"))
        return Result.success(ran.out.replace("\r\n", "\n"))
    }

    override suspend fun formatOffThread(text: String, path: FilePath?, indent: String): Result<Pair<String, List<CodeFormat.Edit>>> = withContext(Dispatchers.IO) {
        format(text, path, indent).map { it to CodeFormat.edits(text, it) }
    }

    override fun reason(failure: Throwable): String = "$name left it as it was: ${failure.message ?: failure::class.simpleName}"
}
