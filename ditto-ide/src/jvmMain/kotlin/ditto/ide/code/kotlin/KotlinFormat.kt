package ditto.ide.code.kotlin

import ditto.ide.code.FormatterNames
import toolkit.files.path
import com.pinterest.ktlint.rule.engine.api.Code
import com.pinterest.ktlint.rule.engine.api.KtLintParseException
import com.pinterest.ktlint.rule.engine.api.KtLintRuleEngine
import com.pinterest.ktlint.ruleset.standard.StandardRuleSetProvider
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
object KotlinFormat : CodeFormat.Formatter {
    override val name = FormatterNames.KTLINT

    // ktlint's rules recurse over the tree, so its thread has room for deep code.
    private val thread = Executors.newSingleThreadExecutor { task -> Thread(null, task, "ditto-ide-ktlint", 64L shl 20).apply { isDaemon = true } }
    private val dispatcher = thread.asCoroutineDispatcher()

    @Volatile
    private var made = false
    private val engine by lazy { KtLintRuleEngine(ruleProviders = StandardRuleSetProvider().getRuleProviders()).also { made = true } }

    /** Makes ktlint's parser ready, off the caller's thread, so the first format does not wait for it. */
    override fun warm() {
        thread.execute { runCatching { engine.format(Code.fromSnippet("fun f() = 1\n")) { _, _ -> } } }
    }

    /**
     * [text] of the Kotlin file at [path] (whose `.editorconfig` ktlint reads; a script where it ends in `.kts`),
     * formatted by ktlint, with `\n` line breaks as the editor keeps them; a failure where ktlint cannot format it,
     * a [KtLintParseException] where the text does not parse.
     */
    /** ktlint takes its indent from the `.editorconfig`, never the editor's. */
    override fun format(text: String, file: toolkit.files.FilePath?, indent: String): Result<String> = runCatching {
        val path = file?.path
        engine.format(Code.fromSnippetWithPath(text, path?.toAbsolutePath())) { _, _ -> }.replace("\r\n", "\n").replace('\r', '\n')
    }

    override fun reason(failure: Throwable): String = when (failure) {
        is KtLintParseException -> "ktlint could not read it (it does not parse at ${failure.line}:${failure.col})"
        else -> "ktlint failed (${failure.message ?: failure::class.simpleName})"
    }

    override suspend fun formatOffThread(text: String, file: toolkit.files.FilePath?, indent: String): Result<Pair<String, List<CodeFormat.Edit>>> = withContext(dispatcher) {
        format(text, file, indent).map { it to CodeFormat.edits(text, it) }
    }

    /** `.editorconfig` at [path] read again, where ktlint read it before (it keeps what it read). */
    fun reloadEditorConfig(path: Path) {
        if (made) thread.execute { runCatching { engine.reloadEditorConfigFile(path.toAbsolutePath()) } }
    }
}
