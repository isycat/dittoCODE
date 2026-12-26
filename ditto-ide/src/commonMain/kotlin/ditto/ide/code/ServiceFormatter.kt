package ditto.ide.code

import ditto.ide.AnalysisServices
import ditto.ide.canWait
import ditto.ide.runBlockingDesktop
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.concurrent.Volatile
import toolkit.files.FilePath

/** ktlint for [language], where the program's analysis runs ([LanguageFormats]): not started before a first format, or [warm]. */
internal class ServiceFormatter(private val language: Language, override val name: String, private val formats: LanguageFormats) : CodeFormat.Formatter {
    override fun format(text: String, path: FilePath?, indent: String): Result<String> =
        // A page's one thread can't wait for its worker: a file written at once, as closing writes it, stays as typed.
        if (!canWait) Result.failure(Unformatted("a browser formats only what is saved while it stays open"))
        else runBlockingDesktop { formatted(text, path, indent) }

    override suspend fun formatOffThread(text: String, path: FilePath?, indent: String): Result<Pair<String, List<CodeFormat.Edit>>> {
        val formatted = formatted(text, path, indent)
        return withContext(Dispatchers.Default) { formatted.map { it to CodeFormat.edits(text, it) } }
    }

    private suspend fun formatted(text: String, path: FilePath?, indent: String): Result<String> {
        rereading?.join()
        used = true
        val answer = try {
            formats.format(language.id, text, path?.text, indent)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            return Result.failure(failure)
        }
        return answer.text?.let { Result.success(it) } ?: Result.failure(Unformatted(answer.reason ?: "$name failed"))
    }

    override fun reason(failure: Throwable): String = (failure as? Unformatted)?.message ?: "$name failed (${failure.message})"

    override fun warm() {
        scope.launch { runCatching { formats.warm(language.id) } }
    }

    private class Unformatted(message: String) : Exception(message)

    companion object {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        private val service by lazy { AnalysisServices.of(LanguageFormatsCodec, LanguageFormatsCodec.IMPLEMENTATION) }

        // ktlint keeps each `.editorconfig` it read: one that has formatted nothing read none, and isn't started to be told.
        @Volatile
        private var used = false

        // What tells it of a saved one, which the next format waits for.
        @Volatile
        private var rereading: Job? = null

        /** [language]'s formatter named [name]; null where the program can't run it. */
        fun of(language: Language, name: String): ServiceFormatter? = if (AnalysisServices.available) ServiceFormatter(language, name, service) else null

        /** The `.editorconfig` at [file] was saved: it is read again for the next format. */
        fun editorConfigSaved(file: FilePath) {
            if (!used) return
            val before = rereading
            rereading = scope.launch {
                before?.join()
                runCatching { service.editorConfigSaved(file.text) }
            }
        }
    }
}
