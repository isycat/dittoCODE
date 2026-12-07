package ditto.ide

import ditto.ide.code.CodeChord
import ditto.ide.code.CodeEditor
import java.awt.event.KeyEvent
import toolkit.text.SourceText

/**
 * One of a code document's commands that its views know rather than its editor ([CodeCommands]): going to a definition,
 * finding usages, and the refactorings. What the keys page and quick search call it ([title], [explains]), the keys it
 * has until the person chooses others ([chords], as IntelliJ IDEA binds them), and whether it [writes] the text.
 */
class DocumentCommand internal constructor(
    val id: String,
    val title: SourceText,
    val explains: SourceText,
    val chords: List<CodeChord>,
    val writes: Boolean,
    private val action: (CodeCommands) -> ((CodeDocument) -> Unit)?,
) {
    /** Whether it can run on [document] now: its language has it, and it does not write to a read-only document. */
    fun canRun(document: CodeDocument): Boolean = action(document.commands) != null && !(writes && document.readOnly)

    /** Runs it on [document], at its caret, where it can. */
    fun run(document: CodeDocument) {
        if (canRun(document)) action(document.commands)?.invoke(document)
    }
}

/** Every [DocumentCommand], in the order the keys page and the right-click menu list them. */
object DocumentCommands {
    private fun ctrlAlt(key: Int) = CodeChord(key, ctrl = true, alt = true)

    val ALL: List<DocumentCommand> = listOf(
        DocumentCommand(
            CodeEditor.GO_TO_DEFINITION, "Go to definition", "Goes to where the name at the caret was declared",
            listOf(CodeChord(KeyEvent.VK_F12), CodeChord(KeyEvent.VK_B, ctrl = true), CodeChord(KeyEvent.VK_ENTER, ctrl = true)), writes = false,
        ) { c -> c.goToDefinition?.let { go -> { d: CodeDocument -> go(d.editor.primary.caret) } } },
        DocumentCommand(
            CodeEditor.FIND_USAGES, "Find usages", "Lists every use of the name at the caret in the project",
            listOf(CodeChord(KeyEvent.VK_F7, alt = true)), writes = false,
        ) { c -> c.findUsages?.let { find -> { d: CodeDocument -> find(d.editor.primary.caret) } } },
        DocumentCommand(
            CodeEditor.RENAME, "Rename", "Renames the name at the caret, everywhere it is used",
            listOf(CodeChord(KeyEvent.VK_F2), CodeChord(KeyEvent.VK_F6, shift = true)), writes = true,
        ) { c -> c.rename?.let { rename -> { _: CodeDocument -> rename() } } },
        DocumentCommand(
            CodeEditor.INTRODUCE_VARIABLE, "Introduce variable", "Puts the selected expression, or one at the caret, in a new variable and uses it in its place",
            listOf(ctrlAlt(KeyEvent.VK_V)), writes = true,
        ) { c -> c.introduceVariable?.let { make -> { _: CodeDocument -> make() } } },
        DocumentCommand(
            CodeEditor.EXTRACT_FUNCTION, "Extract function", "Puts the selected code, or an expression at the caret, in a new function and calls it in its place",
            listOf(ctrlAlt(KeyEvent.VK_M)), writes = true,
        ) { c -> c.extractFunction?.let { make -> { _: CodeDocument -> make() } } },
        DocumentCommand(
            CodeEditor.INLINE, "Inline", "Puts what the variable, property or function at the caret stands for in place of its uses",
            listOf(ctrlAlt(KeyEvent.VK_N)), writes = true,
        ) { c -> c.inline?.let { make -> { _: CodeDocument -> make() } } },
    )

    private val byId = ALL.associateBy { it.id }

    /** The command named [id], or null where none is. */
    fun find(id: String): DocumentCommand? = byId[id]
}
