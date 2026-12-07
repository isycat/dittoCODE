package ditto.ide.code

/** Folding from the keyboard, as IntelliJ's actions do it: collapse and expand at the caret, all, recursively, and by hand. */
object CodeFolding {
    /**
     * Collapses ([collapse]) or expands the fold at the caret (IntelliJ's Collapse and Expand: the innermost region
     * holding the caret, else one on its line), or with [all] every fold, or with [recursive] it and those inside it.
     */
    fun act(editor: CodeEditor, collapse: Boolean, all: Boolean, recursive: Boolean): Boolean {
        val folds = editor.folds
        if (folds.all.isEmpty()) return false
        if (all) {
            folds.setAll(collapse)
            settle(editor)
            return true
        }
        val caret = editor.primary.caret
        val fold = folds.at(caret, collapsed = !collapse) ?: return true
        if (recursive) for (inner in folds.inside(fold)) if (collapse) folds.collapse(inner) else folds.expand(inner)
        if (collapse) {
            folds.collapse(fold)
            settle(editor)
        } else {
            folds.expand(fold)
        }
        return true
    }

    /** Moves each caret a collapse hid to where its fold shows, before the fold, rather than show the fold again. */
    fun settle(editor: CodeEditor) {
        val shown = editor.folds.shown()
        val moved = editor.selections.map { selection ->
            val inside = shown.firstOrNull { it.start < selection.caret && selection.caret < it.end }
            if (inside == null) selection else Selection(inside.start)
        }
        if (moved != editor.selections) editor.select(moved)
    }

    /** Folds what is selected by hand (IntelliJ's Fold Selection), or, with nothing selected, unfolds a fold made so at the caret. */
    fun foldSelection(editor: CodeEditor): Boolean {
        val selection = editor.primary
        val folds = editor.folds
        if (selection.empty) {
            val fold = folds.all.lastOrNull { it.manual && it.start <= selection.caret && selection.caret <= it.end } ?: return true
            folds.remove(fold)
            return true
        }
        folds.foldManually(selection.start, selection.end)
        editor.selectOne(selection.start)
        return true
    }
}
