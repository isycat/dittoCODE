package ditto.ide.code

import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.launch
import ditto.ide.code.kotlin.KotlinColouring
import java.nio.file.Path

/** The problems [follow][KotlinColouring.follow] finds in [file] holding [text], once its analysis gives them. */
suspend fun kotlinProblems(file: Path, text: String, sources: Path, editor: CodeEditor = CodeEditor(text, ditto.ide.code.languages.KotlinLanguage)): List<KotlinColouring.Problem> =
    kotlinx.coroutines.coroutineScope {
        var problems: List<KotlinColouring.Problem>? = null
        val analysed = KotlinColouring.analysed
        val following = launch { KotlinColouring.follow(editor, file, sources, { emptyMap() }, failed = { throw it }, problems = { problems = it }) }
        try {
            awaitThat("the analysis's problems", step = { Snapshot.sendApplyNotifications() }) { KotlinColouring.analysed != analysed && problems != null }
            checkNotNull(problems)
        } finally {
            following.cancel()
        }
    }
