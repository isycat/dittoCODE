package ditto.ide

import com.isycat.compose.ditto.Tone
import ditto.ide.code.BulbKind
import ditto.ide.code.CodeEditor
import ditto.ide.code.Place
import ditto.ide.code.TextChange
import ditto.ide.lsp.ServerAccess
import kotlinx.coroutines.launch

/**
 * The actions at the caret (Alt+Enter and the bulb) a document's language server offers: its code actions, its assists
 * and the quick fixes of the problems it reads there, listed as Kotlin's are; the edits of the one chosen are asked of
 * it then, as VS Code asks.
 */
class ServerIntentionSource(
    private val editor: CodeEditor, private val document: CodeDocument, private val documents: CodeDocuments,
    private val access: ServerAccess,
    /** Shows the expansion of the macro call at a place, which the list offers on one where the server expands macros. */
    private val expand: (Place) -> Unit = {},
    /** What changes as the server's reading of the file does (its problems), which asks for the actions again; read where the interface follows it. */
    private val reading: () -> Any?,
) : IntentionSource<ditto.ide.lsp.CodeAction> {
    // Answers come once it has read the workspace and for the text it has been told: a caret rested a moment on is asked.
    override val pause: Long get() = 60

    override fun trigger(): Any? = reading()

    override fun text(action: ditto.ide.lsp.CodeAction) = action.title

    override fun kind(action: ditto.ide.lsp.CodeAction) = if (action.fix) BulbKind.QUICK_FIX else BulbKind.INTENTION

    override suspend fun at(caret: Place, analyse: Boolean): List<ditto.ide.lsp.CodeAction>? {
        val server = access.running(document.file) ?: return null
        // Fixes of problems come first, as IntelliJ lists them; each kind in the server's own order; on a macro call,
        // showing its expansion last, as RustRover lists it.
        val actions = server.codeActions(document.file, caret).sortedBy { !it.fix }
        val macro = access.expandMacro(server, document.file, caret) ?: return actions
        return actions + ditto.ide.lsp.CodeAction("Show recursive expansion of ${macro.first}!", EXPAND, false, kotlinx.serialization.json.JsonObject(emptyMap()))
    }

    override suspend fun change(action: ditto.ide.lsp.CodeAction, text: String, caret: Place): IntentionChange? {
        if (action.kind == EXPAND) {
            expand(caret)
            return null
        }
        val made = made(action, text, caret) ?: return null
        return IntentionChange(made.edits.map { CodeEditor.Replacement(it.from, it.to, it.text) }, made.caret, made.anchor)
    }

    /** What an action does to this file: its [edits], and the selection it leaves, from [anchor] to [caret]. */
    class Made(val edits: List<ditto.ide.lsp.Edit>, val anchor: Place, val caret: Place, val named: Boolean)

    /**
     * Works out [action]'s edits (asked of the server as it is chosen) for the text [text], [caret] where the caret stood: the
     * caret goes where the server says (the first tab stop of an edit's snippet, its text selected: a name to be given), else
     * moves with the edits. Edits in other files are made in their documents, each its own undo step there.
     */
    suspend fun made(action: ditto.ide.lsp.CodeAction, text: String, caret: Place): Made? {
        val server = access.running(document.file) ?: return null
        val made = server.edits(action) ?: run {
            documents.tell("${action.title}: ${server.kind.name} gives no edits for it", Tone.Failed, document)
            return null
        }
        for ((file, edits) in made) {
            if (file == document.file) continue
            val other = documents.openFile(file) ?: continue
            other.editor.change(ditto.ide.code.EditKind.INTENTION, edits.map { CodeEditor.Replacement(it.from, it.to, it.text) }, listOf(ditto.ide.code.Selection(other.editor.primary.caret)), title = action.title)
        }
        val here = made[document.file].orEmpty().sortedBy { it.from }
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
        /** The kind of the action that shows a macro call's expansion, the editor's own, not the server's. */
        const val EXPAND = "ditto.expandMacro"
    }
}

/**
 * Extract function, introduce variable and inline by a language server: Kotlin's keys run the server's assist of that
 * name on the selection (or the caret), as one undo step; where the assist gives the new name a place (its snippet's tab
 * stop), that name is then renamed in place, as Kotlin's refactorings leave the name for the person to type.
 */
class ServerRefactoring(
    private val editor: CodeEditor, private val document: CodeDocument, private val documents: CodeDocuments, private val scope: kotlinx.coroutines.CoroutineScope,
    private val access: ServerAccess, private val source: ServerIntentionSource, private val rename: () -> Unit,
) {
    /**
     * Runs the assist whose title begins with one of [titles] (the first that does), over the selection; [nothing] is said
     * where the server offers none there. Returns the work, done once the edits are made and the rename begun.
     */
    fun run(titles: List<String>, nothing: String): kotlinx.coroutines.Job? {
        if (editor.readOnly) return null
        val selection = editor.primary
        val revision = editor.revision
        val text = editor.text
        return scope.launch {
            val server = access.running(document.file) ?: return@launch
            val offered = server.codeActions(document.file, selection.start, selection.end, only = listOf("refactor"))
            val action = titles.firstNotNullOfOrNull { title -> offered.firstOrNull { it.title.startsWith(title) } }
            if (editor.revision != revision) return@launch
            if (action == null) {
                documents.tellAt(editor, nothing, Tone.Quiet)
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
