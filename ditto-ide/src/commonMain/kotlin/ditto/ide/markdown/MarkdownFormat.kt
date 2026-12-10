package ditto.ide.markdown

import kotlinx.coroutines.Dispatchers
import ditto.ide.code.CodeFormat
import kotlinx.coroutines.withContext

/** Markdown's formatter for Format Document: Markdown All in One's table formatter ([MarkdownTableFormat]). */
object MarkdownFormat : CodeFormat.Formatter {
    override val name = "Markdown All in One's table formatter"

    // One at a time, off the interface's thread, on the shared pool.
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val dispatcher = Dispatchers.Default.limitedParallelism(1)

    override fun format(text: String, file: toolkit.files.FilePath?, indent: String): Result<String> = MarkdownTableFormat.format(text)

    override suspend fun formatOffThread(text: String, file: toolkit.files.FilePath?, indent: String): Result<Pair<String, List<CodeFormat.Edit>>> = withContext(dispatcher) {
        format(text, file, indent).map { it to CodeFormat.edits(text, it) }
    }

    override fun reason(failure: Throwable): String = "the table formatter failed (${failure.message ?: failure::class.simpleName})"
}
