package ditto.ide

import toolkit.appshell.keys.matches
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeKeyCommands
import ditto.ide.code.StringManipulation
import ditto.ide.code.languages.MarkdownLanguage
import ditto.ide.markdown.BarMenu
import ditto.ide.markdown.MarkdownAction
import ditto.ide.markdown.MarkdownEdits
import toolkit.appshell.keys.KeyAction
import toolkit.appshell.keys.KeyChord
import toolkit.appshell.keys.KeyContext
import toolkit.appshell.keys.KeyDeclaration
import toolkit.appshell.keys.Keymap
import toolkit.text.SourceText

/**
 * Every key the code editors declare, the same in every host: the editor's IDE module installs them, so its keys page
 * lists and rebinds them before any code or Markdown tab is open, and the standalone IDE lists them on its own. Each
 * document runs them as its own ([actionsOf]), from the one keymap file every program on the host shares.
 */
object IdeKeys {
    val all: List<KeyDeclaration> by lazy {
        MarkdownAction.entries.filter { it in BAR_FORMATS }.map { action ->
            KeyDeclaration(action.id, action.title, action.explains, MARKDOWN_BAR_KEYS, barChords(action.id))
        } + BAR_MENUS.map { menu ->
            KeyDeclaration(menu.id, menu.title, menu.explains, MARKDOWN_BAR_KEYS, barChords(menu.id))
        } + MarkdownAction.entries.map { action ->
            KeyDeclaration(action.id, action.title, action.explains, MARKDOWN_KEYS, markdownChords(action))
        } + CodeKeyCommands.ALL.map { command ->
            KeyDeclaration(command.id, command.title, command.explains, CODE_KEYS, codeChords(command.id))
        } + DocumentCommands.ALL.map { command ->
            KeyDeclaration(command.id, command.title, command.explains, CODE_KEYS, codeChords(command.id))
        } + StringManipulation.commands.map { command ->
            // Unbound until the person gives one a key: quick search and the right-click menu find them, as only what applies.
            KeyDeclaration(command.id, command.title, command.family.explains, STRING_KEYS, emptyList())
        }
    }

    private val byKey by lazy { all.associateBy { it.key } }

    /** The key declared in [context] as [id]. */
    fun of(context: KeyContext, id: String): KeyDeclaration =
        byKey["${context.id}/$id"] ?: throw IllegalArgumentException("the code editors declare no key ${context.id}/$id")

    /**
     * [document]'s keys, rebindable on the keys page, heard while its text has the keyboard: a Markdown file's
     * selection bar's and formatting keys (bold, italic, a link, headings and a task box, on the selection or the word at
     * the caret), then every code document's commands.
     */
    fun actionsOf(document: CodeDocument): List<KeyAction> = markdownActions(document) + codeActions(document)

    /** A Markdown document's own keys, which come before the code editor's they may share (Ctrl+Shift+K is a link there). */
    private fun markdownActions(document: CodeDocument): List<KeyAction> {
        if (document.editor.language !== MarkdownLanguage) return emptyList()
        val bar = document.bar
        val editor = document.editor
        // While the bar is up (a selection in Live or Source), Alt and a letter press its buttons, before the keys of the text.
        val up = { document.markdownMode != MarkdownMode.PREVIEW && bar.shows(editor) }
        val barActions = MarkdownAction.entries.filter { it in BAR_FORMATS }.map { action ->
            KeyAction(of(MARKDOWN_BAR_KEYS, action.id), enabled = up) { MarkdownEdits.perform(editor, action) }
        } + BAR_MENUS.map { (id, menu) ->
            KeyAction(of(MARKDOWN_BAR_KEYS, id), enabled = up) { bar.menu = if (bar.menu == menu) null else menu }
        }
        return barActions + MarkdownAction.entries.map { action ->
            KeyAction(of(MARKDOWN_KEYS, action.id), enabled = { !document.readOnly }) { MarkdownEdits.perform(editor, action) }
        }
    }

