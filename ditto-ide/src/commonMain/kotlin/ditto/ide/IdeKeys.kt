package ditto.ide

import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeKeyCommands
import ditto.ide.code.StringManipulation
import toolkit.appshell.keys.KeyAction
import toolkit.appshell.keys.KeyChord
import toolkit.appshell.keys.KeyContext
import toolkit.appshell.keys.KeyDeclaration
import toolkit.appshell.keys.Keymap

/**
 * Every key the code editors declare, the same in every host: the editor's IDE module installs them, so its keys page
 * lists and rebinds them before any code document is open, and the standalone IDE lists them on its own. Each
 * document runs them as its own ([actionsOf]), from the one keymap file every program on the host shares.
 */
object IdeKeys {
    val all: List<KeyDeclaration> by lazy {
        // The languages' keys first, as the keys page lists them.
        LanguageModule.all.flatMap { it.keys } + CodeKeyCommands.ALL.map { command ->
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
     * [document]'s keys, rebindable on the keys page, heard while its text has the keyboard: its language's own (a
     * Markdown file's selection bar's and formatting keys), then every code document's commands.
     */
    fun actionsOf(document: CodeDocument): List<KeyAction> = LanguageModule.of(document.editor.language)?.keyActions(document).orEmpty() + codeActions(document)

    /** The commands of every code document, which its right-click menu offers. */
    private fun codeActions(document: CodeDocument): List<KeyAction> {
        val editor = document.editor
        // Every key of the editor's, each a command on the keys page, heard from its text (a key the window gets, from a
        // field or a preview, leaves the text alone); the clipboard's and Select All also from the window, as before.
        return CodeKeyCommands.ALL.map { command ->
            KeyAction(of(CODE_KEYS, command.id), enabled = { command.canRun(editor) }, fromWindow = command.id in WINDOW_COMMANDS) { command.perform(editor) }
        } + DocumentCommands.ALL.map { command ->
            KeyAction(of(CODE_KEYS, command.id), enabled = { command.canRun(document) }, hold = command.holdIn(document)) { command.run(document) }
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
    private val runs: (KeyDeclaration, KeyChord) -> Boolean,
) {
    /** The keys of a host with [keymap] in hand. */
    constructor(keymap: Keymap<*>) : this(keymap::label, { action, chord -> chord in keymap.chords(action) })

    /** The code editor's commands the keymap answers in its place: every one of them, so a key rebound leaves its old one. */
    val keymapCommands: Set<String> get() = CODE_COMMANDS

    /** The keys of [document]'s action [id] in [context] (a language's own, as Markdown's), or null where none. */
    fun of(document: CodeDocument, context: KeyContext, id: String): String? = labelOf(document, id) { it == context }

    /** The keys of [document]'s code command [id] (a code editor or string manipulation command), or null where none. */
    fun ofCode(document: CodeDocument, id: String): String? = labelOf(document, id) { it == CODE_KEYS || it == STRING_KEYS }

    /** Whether [chord] presses the keys of the code command [id], where a key reaches a field of the editor's (the find bar's). */
    fun runsCode(id: String, chord: KeyChord): Boolean = runs(IdeKeys.of(CODE_KEYS, id), chord)

    private fun labelOf(document: CodeDocument, id: String, context: (KeyContext) -> Boolean): String? =
        document.keyActions.firstOrNull { it.id == id && context(it.context) }?.let(label)

    /**
     * Runs the action of [document]'s that [chord], a key that reached its text, presses; whether one took it. A code
     * editor command that did nothing (no fold at the caret) lets its key go on, to the window's commands.
     */
    fun press(document: CodeDocument, chord: KeyChord): Boolean {
        val action = document.keyActions.firstOrNull { runs(it, chord) && it.enabled() } ?: return false
        if (action.context == CODE_KEYS) CodeKeyCommands.find(action.id)?.let { return it.perform(document.editor) }
        action.run()
        return true
    }
}

/** The keys of a code document's own commands, which its right-click menu names. */
val CODE_KEYS = KeyContext("code", "Code editor")

/** String manipulation's commands in a code document ([StringManipulation]). */
val STRING_KEYS = KeyContext("strings", "String manipulation")

/** The editor commands a key that reached the window runs too, the clipboard's and Select All, as the window's own Copy would. */
private val WINDOW_COMMANDS = setOf(CodeEditor.CUT, CodeEditor.COPY, CodeEditor.PASTE, CodeEditor.SELECT_ALL)

/** The code editor's commands the keymap answers, all of them: their keys are the keymap's, and the editor's own keys leave them. */
val CODE_COMMANDS: Set<String> = CodeKeyCommands.ALL.mapTo(LinkedHashSet()) { it.id } + DocumentCommands.ALL.map { it.id }

/** The keys each code command has until the person chooses others, as IntelliJ has them. */
fun codeChords(id: String, mac: Boolean = MAC): List<KeyChord> {
    DocumentCommands.find(id)?.macChords?.takeIf { mac }?.let { return it }
    return DocumentCommands.find(id)?.chords ?: CodeKeyCommands[id].chordsFor(mac)
}

/** Whether this runs on macOS, where a command's own keys may differ ([DocumentCommand.macChords]). */
private val MAC = Disk.mac


