package ditto.ide

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.IntOffset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ditto.ide.code.CodeActions
import ditto.ide.code.CodeEditor
import ditto.ide.code.EditKind
import ditto.ide.code.Place
import ditto.ide.code.Selection
import ditto.ide.code.SpellMarks
import ditto.ide.code.StringFamily
import ditto.ide.code.StringManipulation
import toolkit.text.loc
import toolkit.ui.CommandFailures
import toolkit.ui.EditorPopup
import toolkit.ui.LocalCommandFailures
import toolkit.ui.runCommand
import toolkit.ui.spell.SpellChecking
import toolkit.ui.spell.SpellWord
import com.isycat.compose.ditto.MenuContent
import com.isycat.compose.ditto.MenuEntry
import com.isycat.compose.ditto.MenuItem
import com.isycat.compose.ditto.MenuLine

/**
 * What the editor's menu and keys can do that its views know: a Kotlin name's definition, its usages, and renaming it.
 * Null where the language has none, so the menu offers only what applies.
 */
class CodeCommands(
    val goToDefinition: ((Place) -> Unit)? = null, val rename: (() -> Unit)? = null, val findUsages: ((Place) -> Unit)? = null,
    val introduceVariable: (() -> Unit)? = null, val extractFunction: (() -> Unit)? = null, val inline: (() -> Unit)? = null,
    val find: ((replace: Boolean) -> Unit)? = null, val findStep: ((forward: Boolean) -> Unit)? = null, val findInFiles: (() -> Unit)? = null,
    val complete: (() -> Unit)? = null, val showIntentions: (() -> Unit)? = null,
    val goToImplementation: ((Place) -> Unit)? = null, val parameterInfo: (() -> Unit)? = null, val inspect: (() -> Unit)? = null, val goToSymbol: (() -> Unit)? = null,
    val fileStructure: (() -> Unit)? = null, val expandMacro: ((Place) -> Unit)? = null,
    /** Whether the find bar shows, which find next and previous step through. */
    val findShown: () -> Boolean = { false },
    /** Whether intentions can be listed now: one caret, a writable file, nothing else under way. */
    val intentionsUsable: () -> Boolean = { true },
    /** What the completion list offers now, as shown; null while none is open. */
    val offered: () -> List<String>? = { null },
    /** What the actions' list (Alt+Enter) offers now, as shown; null while none is open. */
    val intentionsOffered: () -> List<String>? = { null },
    /** What Parameter Info shows now; null while it is closed. */
    val parameterInfoShown: () -> ParameterInfo? = { null },
    /** What Inspect does as Alt alone, or another modifier it is bound to, goes down and is let go of. */
    val inspectHold: toolkit.appshell.keys.KeyHold? = null,
    /** What Inspect shows now; null while it is closed. */
    val inspectionShown: () -> Inspection? = { null },
    /** The macro expansion shown now; null while none is. */
    val macroExpansionShown: () -> MacroExpansion? = { null },
    /** The light bulb shown on the caret's line, where there is one. */
    val bulb: () -> ditto.ide.code.CodeBulb? = { null },
    /** What the analysis has marked in the text now: problems, hints, usage counts, the uses of the name at the caret. */
    val marks: DocumentMarks = DocumentMarks(),
)

/**
 * The right-click menu of the code editor, as IntelliJ's: a misspelled word's suggestions first (one choice replaces
 * the word, as one undo step), Add to dictionary (the system's user dictionary) and Ignore; then Cut, Copy, Paste and
 * Select all, in Kotlin Go to definition, Find usages, Rename, Introduce variable, Extract function and Inline, and String manipulation's commands that apply, by family. [keys] gives the keys each command has in the keymap, which
 * the row shows. A right click outside the selection moves the caret there first, as every editor's does.
 */