    /** The commands of every code document, which its right-click menu offers. */
    private fun codeActions(document: CodeDocument): List<KeyAction> {
        val editor = document.editor
        // Every key of the editor's, each a command on the keys page, heard from its text (a key the window gets, from a
        // field or a preview, leaves the text alone); the clipboard's and Select All also from the window, as before.
        return CodeKeyCommands.ALL.map { command ->
            KeyAction(of(CODE_KEYS, command.id), enabled = { command.canRun(editor) }, fromWindow = command.id in WINDOW_COMMANDS) { command.perform(editor) }
        } + DocumentCommands.ALL.map { command ->
            KeyAction(of(CODE_KEYS, command.id), enabled = { command.canRun(document) }) { command.run(document) }
        } + StringManipulation.commands.map { command ->
            KeyAction(of(STRING_KEYS, command.id), enabled = { command.applies(editor) }) { command.run(editor) }
        }
    }
}

/**
 * How a host's keymap reaches its code documents ([CodeHost.keys]): each document's keys ([CodeDocument.keyActions])
 * run from the key that reaches its text as the person bound them ([runs]), and its menus, its selection bar and quick
 * search write the keys bound ([label]). The editor's IDE module and the standalone IDE both answer through it.
 */
class DocumentKeys(
    private val label: (KeyDeclaration) -> String?,
    private val runs: (KeyDeclaration, java.awt.event.KeyEvent) -> Boolean,
) {
    /** The keys of a host with [keymap] in hand. */
    constructor(keymap: Keymap<*>) : this(keymap::label, { action, event -> keymap.chords(action).any { it.matches(event) } })

    /** The code editor's commands the keymap answers in its place: every one of them, so a key rebound leaves its old one. */
    val keymapCommands: Set<String> get() = CODE_COMMANDS

    /** The keys of [document]'s Markdown [action], or null where none. */
    fun of(document: CodeDocument, action: MarkdownAction): String? = labelOf(document, action.id) { it == MARKDOWN_KEYS }

    /** The keys of [document]'s code command [id] (a code editor or string manipulation command), or null where none. */
    fun ofCode(document: CodeDocument, id: String): String? = labelOf(document, id) { it == CODE_KEYS || it == STRING_KEYS }

    /** Whether [event] presses the keys of the code command [id], where a key reaches a field of the editor's (the find bar's). */
    fun runsCode(id: String, event: java.awt.event.KeyEvent): Boolean = runs(IdeKeys.of(CODE_KEYS, id), event)

    /** The keys of [document]'s selection bar button [id], or null where none. */
    fun ofBar(document: CodeDocument, id: String): String? = labelOf(document, id) { it == MARKDOWN_BAR_KEYS }

    private fun labelOf(document: CodeDocument, id: String, context: (KeyContext) -> Boolean): String? =
        document.keyActions.firstOrNull { it.id == id && context(it.context) }?.let(label)

    /**
     * Runs the action of [document]'s that [event], a key that reached its text, presses; whether one took it. A code
     * editor command that did nothing (no fold at the caret) lets its key go on, to the window's commands.
     */
    fun press(document: CodeDocument, event: java.awt.event.KeyEvent): Boolean {
        val action = document.keyActions.firstOrNull { it.enabled() && runs(it, event) } ?: return false
        if (action.context == CODE_KEYS) CodeKeyCommands.find(action.id)?.let { return it.perform(document.editor) }
        action.run()
        return true
    }
}

/** The keys of a Markdown document, which the keys page lists while one is in front. */
val MARKDOWN_KEYS = KeyContext("markdown", "Markdown")

/** The keys of a code document's own commands, which its right-click menu names. */
val CODE_KEYS = KeyContext("code", "Code editor")

/** String manipulation's commands in a code document ([StringManipulation]). */
val STRING_KEYS = KeyContext("strings", "String manipulation")

/** The keys of the Markdown selection bar, heard while it is up: an Alt key for each button, which holding Alt shows. */
val MARKDOWN_BAR_KEYS = KeyContext("markdown-bar", "Markdown selection bar")

/** The editor commands a key that reached the window runs too, the clipboard's and Select All, as the window's own Copy would. */
private val WINDOW_COMMANDS = setOf(CodeEditor.CUT, CodeEditor.COPY, CodeEditor.PASTE, CodeEditor.SELECT_ALL)

