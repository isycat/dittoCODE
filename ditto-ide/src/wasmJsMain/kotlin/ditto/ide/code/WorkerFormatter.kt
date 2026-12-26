package ditto.ide.code

import ditto.ide.code.kotlin.PageKotlin
import ditto.ide.code.kotlin.PageWorker
import ditto.ide.code.kotlin.kotlinInPage
import kotlinx.coroutines.CancellationException
import toolkit.files.FilePath

actual fun jvmFormatter(language: Language, name: String): CodeFormat.Formatter? =
    WorkerFormatter.takeIf { kotlinInPage && name == FormatterNames.KTLINT }

/** ktlint, run in the page's worker as the desktop runs it. The worker is told each `.editorconfig` with the page's other files. */
private object WorkerFormatter : CodeFormat.Formatter {
    override val name = FormatterNames.KTLINT
    private val formats = LanguageFormatsCodec.client(PageWorker.service(PageKotlin.FORMATS))

    // The page's one thread can't wait for its worker: a file written at once, as closing writes it, stays as typed.
    override fun format(text: String, path: FilePath?, indent: String): Result<String> =
        Result.failure(Unformatted("a browser formats only what is saved while it stays open"))

    override suspend fun formatOffThread(text: String, path: FilePath?, indent: String): Result<Pair<String, List<CodeFormat.Edit>>> = try {
        val answer = formats.format("kotlin", text, path?.text, indent)
        answer.text?.let { Result.success(it to CodeFormat.edits(text, it)) } ?: Result.failure(Unformatted(answer.reason ?: "$name failed"))
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        Result.failure(failure)
    }

    override fun reason(failure: Throwable): String = (failure as? Unformatted)?.message ?: "$name failed (${failure.message})"

    private class Unformatted(message: String) : Exception(message)
}
