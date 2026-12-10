package ditto.ide

import toolkit.files.path
import toolkit.files.filePath
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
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
import androidx.compose.ui.res.loadSvgPainter
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import toolkit.ui.EditorPopup
import toolkit.ui.Label
import toolkit.ui.Metrics
import toolkit.ui.Theme
import toolkit.ui.rememberHover
import ditto.ide.code.BulbKind
import ditto.ide.code.CodeBulb
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeLayoutInfo
import ditto.ide.code.CodeThemes
import ditto.ide.code.EditKind
import ditto.ide.code.Place
import ditto.ide.code.Selection
import ditto.ide.code.kotlin.KotlinColouring
import ditto.ide.code.kotlin.KotlinIntentions

/**
 * IntelliJ's light bulb and Alt+Enter for Kotlin: after each analysis, the actions for the caret are worked out off the
 * interface's thread, and where there are any the bulb shows on the caret's line (red where one fixes an error there);
 * Alt+Enter or a click on the bulb lists them, ↑↓ choose, Enter applies one as a single undo step named after it, Esc
 * closes; typing or moving the caret closes the list.
 */
class KotlinIntentionsUi(
    private val editor: CodeEditor, private val document: CodeDocument, private val documents: CodeDocuments, private val scope: CoroutineScope,
    /** Whether another of the editor's lists or modes holds the keys (completion open, a rename under way). */
    private val busy: () -> Boolean = { false },
) {
    /**
     * The list open at [at], for the text at [revision]: its [actions], the one [chosen]; under [title] where it is the
     * list one action asks to choose from.
     */
    class Open(val actions: List<KotlinIntentions.Action>, val at: Place, val revision: Long, val chosen: Int = 0, val title: String? = null)

    var open by mutableStateOf<Open?>(null)
        private set

    /** The bulb, where the caret's line has actions. */
    var bulb by mutableStateOf<CodeBulb?>(null)
        private set

    // The actions for the caret as the last analysis found them, for the text at their revision, and the caret they
    // were found for.
    private var known: Triple<Long, Place, List<KotlinIntentions.Action>>? = null

    /** Whether the list may open here: one caret, the text editable, nothing else holding the keys. */
    /** Whether the list can open now: a writable file, one caret, nothing else under way. */
    val usable: Boolean get() = !editor.readOnly && editor.selections.size == 1 && !busy()

    /** Follows the caret and the analyses: the bulb where there are actions, the list closed once the caret moves. */
    suspend fun follow() {
        snapshotFlow { Triple(editor.primary, editor.revision, KotlinColouring.analysed) to editor.selections.size }.collectLatest { (at, _) ->
            val (primary, revision, _) = at
            open?.let { now -> if (now.revision != revision || now.at != primary.caret) open = null }
            // A bulb found for other text or another place goes at once, not when the next analysis comes.
            if (known?.let { it.first != revision || it.second != primary.caret } != false) bulb = null
            if (!primary.empty || !usable) {
                bulb = null
                known = null
                return@collectLatest
            }
            val text = editor.text
            val actions = try {
                KotlinColouring.intentions(editor, text, editor.buffer.offsetOf(primary.caret))
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                null
            }
            if (editor.revision != revision || editor.primary != primary) return@collectLatest
            known = actions?.let { Triple(revision, primary.caret, it) }
            bulb = actions?.takeIf { it.isNotEmpty() }?.let { found ->
                CodeBulb(primary.caret.line, if (found.any { it.kind == KotlinIntentions.Kind.ERROR_FIX }) BulbKind.QUICK_FIX else BulbKind.INTENTION)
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
        val text = editor.text
        return scope.launch {
            val actions = try {
                KotlinColouring.intentions(editor, text, editor.buffer.offsetOf(caret), document.file.path, documents.kotlinSources, documents.openKotlin())
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                documents.log.warning("Could not work out the intentions here: ${failure.message}")
                null
            } ?: return@launch
            if (editor.revision != revision || editor.primary.caret != caret || !usable) return@launch
            if (actions.isEmpty()) documents.log.info("No intentions or fixes here") else open = Open(actions, caret, revision)
        }
    }

    fun close() {
        open = null
    }

    /**
     * Applies [action]: its edits, as one undo step named after it, the caret where it leaves it. Returns the work of
     * making them, done once they are made (or found not to apply); null where an action only lists others.
     */
    fun apply(action: KotlinIntentions.Action): Job? {
        val now = open ?: return null
        // An action that asks which of its own to take lists them in place of the first list.
        action.choose?.let { choice ->
            open = Open(choice.actions, now.at, now.revision, title = choice.title)
            return null
        }
        open = null
        val text = editor.text
        val caret = editor.buffer.offsetOf(editor.primary.caret)
        return scope.launch {
            val change = try {
                KotlinColouring.change(action)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                documents.log.warning("${action.text} failed: ${failure.message}")
                null
            } ?: return@launch
            if (editor.revision != now.revision) return@launch
            val after = KotlinIntentions.caretAfter(text, change, caret)
            val buffer = editor.buffer
            editor.change(
                EditKind.INTENTION,
                change.edits.map { CodeEditor.Replacement(buffer.placeOf(it.start), buffer.placeOf(it.end), it.text) },
                // Where the caret goes, in the text as it is after the edits.
                listOf(Selection(placeIn(KotlinIntentions.apply(text, change), after))),
                title = action.text,
            )
        }
    }

    private fun placeIn(text: String, offset: Int): Place {
        val before = text.substring(0, offset.coerceIn(0, text.length))
        val line = before.count { it == '\n' }
        return Place(line, before.length - before.lastIndexOf('\n') - 1)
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
        EditorPopup(offset = IntOffset(under.left.toInt(), (under.bottom + 2).toInt())) {
            IntentionList(now.actions, now.chosen, now.title) { apply(now.actions[it]) }
        }
    }
}

/**
 * The actions, [chosen] marked, each with its kind's bulb; a click applies one. Under a [title], the choices one action
 * asks for, as IntelliJ lists them: the title above, the choices without bulbs.
 */
@Composable
internal fun IntentionList(actions: List<KotlinIntentions.Action>, chosen: Int, title: String? = null, onApply: (Int) -> Unit) {
    val colors = Theme.colors
    val dark = colors.panelRaised.luminance() < 0.5f
    val density = LocalDensity.current
    val icons = remember(dark, density) {
        BulbKind.entries.associateWith { kind ->
            val name = (if (kind == BulbKind.QUICK_FIX) "quickfixBulb" else "intentionBulb") + if (dark) "_dark" else ""
            KotlinIntentionsUi::class.java.getResourceAsStream("/ditto/ide/icons/$name.svg")!!.use { loadSvgPainter(it, density) }
        }
    }
    Column(
        Modifier.widthIn(min = 260.dp, max = 560.dp).clip(RoundedCornerShape(Metrics.radius)).background(colors.panelRaised)
            .border(1.dp, colors.borderStrong, RoundedCornerShape(Metrics.radius)).padding(vertical = 3.dp),
    ) {
        if (title != null) {
            Label(title, Modifier.padding(horizontal = 8.dp, vertical = 3.dp), style = Theme.type.small, color = colors.textMuted, maxLines = 1)
        }
        for ((index, action) in actions.withIndex()) {
            val hover = rememberHover()
            Row(
                Modifier.fillMaxWidth().height(24.dp)
                    .background(if (index == chosen) colors.selection else if (hover.hovered) colors.hover else Color.Transparent)
                    .hoverable(hover.source)
                    .clickable(hover.source, indication = null) { onApply(index) }
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (title == null) {
                    val kind = if (action.kind == KotlinIntentions.Kind.INTENTION) BulbKind.INTENTION else BulbKind.QUICK_FIX
                    Image(icons.getValue(kind), contentDescription = null, Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                }
                Label(action.text, style = Theme.type.body, color = colors.text, maxLines = 1)
            }
        }
    }
}
