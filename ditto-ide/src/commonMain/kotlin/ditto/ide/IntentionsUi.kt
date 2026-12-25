package ditto.ide

import com.isycat.compose.ditto.Tone
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import ditto.ide.code.BulbKind
import ditto.ide.code.CodeBulb
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeLayoutInfo
import ditto.ide.code.CodeThemes
import ditto.ide.code.EditKind
import ditto.ide.code.Place
import ditto.ide.code.Selection
import ditto.ide.code.kotlin.KotlinAction
import ditto.ide.code.kotlin.KotlinAnalyses
import ditto.ide.code.kotlin.KotlinFollow
import ditto.ide.code.kotlin.KotlinActionKind
import ditto.ide.code.kotlin.KotlinChanges
import com.isycat.compose.ditto.MenuChoices
import com.isycat.compose.ditto.MenuHeading
import com.isycat.compose.ditto.MenuItem

/**
 * What an [IntentionsUi] takes of a language: the actions at the caret and the edits each makes. Kotlin's are the Kotlin
 * compiler's intentions and fixes ([KotlinIntentionSource]), a language server's code actions ([ServerIntentionSource]).
 */
interface IntentionSource<A : Any> {
    /** How long the caret rests before its actions are asked for, in milliseconds (0 where they come from an analysis already made). */
    val pause: Long get() = 0

    /** What makes the actions at the caret worth asking for again (an analysis finished); read where the interface follows it. */
    fun trigger(): Any?

    fun text(action: A): String

    /** The bulb the list shows by [action]. */
    fun kind(action: A): BulbKind

    /** Whether [action] fixes an error at the caret, which turns the bulb on its line red. */
    fun fixesError(action: A): Boolean = kind(action) == BulbKind.QUICK_FIX

    /** The actions [action] asks to choose from, under a title, where it asks. */
    fun choice(action: A): Pair<String, List<A>>? = null

    /**
     * The actions for the caret at [caret], for the text as it is now: those the last analysis gives, or, where [analyse] (the
     * list was asked for), those of the text analysed first; null where there is no analysis of the text.
     */
    suspend fun at(caret: Place, analyse: Boolean): List<A>?

    /** [action]'s edits, for the text [text] as it stood with the caret at [caret]; null where it makes none. */
    suspend fun change(action: A, text: String, caret: Place): IntentionChange?
}

/** What an action does to the text: [edits] (their places in the text before), and the selection after them, from [anchor] to [caret]. */
class IntentionChange(val edits: List<CodeEditor.Replacement>, val caret: Place, val anchor: Place = caret)

/**
 * IntelliJ's light bulb and Alt+Enter: after each analysis, the actions for the caret are worked out off the interface's
 * thread, and where there are any the bulb shows on the caret's line (red where one fixes an error there); Alt+Enter or a
 * click on the bulb lists them, ↑↓ choose, Enter applies one as a single undo step named after it, Esc closes; typing or
 * moving the caret closes the list. The same for every language: its [source] says what the actions are.
 */