class EditorMenuState(
    private val editor: CodeEditor,
    private val marks: SpellMarks,
    private val commands: () -> CodeCommands = { CodeCommands() },
    private val keys: (String) -> String? = { null },
) {
    /** What is open: the word under the click (null if none misspelled), where in the window, and its suggestions once asked (null while they are). */
    class Open(val word: SpellWord?, val at: IntOffset, val suggestions: List<String>?, val place: Place)

    var open: Open? by mutableStateOf(null)
        private set

    /** A right click at [place], the window point [at]. */
    fun request(place: Place, at: IntOffset) {
        if (editor.selections.none { place >= it.start && place <= it.end && !it.empty }) editor.selectOne(place)
        val word = marks.wordAt(editor.buffer.offsetOf(place))
        open = Open(word, at, null, place)
    }

    fun close() {
        open = null
    }

    internal suspend fun suggest() {
        val current = open ?: return
        val word = current.word ?: return
        if (current.suggestions != null) return
        val session = SpellChecking.active ?: return close()
        val found = if (repeated(word)) emptyList() else withContext(Dispatchers.Default) { session.suggestions(word.text, SUGGESTIONS) }
        if (open?.word === word) open = Open(word, current.at, found, current.place)
    }

    /** Replaces the word with [text] as one undo step, the caret after it. */
    internal fun replace(word: SpellWord, text: String) {
        val buffer = editor.buffer
        if (word.range.first < 0 || word.range.last >= buffer.length) return
        val from = buffer.placeOf(word.range.first)
        val to = buffer.placeOf(word.range.last + 1)
        // The word has moved if the text has: nothing is replaced then.
        if (buffer.text(from, to) != word.text) return
        editor.change(EditKind.REPLACE, listOf(CodeEditor.Replacement(from, to, text)), listOf(Selection(ditto.ide.code.TextChange.endOf(from, text))))
    }

    /** Whether [word] is marked as the word before it written again (`the the`), read on its line. */
    private fun repeated(word: SpellWord): Boolean {
        val session = SpellChecking.active ?: return false
        val buffer = editor.buffer
        if (word.range.first < 0 || word.range.last >= buffer.length) return false
        val from = buffer.placeOf(word.range.first)
        val to = buffer.placeOf(word.range.last + 1)
        if (from.line != to.line || buffer.text(from, to) != word.text) return false
        val lineText = buffer.line(from.line)
        return session.repeats(lineText.subSequence(0, to.column), SpellWord(word.text, from.column until to.column))
    }

    /** Deletes a repeated [word] with the spaces before it, as one undo step, the caret where it was. */
    internal fun deleteRepeated(word: SpellWord) {
        val buffer = editor.buffer
        if (word.range.first < 0 || word.range.last >= buffer.length) return
        val wordStart = buffer.placeOf(word.range.first)
        val wordEnd = buffer.placeOf(word.range.last + 1)
        if (buffer.text(wordStart, wordEnd) != word.text) return
        val lineText = buffer.line(wordStart.line)
        var col = wordStart.column
        while (col > 0 && (lineText[col - 1] == ' ' || lineText[col - 1] == '\t')) col--
        val from = Place(wordStart.line, col)
        editor.change(EditKind.REPLACE, listOf(CodeEditor.Replacement(from, wordEnd, "")), listOf(Selection(from)))
    }

    internal fun items(open: Open): List<MenuEntry> = buildList {
        val word = open.word
        if (word != null && repeated(word)) {
            // A word written twice running: the fix is deleting it, as Windows offers.
            add(MenuItem("Delete repeated word".loc) { deleteRepeated(word) })
            add(MenuLine)
        } else if (word != null) {
            val suggestions = open.suggestions.orEmpty()
            if (suggestions.isEmpty()) add(MenuItem("No suggestions".loc, enabled = false))
            for (suggestion in suggestions) add(MenuItem(suggestion) { replace(word, suggestion) })
            add(MenuItem("Add to dictionary".loc) { SpellChecking.session?.addToDictionary(word.text) })
            add(MenuItem("Ignore".loc) { SpellChecking.session?.ignore(word.text) })
            add(MenuLine)
        }
        val write = !editor.readOnly
        add(MenuItem("Cut".loc, keys = keysOf("cut"), enabled = write) { CodeActions.cut(editor) })
        add(MenuItem("Copy".loc, keys = keysOf("copy")) { CodeActions.copy(editor) })
        val canPaste = editor.clipboard.asked || editor.clipboard.text != null || (editor.language.editing != null && editor.clipboard.hasImage())
        add(MenuItem("Paste".loc, keys = keysOf("paste"), enabled = write && canPaste) { editor.clipboard.read { CodeActions.paste(editor) } })
        add(MenuItem("Select all".loc, keys = keysOf("select-all")) { CodeActions.selectAll(editor) })
        val here = commands()
        val definition = here.goToDefinition
        val rename = here.rename
        val usages = here.findUsages
        val implementation = here.goToImplementation
        val introduce = here.introduceVariable
        val extract = here.extractFunction
        val inline = here.inline
        if (definition != null || implementation != null || usages != null || here.inspect != null || here.expandMacro != null || rename != null || introduce != null || extract != null || inline != null) add(MenuLine)
        here.inspect?.let { inspect -> add(MenuItem("Inspect".loc, keys = keysOf(CodeEditor.INSPECT)) { inspect() }) }
        if (definition != null) add(MenuItem("Go to definition".loc, keys = keysOf("go-to-definition")) { definition(open.place) })
        if (implementation != null) add(MenuItem("Go to implementation".loc, keys = keysOf("go-to-implementation")) { implementation(open.place) })
        if (usages != null) add(MenuItem("Find usages".loc, keys = keysOf("find-usages")) { usages(open.place) })
        here.expandMacro?.let { expand -> add(MenuItem("Expand macro".loc) { expand(open.place) }) }
        if (rename != null) add(MenuItem("Rename…".loc, keys = keysOf("rename"), enabled = write) { rename() })
        if (introduce != null) add(MenuItem("Introduce variable…".loc, keys = keysOf("introduce-variable"), enabled = write) { introduce() })
        if (extract != null) add(MenuItem("Extract function…".loc, keys = keysOf("extract-function"), enabled = write) { extract() })
        if (inline != null) add(MenuItem("Inline…".loc, keys = keysOf("inline"), enabled = write) { inline() })
        if (write) {
            add(MenuLine)
            add(MenuItem("String manipulation".loc, submenu = ::stringItems))
        }
    }

    /** The keys of the command [id] as the row shows them. */
    private fun keysOf(id: String) = keys(id).orEmpty()

    /** String manipulation's commands by family, each family a submenu of those that apply here. */
    private fun stringItems(): List<MenuItem> = StringFamily.entries.mapNotNull { family ->
        val rows = StringManipulation.commands.filter { it.family == family && it.applies(editor) }
            .map { command -> MenuItem(command.title.loc, keys = keysOf(command.id)) { command.run(editor) } }
        if (rows.isEmpty()) null else MenuItem(family.title.loc, submenu = { rows })
    }

    private companion object {
        const val SUGGESTIONS = 6
    }
}

/** [state]'s menu, where one is open. */
@Composable
fun EditorMenu(state: EditorMenuState) {
    val open = state.open ?: return
    LaunchedEffect(open.word) { state.suggest() }
    if (open.word != null && open.suggestions == null) return
    val failures = LocalCommandFailures.current
    val entries = remember(open, failures) { state.items(open).map { it.saying(failures) } }
    EditorPopup(onDismissRequest = state::close, at = open.at, focusable = true) {
        DittoParts { MenuContent(entries, onClose = state::close) }
    }
}

/** This entry, whose command says so through [failures] where it fails, as the host's own menus do ([runCommand]). */
private fun MenuEntry.saying(failures: CommandFailures?): MenuEntry = if (this !is MenuItem) this else MenuItem(
    text, keys = keys, enabled = enabled, submenu = submenu?.let { inner -> { inner().map { it.saying(failures) } } },
    onClick = { runCommand(text, failures, onClick) },
)
