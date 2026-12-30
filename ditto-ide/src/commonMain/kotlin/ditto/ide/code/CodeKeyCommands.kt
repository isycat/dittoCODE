package ditto.ide.code

import ditto.ide.Disk
import toolkit.appshell.keys.KeyChord
import toolkit.appshell.keys.KeyCodes
import toolkit.text.SourceText

/**
 * One of a code editor's commands: what the keys page calls it ([title], [explains], [family]), the keys it has until
 * the person chooses others ([chords], as VS Code and JetBrains IDEs bind them where they agree; [macChords] on macOS
 * where those differ), and what it does in
 * an editor shown in a view. [run] says whether it did anything; where [applies] says it would not, its keys go on to
 * what is round the editor. [writes] commands change the text, and do nothing in a read-only editor. [extends] ones
 * select, and carry IntelliJ's caret cloning on after them.
 */
class CodeKeyCommand internal constructor(
    val id: String,
    val title: SourceText,
    val explains: SourceText,
    val family: SourceText,
    val chords: List<KeyChord>,
    val writes: Boolean = false,
    internal val extends: Boolean = false,
    internal val applies: (CodeEditor) -> Boolean = { true },
    val macChords: List<KeyChord>? = null,
    internal val run: (CodeEditor, KeyView?) -> Boolean,
) {
    /** Its default keys on the system asked about ([mac]: macOS). */
    fun chordsFor(mac: Boolean): List<KeyChord> = macChords?.takeIf { mac } ?: chords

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
    private fun key(code: Int) = KeyChord(code)
    private fun ctrl(code: Int, shift: Boolean = false, alt: Boolean = false) = KeyChord(code, control = true, shift = shift, alt = alt)
    private fun shift(code: Int) = KeyChord(code, shift = true)
    private fun alt(code: Int, shift: Boolean = false) = KeyChord(code, alt = true, shift = shift)

    /** A Mac's keys for a line's edge: [edge] (Home, End), and Cmd or Control with [arrow]. */
    private fun macLineEdge(edge: Int, arrow: Int, shift: Boolean = false) =
        listOf(KeyChord(edge, shift = shift), ctrl(arrow, shift = shift), KeyChord(arrow, shift = shift, macControl = true))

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
        val id = when {
            down && extend -> "select-page-down"
            down -> "page-down"
            extend -> "select-page-up"
            else -> "page-up"
        }
        if (view?.command(editor, id) == true) return true
        val lines = (view?.linesInSight ?: return false) * if (down) 1 else -1
        CodeActions.moveVertical(editor, lines, extend = extend)
        view.scrollBy(0f, lines * view.lineHeight)
        return true
    }

    private val hasFolds: (CodeEditor) -> Boolean = { it.folds.all.isNotEmpty() }

    val ALL: List<CodeKeyCommand> = listOf(
        CodeKeyCommand("caret-left", "Caret left", "Moves the carets a character left", MOVE, listOf(key(KeyCodes.LEFT))) { e, _ ->
            CodeActions.moveHorizontal(e, right = false, word = false, extend = false); true
        },
        CodeKeyCommand("caret-right", "Caret right", "Moves the carets a character right", MOVE, listOf(key(KeyCodes.RIGHT))) { e, _ ->
            CodeActions.moveHorizontal(e, right = true, word = false, extend = false); true
        },
        CodeKeyCommand("caret-word-left", "Caret to the word before", "Moves the carets to the start of the word before", MOVE, listOf(ctrl(KeyCodes.LEFT)), macChords = listOf(alt(KeyCodes.LEFT))) { e, _ ->
            CodeActions.moveHorizontal(e, right = false, word = true, extend = false); true
        },
        CodeKeyCommand("caret-word-right", "Caret to the word after", "Moves the carets to the end of the word after", MOVE, listOf(ctrl(KeyCodes.RIGHT)), macChords = listOf(alt(KeyCodes.RIGHT))) { e, _ ->
            CodeActions.moveHorizontal(e, right = true, word = true, extend = false); true
        },
        CodeKeyCommand("caret-up", "Caret up", "Moves the carets a row up", MOVE, listOf(key(KeyCodes.UP))) { e, _ -> CodeActions.moveVertical(e, -1, extend = false); true },
        CodeKeyCommand("caret-down", "Caret down", "Moves the carets a row down", MOVE, listOf(key(KeyCodes.DOWN))) { e, _ -> CodeActions.moveVertical(e, 1, extend = false); true },
        CodeKeyCommand("line-start", "Line start", "Moves the carets to the line's first character, then to its start", MOVE, listOf(key(KeyCodes.HOME)), macChords = macLineEdge(KeyCodes.HOME, KeyCodes.LEFT)) { e, _ ->
            CodeActions.home(e, extend = false); true
        },
        CodeKeyCommand("line-end", "Line end", "Moves the carets to the line's end", MOVE, listOf(key(KeyCodes.END)), macChords = macLineEdge(KeyCodes.END, KeyCodes.RIGHT)) { e, _ -> CodeActions.end(e, extend = false); true },
        CodeKeyCommand("page-up", "Page up", "Moves the carets and the view a view's height up", MOVE, listOf(key(KeyCodes.PAGE_UP))) { e, v -> page(e, v, down = false, extend = false) },
        CodeKeyCommand("page-down", "Page down", "Moves the carets and the view a view's height down", MOVE, listOf(key(KeyCodes.PAGE_DOWN))) { e, v ->
            page(e, v, down = true, extend = false)
        },
        CodeKeyCommand("document-start", "Document start", "Moves the caret to the start of the text", MOVE, listOf(ctrl(KeyCodes.HOME))) { e, _ ->
            CodeActions.documentEdge(e, end = false, extend = false); true
        },
        CodeKeyCommand("document-end", "Document end", "Moves the caret to the end of the text", MOVE, listOf(ctrl(KeyCodes.END))) { e, _ ->
            CodeActions.documentEdge(e, end = true, extend = false); true
        },
        CodeKeyCommand("select-left", "Select left", "Selects a character more to the left, a column in column selection mode", MOVE, listOf(shift(KeyCodes.LEFT)), extends = true) { e, _ ->
            select(e, 0, -1) { CodeActions.moveHorizontal(e, right = false, word = false, extend = true) }; true
        },
        CodeKeyCommand("select-right", "Select right", "Selects a character more to the right, a column in column selection mode", MOVE, listOf(shift(KeyCodes.RIGHT)), extends = true) { e, _ ->
            select(e, 0, 1) { CodeActions.moveHorizontal(e, right = true, word = false, extend = true) }; true
        },
        CodeKeyCommand("select-word-left", "Select to the word before", "Selects to the start of the word before", MOVE, listOf(ctrl(KeyCodes.LEFT, shift = true)), macChords = listOf(alt(KeyCodes.LEFT, shift = true))) { e, _ ->
            CodeActions.moveHorizontal(e, right = false, word = true, extend = true); true
        },
        CodeKeyCommand("select-word-right", "Select to the word after", "Selects to the end of the word after", MOVE, listOf(ctrl(KeyCodes.RIGHT, shift = true)), macChords = listOf(alt(KeyCodes.RIGHT, shift = true))) { e, _ ->
            CodeActions.moveHorizontal(e, right = true, word = true, extend = true); true
        },
        CodeKeyCommand("select-up", "Select up", "Selects a row more upwards, a row of the rectangle in column selection mode", MOVE, listOf(shift(KeyCodes.UP)), extends = true) { e, _ ->
            select(e, -1, 0) { CodeActions.moveVertical(e, -1, extend = true) }; true
        },
        CodeKeyCommand("select-down", "Select down", "Selects a row more downwards, a row of the rectangle in column selection mode", MOVE, listOf(shift(KeyCodes.DOWN)), extends = true) { e, _ ->
            select(e, 1, 0) { CodeActions.moveVertical(e, 1, extend = true) }; true
        },
        CodeKeyCommand("select-line-start", "Select to the line start", "Selects to the line's first character, then to its start", MOVE, listOf(shift(KeyCodes.HOME)), macChords = macLineEdge(KeyCodes.HOME, KeyCodes.LEFT, shift = true), extends = true) { e, _ ->
            CodeActions.home(e, extend = true); true
        },
        CodeKeyCommand("select-line-end", "Select to the line end", "Selects to the line's end", MOVE, listOf(shift(KeyCodes.END)), macChords = macLineEdge(KeyCodes.END, KeyCodes.RIGHT, shift = true), extends = true) { e, _ -> CodeActions.end(e, extend = true); true },
        CodeKeyCommand("select-page-up", "Select a page up", "Selects a view's height upwards", MOVE, listOf(shift(KeyCodes.PAGE_UP)), extends = true) { e, v -> page(e, v, down = false, extend = true) },
        CodeKeyCommand("select-page-down", "Select a page down", "Selects a view's height downwards", MOVE, listOf(shift(KeyCodes.PAGE_DOWN)), extends = true) { e, v ->
            page(e, v, down = true, extend = true)
        },
        CodeKeyCommand("select-document-start", "Select to the document start", "Selects to the start of the text", MOVE, listOf(ctrl(KeyCodes.HOME, shift = true))) { e, _ ->
            CodeActions.documentEdge(e, end = false, extend = true); true
        },
        CodeKeyCommand("select-document-end", "Select to the document end", "Selects to the end of the text", MOVE, listOf(ctrl(KeyCodes.END, shift = true))) { e, _ ->
            CodeActions.documentEdge(e, end = true, extend = true); true
        },
        CodeKeyCommand("select-all", "Select all", "Selects all the text", MOVE, listOf(ctrl(KeyCodes.A))) { e, _ -> CodeActions.selectAll(e); true },
        CodeKeyCommand("scroll-up", "Scroll up", "Scrolls the view a line up, the carets staying", VIEW, listOf(ctrl(KeyCodes.UP))) { _, v ->
            v?.let { it.scrollBy(0f, -it.lineHeight); true } ?: false
        },
        CodeKeyCommand("scroll-down", "Scroll down", "Scrolls the view a line down, the carets staying", VIEW, listOf(ctrl(KeyCodes.DOWN))) { _, v ->
            v?.let { it.scrollBy(0f, it.lineHeight); true } ?: false
        },
        CodeKeyCommand("wrap", "Wrap long lines", "Wraps long lines at the view's width, or stops wrapping them", VIEW, listOf(alt(KeyCodes.Z))) { e, _ -> e.wrap = !e.wrap; true },

        CodeKeyCommand("add-caret-above", "Add a caret above", "Adds a caret a row above each", CARETS, listOf(ctrl(KeyCodes.UP, alt = true), ctrl(KeyCodes.UP, shift = true, alt = true))) { e, _ ->
            CodeActions.addCaretVertically(e, down = false); true
        },
        CodeKeyCommand("add-caret-below", "Add a caret below", "Adds a caret a row below each", CARETS, listOf(ctrl(KeyCodes.DOWN, alt = true), ctrl(KeyCodes.DOWN, shift = true, alt = true))) { e, _ ->
            CodeActions.addCaretVertically(e, down = true); true
        },
        CodeKeyCommand("select-next-occurrence", "Add the next occurrence", "Selects the word at the caret, then each next place its text stands", CARETS, listOf(alt(KeyCodes.J))) { e, _ ->
            CodeCarets.selectNextOccurrence(e); true
        },
        CodeKeyCommand("unselect-occurrence", "Remove the last occurrence", "Takes away the occurrence added last", CARETS, listOf(alt(KeyCodes.J, shift = true))) { e, _ ->
            CodeCarets.unselectPreviousOccurrence(e); true
        },
        CodeKeyCommand("select-all-occurrences", "Select all occurrences", "Selects every place the selection's text stands", CARETS, listOf(ctrl(KeyCodes.J, shift = true, alt = true))) { e, _ ->
            CodeCarets.selectAllOccurrences(e); true
        },
        CodeKeyCommand("caret-per-line", "A caret on each line", "Puts a caret at the end of each line of the selection", CARETS, listOf(alt(KeyCodes.G, shift = true))) { e, _ ->
            CodeCarets.caretPerSelectedLine(e); true
        },
        CodeKeyCommand("column-mode", "Column selection mode", "Turns selecting a rectangle of columns on or off", CARETS, listOf(alt(KeyCodes.INSERT, shift = true))) { e, _ ->
            e.columnMode = !e.columnMode; true
        },
        CodeKeyCommand(
            "one-caret", "Back to one caret", "Keeps only the oldest caret, nothing selected", CARETS, listOf(key(KeyCodes.ESCAPE)),
            applies = { !(it.selections.size == 1 && it.primary.empty) },
        ) { e, _ -> CodeCarets.escape(e) },

        CodeKeyCommand("move-lines-up", "Move lines up", "Moves the selected lines above the line before them", LINES, listOf(alt(KeyCodes.UP), alt(KeyCodes.UP, shift = true)), writes = true) { e, _ ->
            CodeActions.moveLines(e, down = false); true
        },
        CodeKeyCommand("move-lines-down", "Move lines down", "Moves the selected lines below the line after them", LINES, listOf(alt(KeyCodes.DOWN), alt(KeyCodes.DOWN, shift = true)), writes = true) { e, _ ->
            CodeActions.moveLines(e, down = true); true
        },
        CodeKeyCommand("duplicate-lines", "Duplicate", "Duplicates the selection, or the lines with carets", LINES, listOf(ctrl(KeyCodes.D)), writes = true) { e, _ -> CodeActions.duplicateLines(e); true },
        CodeKeyCommand("delete-lines", "Delete lines", "Deletes the lines with carets or selections", LINES, listOf(ctrl(KeyCodes.K, shift = true)), writes = true) { e, _ -> CodeActions.deleteLines(e); true },
        CodeKeyCommand("comment", "Comment lines", "Comments the lines out, or back in", LINES, listOf(ctrl(KeyCodes.SLASH)), writes = true) { e, _ -> CodeActions.toggleComment(e); true },
        CodeKeyCommand("block-comment", "Comment a block", "Comments the selection out as a block, or back in", LINES, listOf(ctrl(KeyCodes.SLASH, shift = true)), writes = true) { e, _ ->
            CodeActions.toggleBlockComment(e); true
        },

        CodeKeyCommand("new-line", "New line", "Breaks the line, the new one indented as it", EDIT, listOf(key(KeyCodes.ENTER)), writes = true) { e, v ->
            v?.command(e, "new-line") == true || run { CodeActions.newLine(e); true }
        },
        CodeKeyCommand("line-break", "Line break", "Breaks the line; in Markdown's live view, within the paragraph", EDIT, listOf(shift(KeyCodes.ENTER)), writes = true) { e, v ->
            v?.command(e, "line-break") == true || run { CodeActions.newLine(e); true }
        },
        CodeKeyCommand("indent", "Indent", "Indents the selected lines, or puts an indent at the carets", EDIT, listOf(key(KeyCodes.TAB)), writes = true) { e, _ -> CodeActions.indent(e); true },
        CodeKeyCommand("outdent", "Outdent", "Takes an indent off the selected lines", EDIT, listOf(shift(KeyCodes.TAB)), writes = true) { e, _ -> CodeActions.outdent(e); true },
        CodeKeyCommand("backspace", "Delete before", "Deletes the selection, or the character before the carets", EDIT, listOf(key(KeyCodes.BACK_SPACE), shift(KeyCodes.BACK_SPACE)), writes = true) { e, v ->
            v?.command(e, "backspace") == true || run { CodeActions.backspace(e, word = false); true }
        },
        CodeKeyCommand("delete-word-before", "Delete the word before", "Deletes to the start of the word before the carets", EDIT, listOf(ctrl(KeyCodes.BACK_SPACE), ctrl(KeyCodes.BACK_SPACE, shift = true)), writes = true) { e, _ ->
            CodeActions.backspace(e, word = true); true
        },
        CodeKeyCommand("delete", "Delete after", "Deletes the selection, or the character after the carets", EDIT, listOf(key(KeyCodes.DELETE)), writes = true) { e, v ->
            v?.command(e, "delete") == true || run { CodeActions.delete(e, word = false); true }
        },
        CodeKeyCommand("delete-word-after", "Delete the word after", "Deletes to the end of the word after the carets", EDIT, listOf(ctrl(KeyCodes.DELETE), ctrl(KeyCodes.DELETE, shift = true)), writes = true) { e, _ ->
            CodeActions.delete(e, word = true); true
        },
        CodeKeyCommand("cut", "Cut", "Cuts what is selected, or the line, to the clipboard", EDIT, listOf(ctrl(KeyCodes.X), shift(KeyCodes.DELETE)), writes = true) { e, _ -> CodeActions.cut(e); true },
        CodeKeyCommand("copy", "Copy", "Copies what is selected, or the line, to the clipboard", EDIT, listOf(ctrl(KeyCodes.C), ctrl(KeyCodes.INSERT))) { e, _ -> CodeActions.copy(e); true },
        CodeKeyCommand("paste", "Paste", "Puts the clipboard's text in place of what is selected", EDIT, listOf(ctrl(KeyCodes.V)), writes = true) { e, _ -> CodeActions.paste(e); true },
        CodeKeyCommand("undo", "Undo", "Takes back the last change", EDIT, listOf(ctrl(KeyCodes.Z))) { e, _ -> e.undo.undo(); true },
        CodeKeyCommand("redo", "Redo", "Makes the last change taken back again", EDIT, listOf(ctrl(KeyCodes.Z, shift = true), ctrl(KeyCodes.Y))) { e, _ -> e.undo.redo(); true },

        CodeKeyCommand("collapse-fold", "Collapse", "Collapses the fold at the caret", FOLD, listOf(ctrl(KeyCodes.MINUS), ctrl(KeyCodes.SUBTRACT)), applies = hasFolds) { e, _ ->
            CodeFolding.act(e, collapse = true, all = false, recursive = false)
        },
        CodeKeyCommand("expand-fold", "Expand", "Expands the fold at the caret", FOLD, listOf(ctrl(KeyCodes.EQUALS), ctrl(KeyCodes.PLUS), ctrl(KeyCodes.ADD)), applies = hasFolds) { e, _ ->
            CodeFolding.act(e, collapse = false, all = false, recursive = false)
        },
        CodeKeyCommand("collapse-all", "Collapse all", "Collapses every fold", FOLD, listOf(ctrl(KeyCodes.MINUS, shift = true), ctrl(KeyCodes.SUBTRACT, shift = true)), applies = hasFolds) { e, _ ->
            CodeFolding.act(e, collapse = true, all = true, recursive = false)
        },
        CodeKeyCommand(
            "expand-all", "Expand all", "Expands every fold", FOLD, listOf(ctrl(KeyCodes.EQUALS, shift = true), ctrl(KeyCodes.PLUS, shift = true), ctrl(KeyCodes.ADD, shift = true)), applies = hasFolds,
        ) { e, _ -> CodeFolding.act(e, collapse = false, all = true, recursive = false) },
        // Ctrl+Alt is AltGr on many keyboards, so recursion takes the number pad's keys only.
        CodeKeyCommand(
            "collapse-recursively", "Collapse recursively", "Collapses the fold at the caret and those inside it", FOLD,
            listOf(ctrl(KeyCodes.SUBTRACT, alt = true), ctrl(KeyCodes.SUBTRACT, shift = true, alt = true)), applies = hasFolds,
        ) { e, _ -> CodeFolding.act(e, collapse = true, all = false, recursive = true) },
        CodeKeyCommand(
            "expand-recursively", "Expand recursively", "Expands the fold at the caret and those inside it", FOLD,
            listOf(ctrl(KeyCodes.ADD, alt = true), ctrl(KeyCodes.ADD, shift = true, alt = true)), applies = hasFolds,
        ) { e, _ -> CodeFolding.act(e, collapse = false, all = false, recursive = true) },
        CodeKeyCommand("fold-selection", "Fold the selection", "Folds the selection, or unfolds one folded by hand at the caret", FOLD, listOf(ctrl(KeyCodes.PERIOD))) { e, _ ->
            CodeFolding.foldSelection(e)
        },
    )

    private val byId = ALL.associateBy { it.id }
    private fun byChord(mac: Boolean): Map<KeyChord, CodeKeyCommand> =
        buildMap { for (command in ALL) for (chord in command.chordsFor(mac)) check(put(chord, command) == null) { "two code commands on $chord" } }

    private val byChordElsewhere by lazy { byChord(mac = false) }
    private val byChordOnMac by lazy { byChord(mac = true) }

    /** The command [id] names. */
    operator fun get(id: String): CodeKeyCommand = byId[id] ?: error("no code command $id")

    /** The command [id], null where none is. */
    fun find(id: String): CodeKeyCommand? = byId[id]

    /** The command whose default is [chord] on the system asked about ([mac]: macOS), or null. */
    fun of(chord: KeyChord, mac: Boolean = Disk.mac): CodeKeyCommand? = (if (mac) byChordOnMac else byChordElsewhere)[chord]
}
