package ditto.ide.markdown

import ditto.ide.code.span
import ditto.ide.code.CodeEditor
import ditto.ide.code.EditKind
import ditto.ide.code.Place
import ditto.ide.code.Selection
import ditto.ide.code.span
import toolkit.text.SourceText

/** What the formatting keys of a Markdown tab do, as VS Code's Markdown All in One and Typora do them. */
enum class MarkdownAction(val id: String, val title: SourceText, val explains: SourceText) {
    BOLD("bold", "Bold", "Makes the selected text, or the word at the caret, bold, or plain again where it is"),
    ITALIC("italic", "Italic", "Makes the selected text, or the word at the caret, italic, or plain again where it is"),
    UNDERLINE("underline", "Underline", "Underlines the selected text, or the word at the caret, as <u> does, or plain again where it is"),
    STRIKETHROUGH("strikethrough", "Strikethrough", "Strikes the selected text, or the word at the caret, through, or plain again where it is"),
    CODE("code", "Inline code", "Sets the selected text, or the word at the caret, as code, or plain again where it is"),
    LINK("link", "Link", "Makes the selected text a link, with its address to be typed, or taken from the clipboard where that holds one"),
    HEADING_1("heading-1", "Heading 1", "Makes the line a heading of the first level, or a paragraph again where it is"),
    HEADING_2("heading-2", "Heading 2", "Makes the line a heading of the second level, or a paragraph again where it is"),
    HEADING_3("heading-3", "Heading 3", "Makes the line a heading of the third level, or a paragraph again where it is"),
    HEADING_4("heading-4", "Heading 4", "Makes the line a heading of the fourth level, or a paragraph again where it is"),
    HEADING_5("heading-5", "Heading 5", "Makes the line a heading of the fifth level, or a paragraph again where it is"),
    HEADING_6("heading-6", "Heading 6", "Makes the line a heading of the sixth level, or a paragraph again where it is"),
    PARAGRAPH("paragraph", "Paragraph", "Makes the line a plain paragraph, taking its heading marks off"),
    TASK("task", "Task box", "Ticks or unticks the line's task box, making the line a task where it is none"),
    QUOTE("quote", "Quote", "Sets the lines as a quote, or plain again where they are one"),
    BULLETS("bullets", "Bulleted list", "Sets the lines as a bulleted list, or plain again where they are one"),
    NUMBERS("numbers", "Numbered list", "Sets the lines as a numbered list, or plain again where they are one"),
}

/** The edits [MarkdownAction]s make, on a [CodeEditor]'s selections, each one undo step. */
object MarkdownEdits {
    fun perform(editor: CodeEditor, action: MarkdownAction): Boolean {
        if (editor.readOnly) return false
        return when (action) {
            MarkdownAction.BOLD -> wrap(editor, "**")
            MarkdownAction.ITALIC -> wrap(editor, "*")
            MarkdownAction.UNDERLINE -> wrap(editor, "<u>", "</u>")
            MarkdownAction.STRIKETHROUGH -> wrap(editor, "~~")
            MarkdownAction.CODE -> wrap(editor, "`")
            MarkdownAction.LINK -> link(editor)
            MarkdownAction.HEADING_1 -> heading(editor, 1)
            MarkdownAction.HEADING_2 -> heading(editor, 2)
            MarkdownAction.HEADING_3 -> heading(editor, 3)
            MarkdownAction.HEADING_4 -> heading(editor, 4)
            MarkdownAction.HEADING_5 -> heading(editor, 5)
            MarkdownAction.HEADING_6 -> heading(editor, 6)
            MarkdownAction.PARAGRAPH -> heading(editor, 0)
            MarkdownAction.TASK -> task(editor)
            MarkdownAction.QUOTE -> quote(editor)
            MarkdownAction.BULLETS -> list(editor, numbered = false)
            MarkdownAction.NUMBERS -> list(editor, numbered = true)
        }
    }

