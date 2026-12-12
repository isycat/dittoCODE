package ditto.ide.code

import androidx.compose.runtime.snapshots.Snapshot
import ditto.ide.code.kotlin.KotlinFollow
import toolkit.files.filePath
import kotlinx.coroutines.launch
import java.nio.file.Path

/** The problems [follow][KotlinFollow.follow] finds in [file] holding [text], once its analysis gives them. */
suspend fun kotlinProblems(file: Path, text: String, sources: Path, editor: CodeEditor = CodeEditor(text, ditto.ide.code.languages.KotlinLanguage)): List<ditto.ide.code.kotlin.KotlinProblem> =
    kotlinx.coroutines.coroutineScope {
        var problems: List<ditto.ide.code.kotlin.KotlinProblem>? = null
        val analysed = KotlinFollow.analysed
        val following = launch { KotlinFollow.follow(editor, KotlinFollow.newDocument(), file.filePath, sources.filePath, { emptyList() }, failed = { throw it }, problems = { problems = it }) }
        try {
            awaitThat("the analysis's problems", step = { Snapshot.sendApplyNotifications() }) { KotlinFollow.analysed != analysed && problems != null }
            checkNotNull(problems)
        } finally {
            following.cancel()
        }
    }
