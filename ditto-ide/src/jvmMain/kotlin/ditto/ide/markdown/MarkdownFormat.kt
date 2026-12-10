package ditto.ide.markdown

import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import ditto.ide.code.CodeFormat
import java.nio.file.Path
import java.util.concurrent.Executors

/** Markdown's formatter for Format Document: Markdown All in One's table formatter ([MarkdownTableFormat]). */
object MarkdownFormat : CodeFormat.Formatter {
    override val name = "Markdown All in One's table formatter"

    private val thread = Executors.newSingleThreadExecutor { task -> Thread(task, "ditto-ide-markdown-format").apply { isDaemon = true } }
    private val dispatcher = thread.asCoroutineDispatcher()

    override fun format(text: String, file: toolkit.files.FilePath?, indent: String): Result<String> = MarkdownTableFormat.format(text)

    override suspend fun formatOffThread(text: String, file: toolkit.files.FilePath?, indent: String): Result<Pair<String, List<CodeFormat.Edit>>> = withContext(dispatcher) {
        format(text, file, indent).map { it to CodeFormat.edits(text, it) }
    }

    override fun reason(failure: Throwable): String = "the table formatter failed (${failure.message ?: failure::class.simpleName})"
}
