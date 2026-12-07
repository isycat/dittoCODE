package ditto.ide.code

import java.awt.event.KeyEvent.VK_ADD
import java.awt.event.KeyEvent.VK_BACK_SPACE
import java.awt.event.KeyEvent.VK_C
import java.awt.event.KeyEvent.VK_D
import java.awt.event.KeyEvent.VK_DELETE
import java.awt.event.KeyEvent.VK_DOWN
import java.awt.event.KeyEvent.VK_END
import java.awt.event.KeyEvent.VK_ENTER
import java.awt.event.KeyEvent.VK_EQUALS
import java.awt.event.KeyEvent.VK_ESCAPE
import java.awt.event.KeyEvent.VK_G
import java.awt.event.KeyEvent.VK_HOME
import java.awt.event.KeyEvent.VK_INSERT
import java.awt.event.KeyEvent.VK_J
import java.awt.event.KeyEvent.VK_K
import java.awt.event.KeyEvent.VK_LEFT
import java.awt.event.KeyEvent.VK_MINUS
import java.awt.event.KeyEvent.VK_PAGE_DOWN
import java.awt.event.KeyEvent.VK_PAGE_UP
import java.awt.event.KeyEvent.VK_PERIOD
import java.awt.event.KeyEvent.VK_PLUS
import java.awt.event.KeyEvent.VK_RIGHT
import java.awt.event.KeyEvent.VK_SLASH
import java.awt.event.KeyEvent.VK_SUBTRACT
import java.awt.event.KeyEvent.VK_TAB
import java.awt.event.KeyEvent.VK_UP
import java.awt.event.KeyEvent.VK_V
import java.awt.event.KeyEvent.VK_X
import java.awt.event.KeyEvent.VK_Y
import java.awt.event.KeyEvent.VK_Z
import toolkit.text.SourceText

/** A key with the modifiers held, as a code editor command's default: AWT's key code, Ctrl (Cmd on macOS), Shift and Alt. */
class CodeChord(val key: Int, val ctrl: Boolean = false, val shift: Boolean = false, val alt: Boolean = false) {
    override fun equals(other: Any?) = other is CodeChord && key == other.key && ctrl == other.ctrl && shift == other.shift && alt == other.alt

    override fun hashCode() = ((key * 31 + ctrl.hashCode()) * 31 + shift.hashCode()) * 31 + alt.hashCode()

    override fun toString() = buildString {
        if (ctrl) append("Ctrl+")
        if (alt) append("Alt+")
        if (shift) append("Shift+")
        append(java.awt.event.KeyEvent.getKeyText(key))
    }
}

/**
 * One of a code editor's commands: what the keys page calls it ([title], [explains], [family]), the keys it has until
 * the person chooses others ([chords], as VS Code and JetBrains IDEs bind them where they agree), and what it does in
 * an editor shown in a view. [run] says whether it did anything; where [applies] says it would not, its keys go on to
 * what is round the editor. [writes] commands change the text, and do nothing in a read-only editor. [extends] ones
 * select, and carry IntelliJ's caret cloning on after them.
 */
class CodeKeyCommand internal constructor(
    val id: String,
    val title: SourceText,
    val explains: SourceText,
    val family: SourceText,
    val chords: List<CodeChord>,
    val writes: Boolean = false,
    internal val extends: Boolean = false,
    internal val applies: (CodeEditor) -> Boolean = { true },
    internal val run: (CodeEditor, KeyView?) -> Boolean,
) {
    /** Whether it can run in [editor] now: it applies, and it does not write to a read-only editor. */
    fun canRun(editor: CodeEditor): Boolean = CodeKeys.applies(editor, this)

    /** Runs it in [editor], in the view the editor is shown in; whether it did anything. */
    fun perform(editor: CodeEditor): Boolean = CodeKeys.run(editor, this, editor.keyboardIn)
}

/**
 * Every key of the code editor as a command, by [id][CodeKeyCommand.id]: moving and selecting, carets, lines, editing,
 * folding, wrapping and undo. A host with a keymap answers them in the editor's place (`CodeEditor.keymapCommands`), so
 * a key the person rebinds leaves its old one; an editor without one answers their defaults itself. Typing, Ctrl pressed
 * twice and held (a gesture, not a chord) and going to a definition (the host's) are not among them.
 */
object CodeKeyCommands {
    private fun key(code: Int) = CodeChord(code)
    private fun ctrl(code: Int, shift: Boolean = false, alt: Boolean = false) = CodeChord(code, ctrl = true, shift = shift, alt = alt)
    private fun shift(code: Int) = CodeChord(code, shift = true)
    private fun alt(code: Int, shift: Boolean = false) = CodeChord(code, alt = true, shift = shift)

