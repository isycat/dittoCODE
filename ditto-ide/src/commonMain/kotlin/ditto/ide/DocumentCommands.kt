package ditto.ide

import ditto.ide.code.CodeEditor
import toolkit.appshell.keys.KeyChord
import toolkit.appshell.keys.KeyCodes
import toolkit.appshell.keys.KeyHold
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
    val chords: List<KeyChord>,
    val writes: Boolean,
    /** Its keys on macOS where they are not [chords] with Cmd for Ctrl: completion's Control+Space, as Cmd+Space is Spotlight's. */
    val macChords: List<toolkit.appshell.keys.KeyChord>? = null,
    /** What it does as a modifier key it is bound to alone goes down and is let go of; null where it runs as that is let go of. */
    private val hold: ((CodeCommands) -> KeyHold?)? = null,
    private val action: (CodeCommands) -> ((CodeDocument) -> Unit)?,
) {
    /** Whether it can run on [document] now: its language has it, and it does not write to a read-only document. */
    fun canRun(document: CodeDocument): Boolean = action(document.commands) != null && !(writes && document.readOnly)

    /** [hold] in [document], whose commands are asked for as the key goes down: they come and go with its view. */
    fun holdIn(document: CodeDocument): KeyHold? = hold?.let { hold ->
        var begun: KeyHold? = null
        KeyHold(
            pressed = { begun = hold(document.commands).also { it?.pressed?.invoke() } },
            cancelled = { begun?.cancelled?.invoke(); begun = null },
        ) { begun?.released?.invoke(); begun = null }
    }

    /** Runs it on [document], at its caret, where it can. */
    fun run(document: CodeDocument) {
        if (canRun(document)) action(document.commands)?.invoke(document)
    }
}

/** Every [DocumentCommand], in the order the keys page and the right-click menu list them. */
object DocumentCommands {
    private fun ctrlAlt(key: Int) = KeyChord(key, control = true, alt = true)