class IntentionsUi<A : Any>(
    private val editor: CodeEditor, private val document: CodeDocument, private val documents: CodeDocuments, private val scope: CoroutineScope,
    private val source: IntentionSource<A>,
    /** Whether another of the editor's lists or modes holds the keys (completion open, a rename under way). */
    private val busy: () -> Boolean = { false },
) {
    /**
     * The list open at [at], for the text at [revision]: its [actions], the one [chosen]; under [title] where it is the
     * list one action asks to choose from.
     */
    class Open<A : Any>(val actions: List<A>, val at: Place, val revision: Long, val chosen: Int = 0, val title: String? = null)

    var open by mutableStateOf<Open<A>?>(null)
        private set

    /** The bulb, where the caret's line has actions. */
    var bulb by mutableStateOf<CodeBulb?>(null)
        private set

    // The actions for the caret as the last analysis found them, for the text at their revision, and the caret they
    // were found for.
    private var known: Triple<Long, Place, List<A>>? = null

    /** Whether the list can open now: a writable file, one caret, nothing else under way. */
    val usable: Boolean get() = !editor.readOnly && editor.selections.size == 1 && !busy()

    /** Follows the caret and the analyses: the bulb where there are actions, the list closed once the caret moves. */
    suspend fun follow() {
        snapshotFlow { Triple(editor.primary, editor.revision, source.trigger()) to editor.selections.size }.collectLatest { (at, _) ->
            val (primary, revision, _) = at
            open?.let { now -> if (now.revision != revision || now.at != primary.caret) open = null }
            // A bulb found for other text or another place goes at once, not when the next analysis comes.
            if (known?.let { it.first != revision || it.second != primary.caret } != false) bulb = null
            if (!primary.empty || !usable) {
                bulb = null
                known = null
                return@collectLatest
            }
            // Rested on in real time, whatever clock the interface's own coroutines keep.
            if (source.pause > 0) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { kotlinx.coroutines.delay(source.pause) }
            val actions = try {
                source.at(primary.caret, analyse = false)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                null
            }
            if (editor.revision != revision || editor.primary != primary) return@collectLatest
            known = actions?.let { Triple(revision, primary.caret, it) }
            bulb = actions?.takeIf { it.isNotEmpty() }?.let { found ->
                CodeBulb(primary.caret.line, if (found.any { source.fixesError(it) }) BulbKind.QUICK_FIX else BulbKind.INTENTION)
            }
        }
    }

    /**
     * Opens the list for the caret, from the last analysis, or analysing again where the text changed since; returns
     * that analysis, done once the list is open or there was none to open; null where none was needed.
     */
    fun show(): Job? {
        if (!usable) return null
        val caret = editor.primary.caret
        val revision = editor.revision
        known?.takeIf { it.first == revision && it.second == caret && it.third.isNotEmpty() }?.let { (_, _, actions) ->
            open = Open(actions, caret, revision)
            return null
        }
        return scope.launch {
            val actions = try {
                source.at(caret, analyse = true)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                documents.tell("Could not work out the intentions here: ${failure.message}", Tone.Failed, document)
                null
            } ?: return@launch
            if (editor.revision != revision || editor.primary.caret != caret || !usable) return@launch
            if (actions.isEmpty()) editor.hint = "No intentions or fixes here" else open = Open(actions, caret, revision)
        }
    }

    fun close() {
        open = null
    }

    /**
     * Applies [action]: its edits, as one undo step named after it, the caret where it leaves it. Returns the work of
     * making them, done once they are made (or found not to apply); null where an action only lists others.
     */
    fun apply(action: A): Job? {
        val now = open ?: return null
        // An action that asks which of its own to take lists them in place of the first list.
        source.choice(action)?.let { (title, choices) ->
            open = Open(choices, now.at, now.revision, title = title)
            return null
        }
        open = null
        val text = editor.text
        val caret = editor.primary.caret
        return scope.launch {
            val change = try {
                source.change(action, text, caret)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                documents.tell("${source.text(action)} failed: ${failure.message}", Tone.Failed, document)
                null
            } ?: return@launch
            if (editor.revision != now.revision) return@launch
            editor.change(EditKind.INTENTION, change.edits, listOf(Selection(change.anchor, change.caret)), title = source.text(action))
        }
    }

    /** Alt+Enter opens the list; while open, ↑↓ choose, Enter applies, Esc closes. */
    fun key(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown) return false
        val now = open
        if (now != null) {
            when (event.key) {
                Key.DirectionDown, Key.DirectionUp -> {
                    val step = if (event.key == Key.DirectionDown) 1 else -1
                    open = Open(now.actions, now.at, now.revision, (now.chosen + step).mod(now.actions.size), now.title)
                    return true
                }
                Key.Enter, Key.NumPadEnter -> {
                    // Alt+Enter again (or held) leaves the list as it is; Enter alone applies.
                    if (!event.isAltPressed && !event.isCtrlPressed && !event.isShiftPressed && !event.isMetaPressed) apply(now.actions[now.chosen])
                    return true
                }
                Key.Escape -> {
                    close()
                    return true
                }
            }
        }
        if (event.key == Key.Enter && event.isAltPressed && !event.isCtrlPressed && !event.isShiftPressed && !event.isMetaPressed && usable && CodeEditor.SHOW_INTENTIONS !in editor.keymapCommands) {
            show()
            return true
        }
        return false
    }

    /** The list, under the caret's line where it opened; it closes once that line scrolls out of sight. */
    @Composable
    fun Popup(layout: CodeLayoutInfo) {
        val now = open ?: return
        val under = layout.caretRect(now.at)
        if (under.bottom < 0f || under.top > layout.visibleHeight) {
            androidx.compose.runtime.SideEffect { close() }
            return
        }
        PopupAt(layout, now.at) {
            val rows = remember(now.actions) { now.actions.map { IntentionRow(source.text(it), source.kind(it)) } }
            IntentionRows(rows, now.chosen, now.title) { apply(now.actions[it]) }
        }
    }
}

