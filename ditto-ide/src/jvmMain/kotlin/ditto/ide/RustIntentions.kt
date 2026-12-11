package ditto.ide

import ditto.ide.code.BulbKind
import ditto.ide.code.CodeEditor
import ditto.ide.code.Place
import ditto.ide.code.TextChange
import ditto.ide.code.rust.RustAnalyzer
import toolkit.files.filePath
import kotlinx.coroutines.launch
import toolkit.files.path

/**
 * Rust's actions at the caret (Alt+Enter and the bulb): rust-analyzer's code actions, its assists and the quick fixes of the
 * problems it reads there, listed as Kotlin's are; the edits of the one chosen are asked of it then, as VS Code asks.
 */
class RustIntentionSource(
    private val editor: CodeEditor, private val document: CodeDocument, private val documents: CodeDocuments,
    /** Shows the expansion of the macro call at a place, which the list offers on one. */
    private val expand: (Place) -> Unit = {},
    /** What changes as rust-analyzer's reading of the file does (its problems), which asks for the actions again; read where the interface follows it. */
    private val reading: () -> Any?,
) : IntentionSource<RustAnalyzer.CodeAction> {
    // Answers come once it has read the workspace and for the text it has been told: a caret rested a moment on is asked.
    override val pause: Long get() = 60

    override fun trigger(): Any? = reading()

    override fun text(action: RustAnalyzer.CodeAction) = action.title

    override fun kind(action: RustAnalyzer.CodeAction) = if (action.fix) BulbKind.QUICK_FIX else BulbKind.INTENTION

    override suspend fun at(caret: Place, analyse: Boolean): List<RustAnalyzer.CodeAction>? {
        val server = RustAnalyzer.running(document.file.path) ?: return null
        // Fixes of problems come first, as IntelliJ lists them; each kind in rust-analyzer's own order; on a macro call,
        // showing its expansion last, as RustRover lists it.
        val actions = server.codeActions(document.file.path, caret).sortedBy { !it.fix }
        val macro = server.expandMacro(document.file.path, caret) ?: return actions
        return actions + RustAnalyzer.CodeAction("Show recursive expansion of ${macro.first}!", EXPAND, false, kotlinx.serialization.json.JsonObject(emptyMap()))
    }

    override suspend fun change(action: RustAnalyzer.CodeAction, text: String, caret: Place): IntentionChange? {
        if (action.kind == EXPAND) {
            expand(caret)
            return null
        }
        val made = made(action, text, caret) ?: return null
        return IntentionChange(made.edits.map { CodeEditor.Replacement(it.from, it.to, it.text) }, made.caret, made.anchor)
    }

    /** What an action does to this file: its [edits], and the selection it leaves, from [anchor] to [caret]. */
    class Made(val edits: List<RustAnalyzer.Edit>, val anchor: Place, val caret: Place, val named: Boolean)

    /**
     * Works out [action]'s edits (asked of rust-analyzer as it is chosen) for the text [text], [caret] where the caret stood: the
     * caret goes where rust-analyzer says (the first tab stop of an edit's snippet, its text selected: a name to be given), else
     * moves with the edits. Edits in other files are made in their documents, each its own undo step there.
     */
    suspend fun made(action: RustAnalyzer.CodeAction, text: String, caret: Place): Made? {
        val server = RustAnalyzer.running(document.file.path) ?: return null
        val made = server.edits(action) ?: run {
            documents.log.warning("${action.title}: rust-analyzer gives no edits for it")
            return null
        }
        for ((file, edits) in made) {
            if (file == document.file.path) continue
            val other = documents.openFile(file.filePath) ?: continue
            other.editor.change(ditto.ide.code.EditKind.INTENTION, edits.map { CodeEditor.Replacement(it.from, it.to, it.text) }, listOf(ditto.ide.code.Selection(other.editor.primary.caret)), title = action.title)
        }
        val here = made[document.file.path].orEmpty().sortedBy { it.from }
        if (here.isEmpty()) return null
        val buffer = editor.buffer
        // The text after the edits, as offsets: where each edit's tab stop lands in it.
        val out = StringBuilder()
        var read = 0
        var stop: IntRange? = null
        for (edit in here) {
            val from = buffer.offsetOf(edit.from)
            out.append(text, read, from)
            if (stop == null && edit.stop != null) stop = (out.length + edit.stop.first) until (out.length + edit.stop.last + 1)
            out.append(edit.text)
            read = buffer.offsetOf(edit.to)
        }
        out.append(text, read, text.length)
        if (stop != null) return Made(here, placeIn(out, stop.first), placeIn(out, stop.last + 1), named = true)
        var at = caret
        for (edit in here.sortedByDescending { it.from }) at = TextChange(edit.from, buffer.text(edit.from, edit.to), edit.text).map(at, after = true)
        return Made(here, at, at, named = false)
    }

    private fun placeIn(text: CharSequence, offset: Int): Place {
        var line = 0
        var start = 0
        for (i in 0 until offset.coerceIn(0, text.length)) if (text[i] == '\n') { line++; start = i + 1 }
        return Place(line, offset.coerceIn(0, text.length) - start)
    }

    private companion object {
        /** The kind of the action that shows a macro call's expansion, the editor's own, not rust-analyzer's. */
        const val EXPAND = "ditto.expandMacro"
    }
}

/**
 * Extract function, introduce variable and inline in Rust: Kotlin's keys run rust-analyzer's assist of that name on the
 * selection (or the caret), as one undo step; where the assist gives the new name a place (its snippet's tab stop), that
 * name is then renamed in place, as Kotlin's refactorings leave the name for the person to type.
 */
class RustRefactoring(
    private val editor: CodeEditor, private val document: CodeDocument, private val scope: kotlinx.coroutines.CoroutineScope,
    private val source: RustIntentionSource, private val rename: () -> Unit,
) {
    /**
     * Runs the assist whose title begins with one of [titles] (the first that does), over the selection; [nothing] is said
     * where rust-analyzer offers none there. Returns the work, done once the edits are made and the rename begun.
     */
    fun run(titles: List<String>, nothing: String): kotlinx.coroutines.Job? {
        if (editor.readOnly) return null
        val selection = editor.primary
        val revision = editor.revision
        val text = editor.text
        return scope.launch {
            val server = RustAnalyzer.running(document.file.path) ?: return@launch
            val offered = server.codeActions(document.file.path, selection.start, selection.end, only = listOf("refactor"))
            val action = titles.firstNotNullOfOrNull { title -> offered.firstOrNull { it.title.startsWith(title) } }
            if (editor.revision != revision) return@launch
            if (action == null) {
                editor.hint = nothing
                return@launch
            }
            val made = source.made(action, text, selection.caret) ?: return@launch
            if (editor.revision != revision) return@launch
            val start = made.anchor
            editor.change(
                ditto.ide.code.EditKind.INTENTION, made.edits.map { CodeEditor.Replacement(it.from, it.to, it.text) },
                // A name to give is begun in place at its first letter, not selected: the rename selects it.
                listOf(ditto.ide.code.Selection(if (made.named) start else made.caret)), title = action.title,
            )
            if (made.named) rename()
        }
    }
}
