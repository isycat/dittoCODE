package ditto.ide.markdown

import ditto.ide.CodeDocument
import ditto.ide.Disk
import ditto.ide.IdeKeys
import toolkit.appshell.keys.KeyAction
import toolkit.appshell.keys.KeyChord
import toolkit.appshell.keys.KeyCodes
import toolkit.appshell.keys.KeyContext
import toolkit.appshell.keys.KeyDeclaration
import toolkit.text.SourceText

/** The keys of a Markdown document, which the keys page lists while one is in front. */
val MARKDOWN_KEYS = KeyContext("markdown", "Markdown")

/** The keys of the Markdown selection bar, heard while it is up: an Alt key for each button, which holding Alt shows. */
val MARKDOWN_BAR_KEYS = KeyContext("markdown-bar", "Markdown selection bar")

/** Markdown's keys: its selection bar's and its formatting keys, declared for the keys page and run in its documents. */
object MarkdownKeys {
    val declarations: List<KeyDeclaration> by lazy {
        MarkdownAction.entries.filter { it in BAR_FORMATS }.map { action ->
            KeyDeclaration(action.id, action.title, action.explains, MARKDOWN_BAR_KEYS, barChords(action.id))
        } + BAR_MENUS.map { menu ->
            KeyDeclaration(menu.id, menu.title, menu.explains, MARKDOWN_BAR_KEYS, barChords(menu.id))
        } + MarkdownAction.entries.map { action ->
            KeyDeclaration(action.id, action.title, action.explains, MARKDOWN_KEYS, markdownChords(action))
        } + RUN_BLOCK + RUN_BLOCK_NEXT
    }

    /** Runs the code block the caret is in, where its language runs: as a notebook's Ctrl+Enter and Shift+Enter. */
    private val RUN_BLOCK = KeyDeclaration(
        "run-block", "Run code block", "Runs the code block the caret is in, with the blocks of its language above it",
        MARKDOWN_KEYS,
        // On macOS by the Control key too, as notebooks run a cell there.
        listOfNotNull(KeyChord(KeyCodes.ENTER, control = true), KeyChord(KeyCodes.ENTER, macControl = true).takeIf { Disk.mac }),
    )
    private val RUN_BLOCK_NEXT = KeyDeclaration(
        "run-block-next", "Run code block and go to the next", "Runs the code block the caret is in, then puts the caret in the next one",
        MARKDOWN_KEYS, listOf(KeyChord(KeyCodes.ENTER, shift = true)),
    )

    /**
     * The keys that run the caret's block, heard only while the caret is in a block that can run, where what it does
     * shows (the live view, or the source with the preview beside it): anywhere else Ctrl+Enter and Shift+Enter stay what
     * they are (a line break within the paragraph).
     */
    private fun runActions(document: CodeDocument): List<KeyAction> {
        val notebook = MarkdownModule.notebook(document)
        val editor = document.editor
        val here = { if (document.readOnly || document.modes?.shownView == null) null else notebook.blockAtCaret() }
        return listOf(
            KeyAction(IdeKeys.of(MARKDOWN_KEYS, RUN_BLOCK.id), enabled = { here() != null }) { here()?.let { notebook.run(it) } },
            KeyAction(IdeKeys.of(MARKDOWN_KEYS, RUN_BLOCK_NEXT.id), enabled = { here() != null }) {
                here()?.let { at -> notebook.run(at) { editor.selectOne(it) } }
            },
        )
    }

    /** A Markdown document's own keys, which come before the code editor's they may share (Ctrl+Shift+K is a link there). */
    fun actions(document: CodeDocument): List<KeyAction> {
        val bar = MarkdownModule.bar(document)
        val editor = document.editor
        // While the bar is up (a selection in Live or Source), Alt and a letter press its buttons, before the keys of the text.
        val up = { document.modes.let { it == null || it.sourceShown || it.shownView?.edits == true } && bar.shows(editor) }
        val barActions = MarkdownAction.entries.filter { it in BAR_FORMATS }.map { action ->
            KeyAction(IdeKeys.of(MARKDOWN_BAR_KEYS, action.id), enabled = up) { MarkdownEdits.perform(editor, action) }
        } + BAR_MENUS.map { (id, menu) ->
            KeyAction(IdeKeys.of(MARKDOWN_BAR_KEYS, id), enabled = up) { bar.menu = if (bar.menu == menu) null else menu }
        }
        return runActions(document) + barActions + MarkdownAction.entries.map { action ->
            KeyAction(IdeKeys.of(MARKDOWN_KEYS, action.id), enabled = { !document.readOnly }) { MarkdownEdits.perform(editor, action) }
        }
    }
}

