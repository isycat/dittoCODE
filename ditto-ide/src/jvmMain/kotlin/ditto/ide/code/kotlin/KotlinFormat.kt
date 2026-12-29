package ditto.ide.code.kotlin

import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import ditto.ide.code.CodeFormat
import java.nio.file.Path
import java.util.concurrent.Executors

/**
 * Kotlin's formatter: ktlint (Pinterest, MIT), the Kotlin standard formatter, for Reformat Code and, where chosen,
 * on save ([CodeFormat]): its own style (`ktlint_official`) unless an `.editorconfig` above the file says otherwise, as the ktlint
 * command line and its IntelliJ plugin format it. ktlint works on its own thread; its first format makes its parser,
 * which takes a second or two, so [warm] starts that early.
 */
object KotlinFormat {
    // ktlint's rules recurse over the tree, so its thread has room for deep code.
    private val thread = Executors.newSingleThreadExecutor { task -> Thread(null, task, "ditto-ide-ktlint", 64L shl 20).apply { isDaemon = true } }
    private val dispatcher = thread.asCoroutineDispatcher()

    @Volatile
    private var made = false
    private val engine by lazy { KtlintEngine.make().also { made = true } }

    /** Text ktlint cannot format, as it does not parse at [line] and [column]. */
    class DoesNotParse(val line: Int, val column: Int, cause: Throwable) : Exception(cause.message, cause)

    /** Makes ktlint's parser ready, off the caller's thread, so the first format does not wait for it. */
    fun warm() {
        thread.execute { runCatching { engine.format("fun f() = 1\n", null) } }
    }

    /**
     * [text] of the Kotlin file at [path] (whose `.editorconfig` ktlint reads; a script where it ends in `.kts`),
     * formatted by ktlint, with `\n` line breaks as the editor keeps them; a failure where ktlint cannot format it,
     * [DoesNotParse] where the text does not parse. Its indent is the `.editorconfig`'s, never the editor's.
     */
    fun format(text: String, path: Path?): Result<String> = runCatching {
        engine.format(text, path?.toAbsolutePath()).replace("\r\n", "\n").replace('\r', '\n')
    }

    fun reason(failure: Throwable): String = when (failure) {
        is DoesNotParse -> "ktlint could not read it (it does not parse at ${failure.line}:${failure.column})"
        else -> "ktlint failed (${failure.message ?: failure::class.simpleName})"
    }

    /** [format], on ktlint's own thread. */
    suspend fun formatted(text: String, path: Path?): Result<String> = withContext(dispatcher) { format(text, path) }

    /** `.editorconfig` at [path] read again, where ktlint read it before (it keeps what it read). */
    fun reloadEditorConfig(path: Path) {
        if (made) thread.execute { runCatching { engine.reloadEditorConfig(path.toAbsolutePath()) } }
    }
}