    /** The span a selection acts on: what it holds, or the word the caret is in, or nothing at the caret. */
    private fun span(editor: CodeEditor, selection: Selection): Pair<Place, Place> {
        if (!selection.empty) return selection.start to selection.end
        val line = editor.buffer.line(selection.caret.line)
        var from = selection.caret.column.coerceIn(0, line.length)
        var to = from
        while (from > 0 && (line[from - 1].isLetterOrDigit())) from--
        while (to < line.length && (line[to].isLetterOrDigit())) to++
        return Place(selection.caret.line, from) to Place(selection.caret.line, to)
    }

    /** [open] and [close] set round what each selection acts on, or taken off where they are there already. */
    fun wrap(editor: CodeEditor, open: String, close: String = open): Boolean = editor.replaceEach(EditKind.OTHER) { selection ->
        val (from, to) = span(editor, selection)
        val text = editor.buffer.text(from, to)
        if (text.isEmpty()) return@replaceEach CodeEditor.Replacement(from, to, open + close, caretAt = open.length)
        val line = editor.buffer.line(from.line)
        when {
            text.length >= open.length + close.length && text.startsWith(open) && text.endsWith(close) -> {
                val inner = text.substring(open.length, text.length - close.length)
                CodeEditor.Replacement(from, to, inner, caretAt = inner.length, selectFrom = 0)
            }
            from.line == to.line && from.column >= open.length && line.startsWith(open, from.column - open.length) && line.startsWith(close, to.column) ->
                CodeEditor.Replacement(Place(from.line, from.column - open.length), Place(to.line, to.column + close.length), text, caretAt = text.length, selectFrom = 0)
            else -> CodeEditor.Replacement(from, to, open + text + close, caretAt = open.length + text.length, selectFrom = open.length)
        }
    }

    private val ADDRESS = Regex("""^(https?://|ftp://|mailto:)\S+$""", RegexOption.IGNORE_CASE)

    /** What each selection acts on made a link: its address from the clipboard where that holds one, else to be typed over `url`. */
    fun link(editor: CodeEditor): Boolean {
        val clipboard = editor.clipboard.text?.trim()?.takeIf { ADDRESS.matches(it) }
        return editor.replaceEach(EditKind.OTHER) { selection ->
            val (from, to) = span(editor, selection)
            val text = editor.buffer.text(from, to)
            when {
                // An address selected is the link's target: its words are left to type.
                ADDRESS.matches(text) -> CodeEditor.Replacement(from, to, "[]($text)", caretAt = 1)
                clipboard != null -> "[$text]($clipboard)".let { CodeEditor.Replacement(from, to, it, caretAt = it.length) }
                else -> "[$text](url)".let { CodeEditor.Replacement(from, to, it, caretAt = it.length - 1, selectFrom = it.length - 4) }
            }
        }
    }

    private val HEADING = Regex("""^ {0,3}(#{1,6})[ \t]+""")

    /** The lines the selections touch, each once, in order. */
    private fun lines(editor: CodeEditor): List<Int> = editor.selections.flatMap { it.start.line..it.end.line }.distinct().sorted()

    /** Each line the selections touch rewritten by [transform], the carets keeping their places in what is left of the line. */
    private fun rewrite(editor: CodeEditor, transform: (String, Int) -> String): Boolean {
        val buffer = editor.buffer
        val changed = lines(editor).mapIndexedNotNull { index, line ->
            val old = buffer.line(line)
            val new = transform(old, index)
            if (new == old) null else line to new
        }
        if (changed.isEmpty()) return false
        val delta = changed.associate { (line, new) -> line to new.length - buffer.line(line).length }
        val after = editor.selections.map { selection ->
            fun moved(place: Place) = Place(place.line, (place.column + (delta[place.line] ?: 0)).coerceAtLeast(0))
            Selection(moved(selection.anchor), moved(selection.caret))
        }
        return editor.change(EditKind.OTHER, changed.map { (line, new) -> CodeEditor.Replacement(Place(line, 0), Place(line, buffer.lineLength(line)), new) }, after)
    }

    /** The heading level the lines the selections touch share, 0 for plain paragraphs; null where they differ. */
    fun headingLevel(editor: CodeEditor): Int? =
        texts(editor).filter { it.isNotBlank() }.map { HEADING.find(it)?.groupValues?.get(1)?.length ?: 0 }.distinct().singleOrNull()

