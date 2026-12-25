package ditto.ide

import com.isycat.compose.ditto.Tone
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeLayoutInfo
import ditto.ide.code.Place
import ditto.ide.code.Selection
import ditto.ide.code.kotlin.KotlinAnalyses
import ditto.ide.code.kotlin.KotlinInlined
import toolkit.files.FilePath
import toolkit.text.loc

/**
 * Inline for Kotlin, as IntelliJ's Ctrl+Alt+N ([ditto.ide.code.kotlin.KotlinInline]): the variable, property or
 * function the caret is on or names, or the lambda called where it is written, put in place of its uses. Where
 * IntelliJ's dialog asks (inline all and remove it, inline all and keep it, or inline this use only), the choices are
 * listed, the one chosen marking in the text what it changes; a local variable used once is inlined at once. What the
 * code made would break is listed before anything changes, to inline anyway or not. It is made, across every file of
 * the module it changes, as one undo step, worked out off the interface's thread.
 */
class KotlinInlineUi(private val analyses: KotlinAnalyses, private val editor: CodeEditor, private val document: CodeDocument, private val documents: CodeDocuments, private val scope: CoroutineScope) {
    /** Whether another of the editor's lists or modes holds the keys (completion or the intentions open, a rename or a refactoring under way). */
    var busy: () -> Boolean = { false }

    private val list = RefactoringChoice(editor)

    /** The list open, if one is. */
    val choice: RefactoringChoice.Choice? get() = list.choice

    private var work by mutableStateOf<Job?>(null)

    /** Whether a list holds the keys, or what to inline is being worked out or made. */
    val active: Boolean get() = list.choice != null || work?.isActive == true

    /** Starts inlining what is at the caret; returns the work of finding what it is, or null where it cannot start (the text read-only, several carets, another list open). */
    fun start(): Job? {
        if (editor.readOnly || editor.selections.size != 1 || active || busy()) return null
        val at = editor.primary.caret
        val offset = editor.buffer.offsetOf(at)
        val text = editor.text
        val revision = editor.revision
        return scope.launch {
            val offer = attempt("Working out what to inline") { analyses.inlineOffer(document.file.text, text, offset, documents.sourceDirectory?.text, documents.openKotlinTexts()) } ?: run {
                documents.tellAt(editor, "Cannot inline: the caret is not on a name of something that can be inlined", Tone.Failed)
                return@launch
            }
            if (editor.revision != revision) return@launch
            offer.why?.let { why ->
                documents.tellAt(editor, "Cannot inline: ${why.removePrefix(CANNOT).replace('\n', ' ').replaceFirstChar { it.lowercase() }}", Tone.Failed)
                return@launch
            }
            if (offer.choices.isEmpty()) return@launch inline(offset, -1, text, revision, at, offer.marks.firstOrNull().orEmpty())
            list.offer(offer.title, offer.choices, offer.marks, at, revision) { inline(offset, it, text, revision, at, offer.marks[it]) }
        }.also { work = it }
    }

    /** Inlines as the offer's [choice], asking first where the code made would have an error. */
    private fun inline(offset: Int, choice: Int, text: String, revision: Long, at: Place, marks: List<IntRange>) {
        work = scope.launch {
            val made = attempt("Inlining") { analyses.inline(document.file.text, text, offset, choice, documents.sourceDirectory?.text, documents.openKotlinTexts()) } ?: return@launch
            if (editor.revision != revision) return@launch
            made.why?.let { why ->
                documents.tellAt(editor, "Cannot inline: ${why.removePrefix(CANNOT).replace('\n', ' ').replaceFirstChar { it.lowercase() }}", Tone.Failed)
                return@launch
            }
            val conflict = made.conflict ?: return@launch apply(made, text)
            // IntelliJ's conflicts dialog: what it breaks, to inline anyway or not.
            list.offer("Problems found".loc, listOf("Inline anyway".loc, "Cancel".loc), listOf(marks, emptyList()), at, revision, chosen = 1, notes = listOf(conflict)) {
                if (it == 0) scope.launch { apply(made, text) }
            }
        }
    }

    /** Makes [made] as one step across the files it changes, the caret where the first change here begins. */
    private suspend fun apply(made: KotlinInlined, text: String) {
        if (editor.text != text) return
        val files = made.files.mapKeys { FilePath.of(it.key) }
        val first = files[document.file]?.second?.minOfOrNull { it.start }
        val skipped = ModuleChange.make(documents, document, made.title, files) { e ->
            listOf(Selection(if (first != null) e.buffer.placeOf(first) else e.primary.caret))
        }
        if (skipped.isNotEmpty()) documents.tell("${made.title} left ${skipped.distinct().joinToString()} as they were, as they changed meanwhile", Tone.Warning, document)
        editor.reveal()
    }

    private suspend fun <T> attempt(what: String, work: suspend () -> T): T? = try {
        work()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        documents.tellFailed(what, document, failure)
        null
    }

    /** Ends whatever is under way: the list closed, the work cancelled. Another refactoring starting, or the tab closing, ends it. */
    fun finish() {
        work?.cancel()
        list.close()
    }

    /** Follows the text and the caret: the list closes once either moves. */
    suspend fun follow() {
        snapshotFlow { editor.selections to editor.revision }.collect { (_, revision) -> list.followed(revision) }
    }

    /** While the list is open, its keys; else Ctrl+Alt+N (Cmd+Alt+N on macOS), IntelliJ's, where the host's keymap does not have the command. */
    fun key(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown) return false
        if (list.choice != null) return list.key(event)
        val chord = event.key == Key.N && event.isAltPressed && !event.isShiftPressed && (event.isCtrlPressed != event.isMetaPressed)
        if (!chord || CodeEditor.INLINE in editor.keymapCommands) return false
        start()
        return true
    }

    /** The list open, under the line it is for. */
    @Composable
    fun Popup(layout: CodeLayoutInfo) {
        list.Popup(layout)
    }

    private companion object {
        const val CANNOT = "Cannot perform refactoring.\n"
    }
}