/** The code editor's commands the keymap answers, all of them: their keys are the keymap's, and the editor's own keys leave them. */
val CODE_COMMANDS: Set<String> = CodeKeyCommands.ALL.mapTo(LinkedHashSet()) { it.id } + DocumentCommands.ALL.map { it.id }

/** The keys each code command has until the person chooses others, as IntelliJ has them. */
fun codeChords(id: String, mac: Boolean = MAC): List<KeyChord> {
    DocumentCommands.find(id)?.macChords?.takeIf { mac }?.let { return it }
    return (DocumentCommands.find(id)?.chords ?: CodeKeyCommands[id].chords).map { KeyChord(it.key, control = it.ctrl, shift = it.shift, alt = it.alt) }
}

/** Whether this runs on macOS, where a command's own keys may differ ([DocumentCommand.macChords]). */
private val MAC = System.getProperty("os.name").orEmpty().startsWith("Mac")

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
        "bold" -> java.awt.event.KeyEvent.VK_B
        "italic" -> java.awt.event.KeyEvent.VK_I
        "underline" -> java.awt.event.KeyEvent.VK_U
        "strikethrough" -> java.awt.event.KeyEvent.VK_S
        "code" -> java.awt.event.KeyEvent.VK_C
        "link" -> java.awt.event.KeyEvent.VK_K
        "quote" -> java.awt.event.KeyEvent.VK_Q
        "bullets" -> java.awt.event.KeyEvent.VK_MINUS
        "numbers" -> java.awt.event.KeyEvent.VK_1
        "task" -> java.awt.event.KeyEvent.VK_X
        "emoji" -> java.awt.event.KeyEvent.VK_E
        "text-size" -> java.awt.event.KeyEvent.VK_H
        "list" -> java.awt.event.KeyEvent.VK_L
        else -> error("no bar button $id")
    }
    return listOf(KeyChord(key, alt = true))
}

/** The keys each of a Markdown tab's formatting actions has until the person chooses others, as Typora and Markdown All in One have them. */
fun markdownChords(action: MarkdownAction): List<KeyChord> {
    fun ctrl(key: Int) = KeyChord(key, control = true)
    return listOf(
        when (action) {
            MarkdownAction.BOLD -> ctrl(java.awt.event.KeyEvent.VK_B)
            MarkdownAction.ITALIC -> ctrl(java.awt.event.KeyEvent.VK_I)
            MarkdownAction.UNDERLINE -> ctrl(java.awt.event.KeyEvent.VK_U)
            MarkdownAction.STRIKETHROUGH -> KeyChord(java.awt.event.KeyEvent.VK_S, control = true, shift = true)
            MarkdownAction.CODE -> ctrl(java.awt.event.KeyEvent.VK_BACK_QUOTE)
            // Ctrl+K and Ctrl+0 are quick search and the interface's usual size, which a text keeps.
            MarkdownAction.LINK -> KeyChord(java.awt.event.KeyEvent.VK_K, control = true, shift = true)
            MarkdownAction.HEADING_1 -> ctrl(java.awt.event.KeyEvent.VK_1)
            MarkdownAction.HEADING_2 -> ctrl(java.awt.event.KeyEvent.VK_2)
            MarkdownAction.HEADING_3 -> ctrl(java.awt.event.KeyEvent.VK_3)
            MarkdownAction.HEADING_4 -> ctrl(java.awt.event.KeyEvent.VK_4)
            MarkdownAction.HEADING_5 -> ctrl(java.awt.event.KeyEvent.VK_5)
            MarkdownAction.HEADING_6 -> ctrl(java.awt.event.KeyEvent.VK_6)
            MarkdownAction.PARAGRAPH -> KeyChord(java.awt.event.KeyEvent.VK_0, control = true, shift = true)
            MarkdownAction.TASK -> KeyChord(java.awt.event.KeyEvent.VK_X, alt = true)
            MarkdownAction.QUOTE -> KeyChord(java.awt.event.KeyEvent.VK_Q, control = true, shift = true)
            MarkdownAction.BULLETS -> KeyChord(java.awt.event.KeyEvent.VK_CLOSE_BRACKET, control = true, shift = true)
            MarkdownAction.NUMBERS -> KeyChord(java.awt.event.KeyEvent.VK_OPEN_BRACKET, control = true, shift = true)
        },
    )
}