    /** The list the lines the selections touch all are, a task list, bullets or numbers, or null where they are of none or of several. */
    fun listKind(editor: CodeEditor): MarkdownAction? {
        val kinds = texts(editor).filter { it.isNotBlank() }.map {
            when {
                TASK_ITEM.containsMatchIn(it) -> MarkdownAction.TASK
                BULLET.containsMatchIn(it) -> MarkdownAction.BULLETS
                NUMBER.containsMatchIn(it) -> MarkdownAction.NUMBERS
                else -> null
            }
        }.distinct()
        return kinds.singleOrNull()
    }

    /** [text] put after what each selection holds, the caret after it: what is selected stays. */
    fun insert(editor: CodeEditor, text: String): Boolean = editor.replaceEach(EditKind.OTHER) { selection ->
        CodeEditor.Replacement(selection.end, selection.end, text, caretAt = text.length)
    }

    /** The lines the selections touch made headings of [level], plain paragraphs for 0, or plain again where they are of that level. */
    fun heading(editor: CodeEditor, level: Int): Boolean = rewrite(editor) { text, _ ->
        val has = HEADING.find(text)
        val plain = if (has != null) text.substring(has.value.length) else text
        if (level == 0 || has?.groupValues?.get(1)?.length == level) plain else "#".repeat(level) + " " + plain
    }

    private val TASK_ITEM = Regex("""^(\s*(?:[-*+]|\d{1,9}[.)])\s+)\[([ xX])](\s|$)""")
    private val LIST_ITEM = Regex("""^(\s*(?:[-*+]|\d{1,9}[.)])\s+)""")

    /** The lines' task boxes ticked or unticked; a list item given a box, a plain line made a task. */
    fun task(editor: CodeEditor): Boolean = rewrite(editor) { text, _ ->
        val box = TASK_ITEM.find(text)
        when {
            box != null -> text.replaceRange(box.groups[2]!!.span, if (box.groupValues[2] == " ") "x" else " ")
            else -> {
                val item = LIST_ITEM.find(text)
                if (item != null) item.value + "[ ] " + text.substring(item.value.length)
                else if (text.isBlank()) text else text.takeWhile { it == ' ' || it == '\t' }.let { it + "- [ ] " + text.substring(it.length) }
            }
        }
    }

    private val QUOTED = Regex("""^ {0,3}>[ \t]?""")
    private val MARKER = Regex("""^(\s*)([-*+]|\d{1,9}[.)])\s+""")
    private val BULLET = Regex("""^\s*[-*+]\s+""")
    private val NUMBER = Regex("""^\s*\d{1,9}[.)]\s+""")

    /** The lines the selections touch, as texts. */
    private fun texts(editor: CodeEditor): List<String> = lines(editor).map { editor.buffer.line(it) }

    /** The lines set as a quote, or plain again where all of them are quoted. */
    fun quote(editor: CodeEditor): Boolean {
        val all = texts(editor).filter { it.isNotBlank() }.all { QUOTED.containsMatchIn(it) }
        return rewrite(editor) { text, _ ->
            when {
                text.isBlank() -> text
                all -> text.replaceFirst(QUOTED, "")
                else -> "> $text"
            }
        }
    }

    /** The lines set as a bulleted or a numbered list, or plain again where all of them already are that list. */
    fun list(editor: CodeEditor, numbered: Boolean): Boolean {
        val kind = if (numbered) NUMBER else BULLET
        val all = texts(editor).filter { it.isNotBlank() }.all { kind.containsMatchIn(it) }
        var number = 0
        return rewrite(editor) { text, _ ->
            if (text.isBlank()) return@rewrite text
            val marker = MARKER.find(text)
            val indent = marker?.groupValues?.get(1) ?: text.takeWhile { it == ' ' || it == '\t' }
            val content = if (marker != null) text.substring(marker.value.length) else text.substring(indent.length)
            when {
                all -> indent + content
                numbered -> indent + "${++number}. " + content
                else -> "$indent- $content"
            }
        }
    }
}