    val ALL: List<DocumentCommand> = listOf(
        DocumentCommand(
            CodeEditor.GO_TO_DEFINITION, "Go to definition", "Goes to where the name at the caret was declared",
            listOf(KeyChord(KeyCodes.F12), KeyChord(KeyCodes.B, control = true), KeyChord(KeyCodes.ENTER, control = true)), writes = false,
        ) { c -> c.goToDefinition?.let { go -> { d: CodeDocument -> go(d.editor.primary.caret) } } },
        DocumentCommand(
            CodeEditor.GO_TO_IMPLEMENTATION, "Go to implementation", "Lists the implementations of the class, interface or member at the caret, or goes to the one there is",
            listOf(ctrlAlt(KeyCodes.B)), writes = false,
        ) { c -> c.goToImplementation?.let { go -> { d: CodeDocument -> go(d.editor.primary.caret) } } },
        DocumentCommand(
            CodeEditor.PARAMETER_INFO, "Parameter info", "Shows what the call round the caret can be given, the parameter its argument goes to in bold",
            listOf(KeyChord(KeyCodes.P, control = true)), writes = false,
        ) { c -> c.parameterInfo?.let { show -> { _: CodeDocument -> show() } } },
        DocumentCommand(
            CodeEditor.FIND_USAGES, "Find usages", "Lists every use of the name at the caret in the project",
            listOf(KeyChord(KeyCodes.F7, alt = true)), writes = false,
        ) { c -> c.findUsages?.let { find -> { d: CodeDocument -> find(d.editor.primary.caret) } } },
        DocumentCommand(
            CodeEditor.RENAME, "Rename", "Renames the name at the caret, everywhere it is used",
            listOf(KeyChord(KeyCodes.F2), KeyChord(KeyCodes.F6, shift = true)), writes = true,
        ) { c -> c.rename?.let { rename -> { _: CodeDocument -> rename() } } },
        DocumentCommand(
            CodeEditor.INTRODUCE_VARIABLE, "Introduce variable", "Puts the selected expression, or one at the caret, in a new variable and uses it in its place",
            listOf(ctrlAlt(KeyCodes.V)), writes = true,
        ) { c -> c.introduceVariable?.let { make -> { _: CodeDocument -> make() } } },
        DocumentCommand(
            CodeEditor.EXTRACT_FUNCTION, "Extract function", "Puts the selected code, or an expression at the caret, in a new function and calls it in its place",
            listOf(ctrlAlt(KeyCodes.M)), writes = true,
        ) { c -> c.extractFunction?.let { make -> { _: CodeDocument -> make() } } },
        DocumentCommand(
            CodeEditor.INLINE, "Inline", "Puts what the variable, property or function at the caret stands for in place of its uses",
            listOf(ctrlAlt(KeyCodes.N)), writes = true,
        ) { c -> c.inline?.let { make -> { _: CodeDocument -> make() } } },
        DocumentCommand(
            CodeEditor.FIND, "Find", "Opens the find bar, what is selected on one line as what to look for",
            listOf(KeyChord(KeyCodes.F, control = true)), writes = false,
        ) { c -> c.find?.let { find -> { _: CodeDocument -> find(false) } } },
        DocumentCommand(
            CodeEditor.REPLACE, "Replace", "Opens the find bar with what to put in place of each match",
            listOf(KeyChord(KeyCodes.R, control = true)), writes = true,
        ) { c -> c.find?.let { find -> { _: CodeDocument -> find(true) } } },
        DocumentCommand(
            CodeEditor.FIND_NEXT, "Find next", "Selects the next match of what the find bar looks for",
            listOf(KeyChord(KeyCodes.F3)), writes = false,
        ) { c -> c.findStep?.takeIf { c.findShown() }?.let { step -> { _: CodeDocument -> step(true) } } },
        DocumentCommand(
            CodeEditor.FIND_PREVIOUS, "Find previous", "Selects the match before, of what the find bar looks for",
            listOf(KeyChord(KeyCodes.F3, shift = true)), writes = false,
        ) { c -> c.findStep?.takeIf { c.findShown() }?.let { step -> { _: CodeDocument -> step(false) } } },
        DocumentCommand(
            CodeEditor.FIND_IN_FILES, "Find in files", "Looks for text in every file of the project, what is selected as what to look for",
            listOf(KeyChord(KeyCodes.F, control = true, shift = true)), writes = false,
        ) { c -> c.findInFiles?.let { find -> { _: CodeDocument -> find() } } },
        DocumentCommand(
            CodeEditor.INSPECT, "Inspect", "Shows the type, declaration and documentation of the code at the caret: tapped, until Esc; held, while the key is down",
            listOf(KeyChord.alone(KeyCodes.ALT)), writes = false, hold = { it.inspectHold },
        ) { c -> c.inspect?.let { inspect -> { _: CodeDocument -> inspect() } } },
        DocumentCommand(
            CodeEditor.GO_TO_SYMBOL, "Go to symbol", "Lists the project's declarations whose names match what is typed, and opens the chosen one",
            listOf(KeyChord(KeyCodes.N, control = true, alt = true, shift = true)), writes = false,
        ) { c -> c.goToSymbol?.let { go -> { _: CodeDocument -> go() } } },
        DocumentCommand(
            CodeEditor.FILE_STRUCTURE, "File structure", "Lists the file's declarations as a tree, and goes to the chosen one",
            listOf(KeyChord(KeyCodes.F12, control = true)), writes = false,
        ) { c -> c.fileStructure?.let { show -> { _: CodeDocument -> show() } } },
        DocumentCommand(
            CodeEditor.COMPLETE, "Complete", "Lists what the word at the caret can be completed to",
            // Ctrl+Space is the window's: quick search.
            listOf(KeyChord(KeyCodes.SPACE, control = true, shift = true)), writes = true,
            macChords = listOf(KeyChord(KeyCodes.SPACE, shift = true, macControl = true)),
        ) { c -> c.complete?.let { complete -> { _: CodeDocument -> complete() } } },
        DocumentCommand(
            CodeEditor.SHOW_INTENTIONS, "Show intentions", "Lists the fixes and changes for the code at the caret",
            listOf(KeyChord(KeyCodes.ENTER, alt = true)), writes = true,
        ) { c -> c.showIntentions?.takeIf { c.intentionsUsable() }?.let { show -> { _: CodeDocument -> show() } } },
    )

    private val byId = ALL.associateBy { it.id }

    /** The command named [id], or null where none is. */
    fun find(id: String): DocumentCommand? = byId[id]
}
