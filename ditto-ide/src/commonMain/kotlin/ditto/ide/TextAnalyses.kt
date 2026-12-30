package ditto.ide

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.input.key.KeyEvent
import ditto.ide.code.Anchored
import ditto.ide.code.CheckMemory
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeLayoutInfo
import ditto.ide.code.CodeMark
import ditto.ide.code.CodeViewState
import ditto.ide.code.LinesText
import ditto.ide.code.anchoredMarks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext

/** A problem a language's own checks find in its text (TOML's, JSON's): from [start] to [end], offsets of the text. */
class TextProblem(val start: Int, val end: Int, val error: Boolean, val message: String)

/**
 * Runs [checks] over [document]'s text a moment after it stops changing, as the fold regions are read, away from the
 * interface's thread: the lines read where they lie, the pass stopped once the text changes again; its problems go to
 * [marks]. A text too large for [memory] is not checked.
 */
@Composable
fun RunChecks(document: CodeDocument, marks: DocumentMarks, memory: Int, checks: suspend (LinesText) -> List<TextProblem>) {
    if (!document.isPrimaryView) return
    val editor = document.editor
    val language = editor.language
    LaunchedEffect(editor, document.file) {
        try {
            var first = true
            snapshotFlow { editor.revision }.collectLatest { revision ->
                if (!first) delay(CodeViewState.FOLD_PAUSE_MILLIS)
                first = false
                val length = editor.buffer.length
                if (!CheckMemory.fits(length, memory)) {
                    marks.problems = Anchored.none()
                    document.hasErrors = false
                    return@collectLatest
                }
                val lines = editor.buffer.snapshot()
                val (built, hasErrors) = withContext(Dispatchers.Default) {
                    val text = LinesText(lines, length, coroutineContext[Job])
                    val found = checks(text)
                    val built = anchoredMarks(found.map { CodeMark(text.placeOf(it.start), text.placeOf(it.end), it.error, it.message) })
                    built to found.any { it.error }
                }
                if (editor.revision != revision) return@collectLatest
                marks.problems = built
                document.hasErrors = hasErrors
            }
        } finally {
            // Clear only when the last view closed or its language changed; handing off to a split view keeps the marks.
            if (document.shared.views.isEmpty() || document.editor.language !== language) {
                marks.problems = Anchored.none()
                document.hasErrors = false
            }
        }
    }
}

/** An analysis with nothing of its own beyond what it says: no keys, popups or status. */
abstract class PlainAnalysis : DocumentAnalysis {
    override fun key(event: KeyEvent): Boolean = false
    override fun typed(text: String) {}
    override fun closeCompletion() {}

    @Composable
    override fun Popups(layout: CodeLayoutInfo) {}

    @Composable
    override fun Status() {}
}

/** An analysis whose completion is [completion]: a list of words, opened as one is typed or with Ctrl+Shift+Space. */
abstract class WordsAnalysis(private val completion: WordCompletion) : PlainAnalysis() {
    @Composable
    protected fun RunCompletion() {
        LaunchedEffect(completion) { completion.follow() }
    }

    override fun key(event: KeyEvent): Boolean = completion.key(event)
    override fun typed(text: String) = completion.typed(text)
    override fun closeCompletion() = completion.close()
    override val complete: () -> Unit get() = completion::offer
    override val offered: List<String>? get() = completion.open?.offers?.map { it.text }

    @Composable
    override fun Popups(layout: CodeLayoutInfo) = completion.Popup(layout)
}

/** Selects [offset] of [editor]'s text, centred, as a jump the navigation's history can go back from. */
fun CodeDocuments.jumpTo(editor: CodeEditor, offset: Int) {
    val from = navigation.here()
    editor.selectOne(editor.buffer.placeOf(offset))
    editor.reveal(centre = true)
    navigation.jumped(from)
}