    private const val MOVE: SourceText = "Move and select"
    private const val CARETS: SourceText = "Carets"
    private const val LINES: SourceText = "Lines"
    private const val EDIT: SourceText = "Edit"
    private const val FOLD: SourceText = "Folding"
    private const val VIEW: SourceText = "View"

    /** A selection by characters or rows, a rectangle in column selection mode. */
    private fun select(editor: CodeEditor, rows: Int, cells: Int, move: () -> Unit) {
        if (editor.columnMode) CodeCarets.extendBlock(editor, rows, cells) else move()
    }

    /** [lines] down (up where less than 0) by a view's height, the view scrolled with them. */
    private fun page(editor: CodeEditor, view: KeyView?, down: Boolean, extend: Boolean): Boolean {
        val lines = (view?.linesInSight ?: return false) * if (down) 1 else -1
        CodeActions.moveVertical(editor, lines, extend = extend)
        view.scrollBy(0f, lines * view.lineHeight)
        return true
    }

    private val hasFolds: (CodeEditor) -> Boolean = { it.folds.all.isNotEmpty() }

    val ALL: List<CodeKeyCommand> = listOf(
        CodeKeyCommand("caret-left", "Caret left", "Moves the carets a character left", MOVE, listOf(key(VK_LEFT))) { e, _ ->
            CodeActions.moveHorizontal(e, right = false, word = false, extend = false); true
        },
        CodeKeyCommand("caret-right", "Caret right", "Moves the carets a character right", MOVE, listOf(key(VK_RIGHT))) { e, _ ->
            CodeActions.moveHorizontal(e, right = true, word = false, extend = false); true
        },
        CodeKeyCommand("caret-word-left", "Caret to the word before", "Moves the carets to the start of the word before", MOVE, listOf(ctrl(VK_LEFT))) { e, _ ->
            CodeActions.moveHorizontal(e, right = false, word = true, extend = false); true
        },
        CodeKeyCommand("caret-word-right", "Caret to the word after", "Moves the carets to the end of the word after", MOVE, listOf(ctrl(VK_RIGHT))) { e, _ ->
            CodeActions.moveHorizontal(e, right = true, word = true, extend = false); true
        },
        CodeKeyCommand("caret-up", "Caret up", "Moves the carets a row up", MOVE, listOf(key(VK_UP))) { e, _ -> CodeActions.moveVertical(e, -1, extend = false); true },
        CodeKeyCommand("caret-down", "Caret down", "Moves the carets a row down", MOVE, listOf(key(VK_DOWN))) { e, _ -> CodeActions.moveVertical(e, 1, extend = false); true },
        CodeKeyCommand("line-start", "Line start", "Moves the carets to the line's first character, then to its start", MOVE, listOf(key(VK_HOME))) { e, _ ->
            CodeActions.home(e, extend = false); true
        },
        CodeKeyCommand("line-end", "Line end", "Moves the carets to the line's end", MOVE, listOf(key(VK_END))) { e, _ -> CodeActions.end(e, extend = false); true },
        CodeKeyCommand("page-up", "Page up", "Moves the carets and the view a view's height up", MOVE, listOf(key(VK_PAGE_UP))) { e, v -> page(e, v, down = false, extend = false) },
        CodeKeyCommand("page-down", "Page down", "Moves the carets and the view a view's height down", MOVE, listOf(key(VK_PAGE_DOWN))) { e, v ->
            page(e, v, down = true, extend = false)
        },
        CodeKeyCommand("document-start", "Document start", "Moves the caret to the start of the text", MOVE, listOf(ctrl(VK_HOME))) { e, _ ->
            CodeActions.documentEdge(e, end = false, extend = false); true
        },
        CodeKeyCommand("document-end", "Document end", "Moves the caret to the end of the text", MOVE, listOf(ctrl(VK_END))) { e, _ ->
            CodeActions.documentEdge(e, end = true, extend = false); true
        },
        CodeKeyCommand("select-left", "Select left", "Selects a character more to the left, a column in column selection mode", MOVE, listOf(shift(VK_LEFT)), extends = true) { e, _ ->
            select(e, 0, -1) { CodeActions.moveHorizontal(e, right = false, word = false, extend = true) }; true
        },
        CodeKeyCommand("select-right", "Select right", "Selects a character more to the right, a column in column selection mode", MOVE, listOf(shift(VK_RIGHT)), extends = true) { e, _ ->
            select(e, 0, 1) { CodeActions.moveHorizontal(e, right = true, word = false, extend = true) }; true
        },
        CodeKeyCommand("select-word-left", "Select to the word before", "Selects to the start of the word before", MOVE, listOf(ctrl(VK_LEFT, shift = true))) { e, _ ->
            CodeActions.moveHorizontal(e, right = false, word = true, extend = true); true
        },
        CodeKeyCommand("select-word-right", "Select to the word after", "Selects to the end of the word after", MOVE, listOf(ctrl(VK_RIGHT, shift = true))) { e, _ ->
            CodeActions.moveHorizontal(e, right = true, word = true, extend = true); true
        },
        CodeKeyCommand("select-up", "Select up", "Selects a row more upwards, a row of the rectangle in column selection mode", MOVE, listOf(shift(VK_UP)), extends = true) { e, _ ->
            select(e, -1, 0) { CodeActions.moveVertical(e, -1, extend = true) }; true
        },
        CodeKeyCommand("select-down", "Select down", "Selects a row more downwards, a row of the rectangle in column selection mode", MOVE, listOf(shift(VK_DOWN)), extends = true) { e, _ ->
            select(e, 1, 0) { CodeActions.moveVertical(e, 1, extend = true) }; true
        },
        CodeKeyCommand("select-line-start", "Select to the line start", "Selects to the line's first character, then to its start", MOVE, listOf(shift(VK_HOME)), extends = true) { e, _ ->
            CodeActions.home(e, extend = true); true
        },
        CodeKeyCommand("select-line-end", "Select to the line end", "Selects to the line's end", MOVE, listOf(shift(VK_END)), extends = true) { e, _ -> CodeActions.end(e, extend = true); true },
        CodeKeyCommand("select-page-up", "Select a page up", "Selects a view's height upwards", MOVE, listOf(shift(VK_PAGE_UP)), extends = true) { e, v -> page(e, v, down = false, extend = true) },
        CodeKeyCommand("select-page-down", "Select a page down", "Selects a view's height downwards", MOVE, listOf(shift(VK_PAGE_DOWN)), extends = true) { e, v ->
            page(e, v, down = true, extend = true)
        },
        CodeKeyCommand("select-document-start", "Select to the document start", "Selects to the start of the text", MOVE, listOf(ctrl(VK_HOME, shift = true))) { e, _ ->
            CodeActions.documentEdge(e, end = false, extend = true); true
        },
        CodeKeyCommand("select-document-end", "Select to the document end", "Selects to the end of the text", MOVE, listOf(ctrl(VK_END, shift = true))) { e, _ ->
            CodeActions.documentEdge(e, end = true, extend = true); true
        },
        CodeKeyCommand("select-all", "Select all", "Selects all the text", MOVE, listOf(ctrl(java.awt.event.KeyEvent.VK_A))) { e, _ -> CodeActions.selectAll(e); true },
        CodeKeyCommand("scroll-up", "Scroll up", "Scrolls the view a line up, the carets staying", VIEW, listOf(ctrl(VK_UP))) { _, v ->
            v?.let { it.scrollBy(0f, -it.lineHeight); true } ?: false
        },
        CodeKeyCommand("scroll-down", "Scroll down", "Scrolls the view a line down, the carets staying", VIEW, listOf(ctrl(VK_DOWN))) { _, v ->
            v?.let { it.scrollBy(0f, it.lineHeight); true } ?: false
        },
        CodeKeyCommand("wrap", "Wrap long lines", "Wraps long lines at the view's width, or stops wrapping them", VIEW, listOf(alt(VK_Z))) { e, _ -> e.wrap = !e.wrap; true },

        CodeKeyCommand("add-caret-above", "Add a caret above", "Adds a caret a row above each", CARETS, listOf(ctrl(VK_UP, alt = true), ctrl(VK_UP, shift = true, alt = true))) { e, _ ->
            CodeActions.addCaretVertically(e, down = false); true
        },
        CodeKeyCommand("add-caret-below", "Add a caret below", "Adds a caret a row below each", CARETS, listOf(ctrl(VK_DOWN, alt = true), ctrl(VK_DOWN, shift = true, alt = true))) { e, _ ->
            CodeActions.addCaretVertically(e, down = true); true
        },
        CodeKeyCommand("select-next-occurrence", "Add the next occurrence", "Selects the word at the caret, then each next place its text stands", CARETS, listOf(alt(VK_J))) { e, _ ->
            CodeCarets.selectNextOccurrence(e); true
        },
        CodeKeyCommand("unselect-occurrence", "Remove the last occurrence", "Takes away the occurrence added last", CARETS, listOf(alt(VK_J, shift = true))) { e, _ ->
            CodeCarets.unselectPreviousOccurrence(e); true
        },
        CodeKeyCommand("select-all-occurrences", "Select all occurrences", "Selects every place the selection's text stands", CARETS, listOf(ctrl(VK_J, shift = true, alt = true))) { e, _ ->
            CodeCarets.selectAllOccurrences(e); true
        },
        CodeKeyCommand("caret-per-line", "A caret on each line", "Puts a caret at the end of each line of the selection", CARETS, listOf(alt(VK_G, shift = true))) { e, _ ->
            CodeCarets.caretPerSelectedLine(e); true
        },
        CodeKeyCommand("column-mode", "Column selection mode", "Turns selecting a rectangle of columns on or off", CARETS, listOf(alt(VK_INSERT, shift = true))) { e, _ ->
            e.columnMode = !e.columnMode; true
        },
        CodeKeyCommand(
            "one-caret", "Back to one caret", "Keeps only the oldest caret, nothing selected", CARETS, listOf(key(VK_ESCAPE)),
            applies = { !(it.selections.size == 1 && it.primary.empty) },
        ) { e, _ -> CodeCarets.escape(e) },

        CodeKeyCommand("move-lines-up", "Move lines up", "Moves the selected lines above the line before them", LINES, listOf(alt(VK_UP), alt(VK_UP, shift = true)), writes = true) { e, _ ->
            CodeActions.moveLines(e, down = false); true
        },
        CodeKeyCommand("move-lines-down", "Move lines down", "Moves the selected lines below the line after them", LINES, listOf(alt(VK_DOWN), alt(VK_DOWN, shift = true)), writes = true) { e, _ ->
            CodeActions.moveLines(e, down = true); true
        },
        CodeKeyCommand("duplicate-lines", "Duplicate", "Duplicates the selection, or the lines with carets", LINES, listOf(ctrl(VK_D)), writes = true) { e, _ -> CodeActions.duplicateLines(e); true },
        CodeKeyCommand("delete-lines", "Delete lines", "Deletes the lines with carets or selections", LINES, listOf(ctrl(VK_K, shift = true)), writes = true) { e, _ -> CodeActions.deleteLines(e); true },
        CodeKeyCommand("comment", "Comment lines", "Comments the lines out, or back in", LINES, listOf(ctrl(VK_SLASH)), writes = true) { e, _ -> CodeActions.toggleComment(e); true },
        CodeKeyCommand("block-comment", "Comment a block", "Comments the selection out as a block, or back in", LINES, listOf(ctrl(VK_SLASH, shift = true)), writes = true) { e, _ ->
            CodeActions.toggleBlockComment(e); true
        },

        CodeKeyCommand("new-line", "New line", "Breaks the line, the new one indented as it", EDIT, listOf(key(VK_ENTER)), writes = true) { e, v ->
            v?.command(e, "new-line") == true || run { CodeActions.newLine(e); true }
        },
        CodeKeyCommand("line-break", "Line break", "Breaks the line; in Markdown's live view, within the paragraph", EDIT, listOf(shift(VK_ENTER)), writes = true) { e, v ->
            v?.command(e, "line-break") == true || run { CodeActions.newLine(e); true }
        },
        CodeKeyCommand("indent", "Indent", "Indents the selected lines, or puts an indent at the carets", EDIT, listOf(key(VK_TAB)), writes = true) { e, _ -> CodeActions.indent(e); true },
        CodeKeyCommand("outdent", "Outdent", "Takes an indent off the selected lines", EDIT, listOf(shift(VK_TAB)), writes = true) { e, _ -> CodeActions.outdent(e); true },
        CodeKeyCommand("backspace", "Delete before", "Deletes the selection, or the character before the carets", EDIT, listOf(key(VK_BACK_SPACE), shift(VK_BACK_SPACE)), writes = true) { e, v ->
            v?.command(e, "backspace") == true || run { CodeActions.backspace(e, word = false); true }
        },
        CodeKeyCommand("delete-word-before", "Delete the word before", "Deletes to the start of the word before the carets", EDIT, listOf(ctrl(VK_BACK_SPACE), ctrl(VK_BACK_SPACE, shift = true)), writes = true) { e, _ ->
            CodeActions.backspace(e, word = true); true
        },
        CodeKeyCommand("delete", "Delete after", "Deletes the selection, or the character after the carets", EDIT, listOf(key(VK_DELETE)), writes = true) { e, v ->
            v?.command(e, "delete") == true || run { CodeActions.delete(e, word = false); true }
        },
        CodeKeyCommand("delete-word-after", "Delete the word after", "Deletes to the end of the word after the carets", EDIT, listOf(ctrl(VK_DELETE), ctrl(VK_DELETE, shift = true)), writes = true) { e, _ ->
            CodeActions.delete(e, word = true); true
        },
        CodeKeyCommand("cut", "Cut", "Cuts what is selected, or the line, to the clipboard", EDIT, listOf(ctrl(VK_X), shift(VK_DELETE)), writes = true) { e, _ -> CodeActions.cut(e); true },
        CodeKeyCommand("copy", "Copy", "Copies what is selected, or the line, to the clipboard", EDIT, listOf(ctrl(VK_C), ctrl(VK_INSERT))) { e, _ -> CodeActions.copy(e); true },
        CodeKeyCommand("paste", "Paste", "Puts the clipboard's text in place of what is selected", EDIT, listOf(ctrl(VK_V)), writes = true) { e, _ -> CodeActions.paste(e); true },
        CodeKeyCommand("undo", "Undo", "Takes back the last change", EDIT, listOf(ctrl(VK_Z))) { e, _ -> e.undo.undo(); true },
        CodeKeyCommand("redo", "Redo", "Makes the last change taken back again", EDIT, listOf(ctrl(VK_Z, shift = true), ctrl(VK_Y))) { e, _ -> e.undo.redo(); true },

        CodeKeyCommand("collapse-fold", "Collapse", "Collapses the fold at the caret", FOLD, listOf(ctrl(VK_MINUS), ctrl(VK_SUBTRACT)), applies = hasFolds) { e, _ ->
            CodeFolding.act(e, collapse = true, all = false, recursive = false)
        },
        CodeKeyCommand("expand-fold", "Expand", "Expands the fold at the caret", FOLD, listOf(ctrl(VK_EQUALS), ctrl(VK_PLUS), ctrl(VK_ADD)), applies = hasFolds) { e, _ ->
            CodeFolding.act(e, collapse = false, all = false, recursive = false)
        },
        CodeKeyCommand("collapse-all", "Collapse all", "Collapses every fold", FOLD, listOf(ctrl(VK_MINUS, shift = true), ctrl(VK_SUBTRACT, shift = true)), applies = hasFolds) { e, _ ->
            CodeFolding.act(e, collapse = true, all = true, recursive = false)
        },
        CodeKeyCommand(
            "expand-all", "Expand all", "Expands every fold", FOLD, listOf(ctrl(VK_EQUALS, shift = true), ctrl(VK_PLUS, shift = true), ctrl(VK_ADD, shift = true)), applies = hasFolds,
        ) { e, _ -> CodeFolding.act(e, collapse = false, all = true, recursive = false) },
        // Ctrl+Alt is AltGr on many keyboards, so recursion takes the number pad's keys only.
        CodeKeyCommand(
            "collapse-recursively", "Collapse recursively", "Collapses the fold at the caret and those inside it", FOLD,
            listOf(ctrl(VK_SUBTRACT, alt = true), ctrl(VK_SUBTRACT, shift = true, alt = true)), applies = hasFolds,
        ) { e, _ -> CodeFolding.act(e, collapse = true, all = false, recursive = true) },
        CodeKeyCommand(
            "expand-recursively", "Expand recursively", "Expands the fold at the caret and those inside it", FOLD,
            listOf(ctrl(VK_ADD, alt = true), ctrl(VK_ADD, shift = true, alt = true)), applies = hasFolds,
        ) { e, _ -> CodeFolding.act(e, collapse = false, all = false, recursive = true) },
        CodeKeyCommand("fold-selection", "Fold the selection", "Folds the selection, or unfolds one folded by hand at the caret", FOLD, listOf(ctrl(VK_PERIOD))) { e, _ ->
            CodeFolding.foldSelection(e)
        },
    )

    private val byId = ALL.associateBy { it.id }
    private val byChord: Map<CodeChord, CodeKeyCommand> = buildMap { for (command in ALL) for (chord in command.chords) check(put(chord, command) == null) { "two code commands on $chord" } }

    /** The command [id] names. */
    operator fun get(id: String): CodeKeyCommand = byId[id] ?: error("no code command $id")

    /** The command [id], null where none is. */
    fun find(id: String): CodeKeyCommand? = byId[id]

    /** The command whose default is [chord], or null. */
    fun of(chord: CodeChord): CodeKeyCommand? = byChord[chord]
}
