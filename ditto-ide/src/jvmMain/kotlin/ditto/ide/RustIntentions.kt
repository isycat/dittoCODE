package ditto.ide

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import ditto.ide.code.BulbKind
import ditto.ide.code.CodeEditor
import ditto.ide.code.Place
import ditto.ide.code.TextChange
import ditto.ide.code.rust.RustAnalyzer
import toolkit.files.filePath
import toolkit.files.path

/**
 * Rust's actions at the caret (Alt+Enter and the bulb): rust-analyzer's code actions, its assists and the quick fixes of the
 * problems it reads there, listed as Kotlin's are; the edits of the one chosen are asked of it then, as VS Code asks.
 */
class RustIntentionSource(
    private val editor: CodeEditor, private val document: CodeDocument, private val documents: CodeDocuments,
) : IntentionSource<RustAnalyzer.CodeAction> {
    /** Counts the times its reading of the file changed (its problems), which asks for the actions again. */
    var readings by mutableIntStateOf(0)

    // Answers come once it has read the workspace and for the text it has been told: a caret rested a moment on is asked.
    override val pause: Long get() = 60

    override fun trigger(): Any? = readings

    override fun text(action: RustAnalyzer.CodeAction) = action.title

    override fun kind(action: RustAnalyzer.CodeAction) = if (action.fix) BulbKind.QUICK_FIX else BulbKind.INTENTION

    override suspend fun at(caret: Place, analyse: Boolean): List<RustAnalyzer.CodeAction>? {
        val server = RustAnalyzer.running(document.file.path) ?: return null
        // Fixes of problems come first, as IntelliJ lists them; each kind in rust-analyzer's own order.
        return server.codeActions(document.file.path, caret).sortedBy { !it.fix }
    }

    override suspend fun change(action: RustAnalyzer.CodeAction, text: String, caret: Place): IntentionChange? {
        val server = RustAnalyzer.running(document.file.path) ?: return null
        val made = server.edits(action) ?: run {
            documents.log.warning("${action.title}: rust-analyzer gives no edits for it")
            return null
        }
        // Edits in other files are made in their documents, each its own undo step there.
        for ((file, edits) in made) {
            if (file == document.file.path) continue
            val other = documents.openFile(file.filePath) ?: continue
            other.editor.change(ditto.ide.code.EditKind.INTENTION, edits.map { CodeEditor.Replacement(it.from, it.to, it.text) }, listOf(ditto.ide.code.Selection(other.editor.primary.caret)), title = action.title)
        }
        val here = made[document.file.path].orEmpty()
        if (here.isEmpty()) return null
        var at = caret
        for (edit in here.sortedByDescending { it.from }) at = TextChange(edit.from, editor.buffer.text(edit.from, edit.to), edit.text).map(at, after = true)
        return IntentionChange(here.map { CodeEditor.Replacement(it.from, it.to, it.text) }, at)
    }
}