/** The formatting actions the bar has a button for. */
private val BAR_FORMATS = setOf(
    MarkdownAction.BOLD, MarkdownAction.ITALIC, MarkdownAction.UNDERLINE, MarkdownAction.STRIKETHROUGH, MarkdownAction.CODE,
    MarkdownAction.LINK, MarkdownAction.QUOTE, MarkdownAction.BULLETS, MarkdownAction.NUMBERS, MarkdownAction.TASK,
)

/** A menu of the selection bar, as its key names it: its [title] and what it [explains]. */
private data class BarMenuKey(val id: String, val menu: BarMenu, val title: SourceText, val explains: SourceText)

/** The bar's three menus: their ids, what they open and how they are named. */
private val BAR_MENUS = listOf(
    BarMenuKey("emoji", BarMenu.EMOJI, "Emoji", "Opens the selection bar's Emoji menu"),
    BarMenuKey("text-size", BarMenu.SIZE, "Text size", "Opens the selection bar's Text size menu"),
    BarMenuKey("list", BarMenu.LIST, "List", "Opens the selection bar's List menu"),
)

/** The Alt key each bar button has until the person chooses another: its letter, 1 for numbers, - for bullets, X for the checklist. */
fun barChords(id: String): List<KeyChord> {
    val key = when (id) {
        "bold" -> KeyCodes.B
        "italic" -> KeyCodes.I
        "underline" -> KeyCodes.U
        "strikethrough" -> KeyCodes.S
        "code" -> KeyCodes.C
        "link" -> KeyCodes.K
        "quote" -> KeyCodes.Q
        "bullets" -> KeyCodes.MINUS
        "numbers" -> KeyCodes.DIGIT_1
        "task" -> KeyCodes.X
        "emoji" -> KeyCodes.E
        "text-size" -> KeyCodes.H
        "list" -> KeyCodes.L
        else -> error("no bar button $id")
    }
    return listOf(KeyChord(key, alt = true))
}

/** The keys each of a Markdown tab's formatting actions has until the person chooses others, as Typora and Markdown All in One have them. */
fun markdownChords(action: MarkdownAction): List<KeyChord> {
    fun ctrl(key: Int) = KeyChord(key, control = true)
    return listOf(
        when (action) {
            MarkdownAction.BOLD -> ctrl(KeyCodes.B)
            MarkdownAction.ITALIC -> ctrl(KeyCodes.I)
            MarkdownAction.UNDERLINE -> ctrl(KeyCodes.U)
            MarkdownAction.STRIKETHROUGH -> KeyChord(KeyCodes.S, control = true, shift = true)
            MarkdownAction.CODE -> ctrl(KeyCodes.BACK_QUOTE)
            // Ctrl+K and Ctrl+0 are quick search and the interface's usual size, which a text keeps.
            MarkdownAction.LINK -> KeyChord(KeyCodes.K, control = true, shift = true)
            MarkdownAction.HEADING_1 -> ctrl(KeyCodes.DIGIT_1)
            MarkdownAction.HEADING_2 -> ctrl(KeyCodes.DIGIT_2)
            MarkdownAction.HEADING_3 -> ctrl(KeyCodes.DIGIT_3)
            MarkdownAction.HEADING_4 -> ctrl(KeyCodes.DIGIT_4)
            MarkdownAction.HEADING_5 -> ctrl(KeyCodes.DIGIT_5)
            MarkdownAction.HEADING_6 -> ctrl(KeyCodes.DIGIT_6)
            MarkdownAction.PARAGRAPH -> KeyChord(KeyCodes.DIGIT_0, control = true, shift = true)
            MarkdownAction.TASK -> KeyChord(KeyCodes.X, alt = true)
            MarkdownAction.QUOTE -> KeyChord(KeyCodes.Q, control = true, shift = true)
            MarkdownAction.BULLETS -> KeyChord(KeyCodes.CLOSE_BRACKET, control = true, shift = true)
            MarkdownAction.NUMBERS -> KeyChord(KeyCodes.OPEN_BRACKET, control = true, shift = true)
        },
    )
}
