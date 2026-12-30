package ditto.ide

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.KeyEvent
import ditto.ide.code.Anchored
import ditto.ide.code.CodeBulb
import ditto.ide.code.CodeHint
import ditto.ide.code.CodeLayoutInfo
import ditto.ide.code.CodeMark
import ditto.ide.code.CodeStripe
import ditto.ide.code.CodeVision
import ditto.ide.code.Place
import ditto.ide.code.Selection

/**
 * Per-file marks shared across all split views of the same [CodeDocument.Shared]: problems, hints, and usage counts.
 */
internal class SharedMarks {
    var problems by mutableStateOf(Anchored.none<CodeMark>())
    var hints by mutableStateOf(Anchored.none<CodeHint>())
    var visions by mutableStateOf(Anchored.none<CodeVision>())

    fun clear() {
        problems = Anchored.none()
        hints = Anchored.none()
        visions = Anchored.none()
    }
}

/**
 * What a code document's panel marks in its text, from the last analysis or check: problems, the parameters' names before
 * arguments, usage counts above declarations (all shared across split views of the same file), and the scrollbar's ticks
 * for the uses of the name at this view's caret.
 */
class DocumentMarks internal constructor(private val shared: SharedMarks) {
    constructor() : this(SharedMarks())

    var problems: Anchored<CodeMark>
        get() = shared.problems
        set(value) { shared.problems = value }
    var hints: Anchored<CodeHint>
        get() = shared.hints
        set(value) { shared.hints = value }
    var visions: Anchored<CodeVision>
        get() = shared.visions
        set(value) { shared.visions = value }
    var stripes by mutableStateOf(emptyList<CodeStripe>())
}

/**
 * What a language's analysis adds to a code document's panel: problems and hints in its [DocumentMarks], completion,
 * refactorings, go to definition, Find Usages and hover. Kotlin's, Rust's and Slang's run where their analysers do (the
 * Kotlin compiler, rust-analyzer, slangd), beside the program on the JVM; a document whose language has none, or a
 * program where its analyser does not run, has none.
 */
interface DocumentAnalysis {
    /** Runs it while the panel shows: following the text, the caret and the analyser. */
    @Composable
    fun Run()

    /** A key, before the panel's own: whether a popup, a rename or a list took it. */
    fun key(event: KeyEvent): Boolean

    /** Text typed: a completion list follows it, an action list closes. */
    fun typed(text: String)

    /** Closes the completion list, as a jump away from the caret does. */
    fun closeCompletion()

    /** The popups over the text: completion, actions, refactorings' lists. */
    @Composable
    fun Popups(layout: CodeLayoutInfo)

    /** What the [StatusPill] says of a refactoring under way, after the caret's line and column. */
    @Composable
    fun Status()

    /** Goes to where the name at a place is declared; null where it cannot. */
    val goToDefinition: ((Place) -> Unit)? get() = null

    /** Lists the uses of the name at a place; [exact], of the declaration alone, as its usages are counted. */
    val findUsages: ((place: Place, exact: Boolean) -> Unit)? get() = null

    /** Lists the implementations of the class, interface or member named at a place, or goes to the one there is. */
    val goToImplementation: ((Place) -> Unit)? get() = null

    /** Shows the recursive expansion of the macro call at a place; null where the language has no macros. */
    val expandMacro: ((Place) -> Unit)? get() = null

    /** The file's declarations as a tree, for File Structure; null where the language cannot say. */
    val structure: (suspend () -> List<StructureNode>)? get() = null

    /** Shows what the call round the caret can be given (Parameter Info); null where the language cannot say. */
    val parameterInfo: (() -> Unit)? get() = null

    /** Whether the name at a place has a declaration to go to, as Ctrl underlines it. */
    val linkable: (suspend (Place) -> Boolean)? get() = null

    /** The range of the link or reference at a place, underlined whole under Ctrl; null where the language underlines by words. */
    val linkAt: ((Place) -> Pair<Place, Place>?)? get() = null

    /** Follows the link at a place (Ctrl+click), where the language's links are not declarations to go to. */
    val followLink: ((Place) -> Unit)? get() = null

    /**
     * What is at a place or selected: its type, declaration and documentation. For the pointer resting there, of a name, if it
     * is known by now; asked for by the person (Inspect), of any code that has a type, once it is known.
     */
    val inspect: (suspend (at: Selection, asked: Boolean) -> Inspection?)? get() = null

    val rename: (() -> Unit)? get() = null
    val introduceVariable: (() -> Unit)? get() = null
    val extractFunction: (() -> Unit)? get() = null
    val inline: (() -> Unit)? get() = null

    /** Offers completion, as Ctrl+Shift+Space asks. */
    val complete: (() -> Unit)? get() = null

    /** Lists the actions at the caret (Alt+Enter). */
    val showIntentions: (() -> Unit)? get() = null

    /** Whether the actions can be listed now. */
    val intentionsUsable: Boolean get() = false

    /** What the completion list offers now, as shown; null while none is open. */
    val offered: List<String>? get() = null

    /** What the actions' list offers now, as shown; null while none is open. */
    val intentionsOffered: List<String>? get() = null

    /** What Parameter Info shows now; null while it is closed. */
    val parameterInfoShown: ParameterInfo? get() = null

    /** The macro expansion shown now; null while none is. */
    val macroExpansionShown: MacroExpansion? get() = null

    /** The bulb on the caret's line, where it has actions. */
    val bulb: CodeBulb? get() = null

    /** The bulb clicked. */
    fun onBulb() {}

    /** The text lost the keyboard. */
    fun onBlur() {}
}
