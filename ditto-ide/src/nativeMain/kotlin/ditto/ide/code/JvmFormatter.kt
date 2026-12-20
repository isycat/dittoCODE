package ditto.ide.code

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import toolkit.files.FilePath

/** [language]'s formatter named [name], run on the JVM the program starts inside itself ([LanguageFormats]). */
internal class JvmFormatter(
    private val language: Language,
    override val name: String,
    private val onFormatted: () -> Unit = {},
    private val formats: () -> LanguageFormats?,
) : CodeFormat.Formatter {
    // Saving waits for its format, as the JVM program's does.
    override fun format(text: String, path: FilePath?, indent: String): Result<String> = runBlocking { formatted(text, path, indent) }

    override suspend fun formatOffThread(text: String, path: FilePath?, indent: String): Result<Pair<String, List<CodeFormat.Edit>>> {
        val formatted = formatted(text, path, indent)
        return withContext(Dispatchers.Default) { formatted.map { it to CodeFormat.edits(text, it) } }
    }

    private suspend fun formatted(text: String, path: FilePath?, indent: String): Result<String> {
        val service = withContext(Dispatchers.Default) { formats() }
            ?: return Result.failure(Unformatted("This installation has no JVM runtime"))
        onFormatted()
        val answer = try {
            service.format(language.id, text, path?.text, indent)
        } catch (failure: Exception) {
            if (failure is kotlinx.coroutines.CancellationException) throw failure
            return Result.failure(Unformatted("the JVM ${language.displayName} is formatted in failed (${failure.message})"))
        }
        return answer.text?.let { Result.success(it) } ?: Result.failure(Unformatted(answer.reason ?: "$name failed"))
    }

    override fun reason(failure: Throwable): String = (failure as? Unformatted)?.message ?: "$name failed (${failure.message})"

    override fun warm() {
        warming.launch { runCatching { formats()?.warm(language.id) } }
    }

    private class Unformatted(message: String) : Exception(message)

    private companion object {
        val warming = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Default)
    }
}
