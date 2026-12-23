package ditto.ide.markdown

import ditto.ide.code.ClipboardImage
import ditto.ide.code.CodeActions
import ditto.ide.code.CodeEditor
import ditto.ide.code.EditKind
import ditto.ide.code.LanguageEditing
import ditto.ide.code.ProseRegions
import ditto.ide.code.SpellRegions
import ditto.ide.code.CodeEditor.Replacement
import toolkit.files.FilePath
import toolkit.text.loc

/**
 * Markdown's own typing, as VS Code's Markdown All in One types it: Enter continues a list and closes a code fence;
 * Tab and Shift+Tab move between a table's cells and move list items a level; a link pasted over a selection makes it
 * a link.
 */
internal object MarkdownEditing : LanguageEditing {
    override fun newLine(editor: CodeEditor): Boolean {
        if (MarkdownTables.key(editor, MarkdownTables.Key.DOWN)) return true
        if (MarkdownLists.enter(editor)) return true
        val (text, at) = MarkdownFences.closing(editor.buffer, editor.primary.caret) ?: return false
        return editor.replaceEach(EditKind.NEW_LINE) { Replacement(it.start, it.end, text, caretAt = at) }
    }

    override fun indent(editor: CodeEditor): Boolean = MarkdownTables.key(editor, MarkdownTables.Key.NEXT) || lists(editor, outdent = false)

    override fun outdent(editor: CodeEditor): Boolean = MarkdownTables.key(editor, MarkdownTables.Key.PREVIOUS) || lists(editor, outdent = true)

    override fun pasted(selected: String, text: String): String? = MarkdownPaste.link(selected, text)

    override fun pastedImage(selected: String, image: ClipboardImage, file: FilePath?): String =
        MarkdownPaste.image(selected, image, file.takeIf { MarkdownModule.PICTURES.value == MarkdownModule.PICTURES_APART })

    /** Tab or Shift+Tab on list items moves them a list level; false where nothing there is one. */
    private fun lists(editor: CodeEditor, outdent: Boolean): Boolean {
        val lines = CodeActions.touchedLines(editor).sorted()
        val edits = MarkdownLists.shift(editor.buffer, lines.first()..lines.last(), outdent) ?: return false
        return editor.grouped(if (outdent) EditKind.OUTDENT.title.loc else EditKind.INDENT.title.loc) {
            val changed = CodeActions.eachLine(editor, if (outdent) EditKind.OUTDENT else EditKind.INDENT, only = edits.keys) { line, _ -> edits.getValue(line) }
            // The list the items left, and the one they joined, are numbered right again.
            if (changed) for (line in edits.keys.sorted().let { listOf(it.first() - 1, it.first(), it.last() + 1) }) MarkdownLists.renumber(editor, line)
            changed
        }
    }
}

/** Markdown's prose: it all, but what is not for reading (fenced code, code spans, link addresses, HTML tags, autolinks). */
internal object MarkdownProse : ProseRegions {
    override fun of(text: String, state: String?): List<IntRange> = SpellRegions.markdown(text, state)
    override fun stateAt(lines: List<String>, line: Int): String? = SpellRegions.fenceAt(lines, line)
}