/** Kotlin's actions: the Kotlin compiler's intentions and fixes for the caret, from its last analysis ([KotlinAnalyses]). */
class KotlinIntentionSource(
    private val analyses: KotlinAnalyses,
    private val editor: CodeEditor, private val document: CodeDocument, private val documents: CodeDocuments,
    /** The document's id in its analysis ([KotlinFollow.newDocument]). */
    private val analysed: Long,
) : IntentionSource<KotlinAction> {
    override fun trigger(): Any? = KotlinFollow.analysed

    override fun text(action: KotlinAction) = action.text

    override fun kind(action: KotlinAction) = if (action.kind == KotlinActionKind.INTENTION) BulbKind.INTENTION else BulbKind.QUICK_FIX

    override fun fixesError(action: KotlinAction) = action.kind == KotlinActionKind.ERROR_FIX

    override fun choice(action: KotlinAction) = action.choice?.let { it.title to it.actions }

    override suspend fun at(caret: Place, analyse: Boolean): List<KotlinAction>? {
        val text = editor.text
        val offset = editor.buffer.offsetOf(caret)
        return if (analyse) analyses.intentions(analysed, text, offset, document.file.text, documents.sourceDirectory?.text, documents.openKotlinTexts())
        else analyses.intentions(analysed, text, offset, null, null, emptyList())
    }

    override suspend fun change(action: KotlinAction, text: String, caret: Place): IntentionChange? {
        val change = analyses.change(action.id) ?: return null
        val buffer = editor.buffer
        val after = KotlinChanges.caretAfter(text, change, buffer.offsetOf(caret))
        return IntentionChange(
            change.edits.map { CodeEditor.Replacement(buffer.placeOf(it.start), buffer.placeOf(it.end), it.text) },
            // Where the caret goes, in the text as it is after the edits.
            placeIn(KotlinChanges.apply(text, change), after),
        )
    }

    private fun placeIn(text: String, offset: Int): Place {
        val before = text.substring(0, offset.coerceIn(0, text.length))
        val line = before.count { it == '\n' }
        return Place(line, before.length - before.lastIndexOf('\n') - 1)
    }
}

/** One line of the actions' list: its [text] and its kind's bulb. */
class IntentionRow(val text: String, val kind: BulbKind)

/**
 * The actions, [chosen] marked, each with its kind's bulb; a click applies one. Under a [title], the choices one action
 * asks for, as IntelliJ lists them: the title above, the choices without bulbs.
 */
@Composable
internal fun IntentionRows(actions: List<IntentionRow>, chosen: Int, title: String? = null, onApply: (Int) -> Unit) {
    val density = LocalDensity.current
    val icons = remember(density) {
        BulbKind.entries.associateWith { kind -> svgPainter(Bundled.bytes("icons/${if (kind == BulbKind.QUICK_FIX) "quickfixBulb" else "intentionBulb"}_dark.svg")!!, density) }
    }
    val apply by rememberUpdatedState(onApply)
    val entries = remember(actions, title, icons) {
        listOfNotNull(title?.let(::MenuHeading)) + actions.mapIndexed { index, action ->
            val bulb: (@Composable () -> Unit)? = if (title != null) null else ({ Image(icons.getValue(action.kind), contentDescription = null, Modifier.size(16.dp)) })
            MenuItem(action.text, picture = bulb) { apply(index) }
        }
    }
    DittoParts { MenuChoices(entries, chosen, Modifier.widthIn(max = 560.dp), least = 260.dp) }
}
