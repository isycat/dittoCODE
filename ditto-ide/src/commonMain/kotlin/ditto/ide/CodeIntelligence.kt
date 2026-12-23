package ditto.ide

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import ditto.ide.code.Anchored
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeFont
import ditto.ide.code.CodeLayoutInfo
import ditto.ide.code.CodeMark
import ditto.ide.code.CodeTheme
import ditto.ide.code.CodeView
import ditto.ide.code.EditKind
import ditto.ide.code.Place
import ditto.ide.code.Selection
import ditto.ide.code.anchoredMarks
import ditto.ide.code.completionMatches
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import toolkit.text.loc
import toolkit.ui.Label
import toolkit.ui.Metrics
import toolkit.ui.Theme
import toolkit.ui.rememberHover
import kotlin.math.max
import kotlin.math.min

/** Kind of completion symbol shown in [CodeOffer]. */
enum class CodeSymbolKind {
    CLASS,
    INTERFACE,
    OBJECT,
    ENUM,
    TYPE_ALIAS,
    FUNCTION,
    PROPERTY,
    LOCAL,
    PARAMETER,
    KEYWORD,
}

/** One code completion suggestion produced by a [CodeIntelligence] provider. */
data class CodeOffer(
    val text: String,
    val kind: CodeSymbolKind,
    val detail: String = "",
    val insert: String = text,
    val caretAt: Int = insert.length,
)

/**
 * Lightweight, multiplatform language intelligence (diagnostics, code completion, and hover documentation) that runs
 * directly in-process on every target (JVM, Native, and Wasm).
 */
interface CodeIntelligence {
    /** Syntax and semantic diagnostics for [text]. */
    fun diagnose(text: String): List<CodeMark> = emptyList()

    /** Completion offers for the prefix `[wordStart, offset)` in [text]. */
    fun complete(text: String, wordStart: Int, offset: Int): List<CodeOffer> = emptyList()

    /** Quick documentation / signature for the symbol at [offset] in [text]; null for none. */
    fun documentation(text: String, offset: Int): String? = null
}

/** Providers that await a compiler without blocking completion or the UI. */
interface AsyncDiagnostics {
    /** Read in snapshotFlow when diagnostics also depend on other open buffers. */
    fun dependencies(): Any? = null
    suspend fun diagnostics(text: String): List<CodeMark>
}

/**
 * Providers whose offers and documentation come from a compiler that runs beside the editor. Until it [answers],
 * [CodeIntelligence]'s own are shown.
 */
interface AsyncAssistance {
    /** Whether it has started: what it says then stands alone. */
    val answers: Boolean
    suspend fun offers(text: String, wordStart: Int, offset: Int): List<CodeOffer>
    suspend fun describe(text: String, offset: Int): String?
}

/** What [ask] gives, or null where the compiler fails. */
private suspend fun <T> asked(ask: suspend () -> T): T? = try {
    ask()
} catch (cancelled: kotlinx.coroutines.CancellationException) {
    throw cancelled
} catch (failure: Exception) {
    println("Kotlin assistance unavailable: ${failure.message?.lineSequence()?.firstOrNull()}")
    null
}

private suspend fun CodeIntelligence.describeAt(text: String, offset: Int): String? {
    val compiler = this as? AsyncAssistance
    if (compiler != null && compiler.answers) return asked { compiler.describe(text, offset) }
    return runCatching { documentation(text, offset) }.getOrNull()
}

private suspend fun CodeIntelligence.checkText(text: String): List<CodeMark> = try {
    if (this is AsyncDiagnostics) diagnostics(text) else diagnose(text)
} catch (cancelled: kotlinx.coroutines.CancellationException) {
    throw cancelled
} catch (failure: Exception) {
    // Keep compiler failures distinct from source errors.
    if (this is AsyncDiagnostics) println("Kotlin diagnostics unavailable: ${failure.message?.lineSequence()?.firstOrNull()}")
    emptyList()
}

/**
 * Completion controller backed by [CodeIntelligence] for standalone embedded editors and lightweight language modules.
 * Opens after a dot or two identifier characters (or Ctrl+Space), supports keyboard navigation and touch tap-to-accept,
 * and clamps its popup cleanly within narrow or mobile viewports.
 */
class CodeAssistantCompletion(
    private val editor: CodeEditor,
    private val intelligence: CodeIntelligence,
) {
    class Open(
        val offers: List<CodeOffer>,
        val starts: Place,
        val revision: Long,
        val caret: Place,
        val chosen: Int = 0,
        val asked: Boolean = false,
    )

    var open by mutableStateOf<Open?>(null)
        private set

    /** A word whose offers the compiler is asked for ([follow]); shown if the text and caret are still these. */
    private class Asked(val text: String, val start: Int, val offset: Int, val revision: Long, val caret: Place, val asked: Boolean)

    private val compiler = intelligence as? AsyncAssistance
    private var waiting: Asked? = null
    private val questions = Channel<Asked>(Channel.CONFLATED)

    fun offer(asked: Boolean) {
        val primary = editor.primary
        if (!primary.empty || editor.selections.size > 1) {
            close()
            return
        }
        val text = editor.text
        val offset = editor.buffer.offsetOf(primary.caret)
        var start = offset
        while (start > 0 && (text[start - 1].isLetterOrDigit() || text[start - 1] == '_')) start--
        val afterDot = start > 0 && text[start - 1] == '.' && !(start > 1 && text[start - 2] == '.')
        val afterRange = start > 1 && text[start - 1] == '.' && text[start - 2] == '.'
        if (afterRange && offset == start) {
            close()
            return
        }
        if (!asked && !afterDot && offset - start < 2) {
            close()
            return
        }
        val question = if (compiler != null) Asked(text, start, offset, editor.revision, primary.caret, asked) else null
        waiting = question
        val starts = editor.buffer.placeOf(start)
        val offers = if (compiler?.answers == true) {
            // Those shown of this word stay, narrowed by what is typed since, until the compiler's next.
            val prefix = text.substring(start, offset)
            open?.takeIf { it.starts == starts }?.offers?.filter { completionMatches(it.text, prefix) }.orEmpty()
        } else {
            runCatching { intelligence.complete(text, start, offset) }.getOrDefault(emptyList())
        }
        show(offers, starts, primary.caret, asked)
        // Last, as the answer can come before this returns, and stands for what is shown and waited for by then.
        if (question != null) questions.trySend(question)
    }

    private suspend fun answer(question: Asked) {
        val offers = asked { checkNotNull(compiler).offers(question.text, question.start, question.offset) } ?: return
        val primary = editor.primary
        if (editor.revision != question.revision || !primary.empty || primary.caret != question.caret || editor.selections.size > 1) return
        // Closed since (Escape, the keyboard gone elsewhere): it stays closed.
        if (waiting !== question) return
        show(offers, editor.buffer.placeOf(question.start), question.caret, question.asked)
    }

    private fun show(offers: List<CodeOffer>, starts: Place, caret: Place, asked: Boolean) {
        if (offers.isEmpty()) {
            open = null
            return
        }
        val chosen = open?.let { old -> offers.indexOfFirst { it.text == old.offers.getOrNull(old.chosen)?.text } }
            ?.takeIf { it >= 0 } ?: 0
        open = Open(offers, starts, editor.revision, caret, chosen, asked)
    }

    fun close() {
        waiting = null
        open = null
    }

    fun accept(offer: CodeOffer, wholeWord: Boolean = false) {
        val now = open ?: return
        val caret = editor.primary.caret
        val from = minOf(now.starts, caret)
        val line = editor.buffer.line(caret.line)
        var to = caret.column
        if (wholeWord) while (to < line.length && (line[to].isLetterOrDigit() || line[to] == '_')) to++
        val next = line.getOrNull(to)
        val bare = next == '(' || line.trimStart().startsWith("import ") || line.substring(0, from.column).trimEnd().endsWith("::")
        val (insert, caretAt) = if (bare) offer.text to offer.text.length else offer.insert to offer.caretAt
        editor.change(
            EditKind.COMPLETE,
            listOf(CodeEditor.Replacement(from, Place(caret.line, to), insert)),
            listOf(Selection(Place(from.line, from.column + caretAt))),
        )
        close()
    }

    suspend fun follow() = coroutineScope {
        if (compiler != null) launch { questions.receiveAsFlow().collectLatest(::answer) }
        snapshotFlow { editor.revision to editor.primary }.collect { (revision, primary) ->
            val now = open ?: return@collect
            if (now.revision == revision && now.caret == primary.caret && primary.empty) return@collect
            val caret = primary.caret
            if (primary.empty && editor.selections.size == 1 && caret.line == now.starts.line && caret.column >= now.starts.column && revision != now.revision) {
                val shrankToStart = caret.column == now.starts.column && now.caret.column > now.starts.column
                if (shrankToStart) offer(asked = false) else offer(asked = now.asked)
            } else {
                close()
            }
        }
    }

    fun typed(text: String) {
        val c = text.singleOrNull()
        when {
            open != null -> if (c == null || !(c.isLetterOrDigit() || c == '_' || c == '.')) close()
            c != null && (c.isLetterOrDigit() || c == '_' || c == '.') -> offer(asked = false)
        }
    }

    fun key(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown) return false
        val control = (event.isCtrlPressed && !event.isAltPressed) || event.isMetaPressed
        val now = open
        if (now != null) {
            val nextChosen = when (event.key) {
                Key.DirectionDown -> (now.chosen + 1) % now.offers.size
                Key.DirectionUp -> (now.chosen - 1 + now.offers.size) % now.offers.size
                Key.PageDown -> (now.chosen + COMPLETION_ROWS).coerceIn(0, now.offers.lastIndex)
                Key.PageUp -> (now.chosen - COMPLETION_ROWS).coerceIn(0, now.offers.lastIndex)
                else -> -1
            }
            if (nextChosen >= 0) {
                open = Open(now.offers, now.starts, now.revision, now.caret, nextChosen, now.asked)
                return true
            }
            when (event.key) {
                Key.Enter, Key.NumPadEnter -> {
                    accept(now.offers[now.chosen])
                    return true
                }
                Key.Tab -> {
                    accept(now.offers[now.chosen], wholeWord = true)
                    return true
                }
                Key.Escape -> {
                    close()
                    return true
                }
                Key.DirectionLeft, Key.DirectionRight, Key.MoveHome, Key.MoveEnd -> close()
            }
        }
        if (control && event.key == Key.Spacebar && CodeEditor.COMPLETE !in editor.keymapCommands) {
            offer(asked = true)
            return true
        }
        return false
    }

    /** Renders the completion popup inside the view's overlay, clamped and flipped for desktop and mobile viewports. */
    @Composable
    fun Popup(layout: CodeLayoutInfo) {
        val now = open ?: return
        val under = layout.caretRect(now.starts)
        val colors = Theme.colors
        val compact = layout.visibleHeight < 360f
        val maxRows = if (compact) 5 else COMPLETION_ROWS
        val rowHeight = if (compact) 32.dp else 24.dp
        val first = (now.chosen - maxRows + 1).coerceAtLeast(0)
        val items = now.offers

        Layout(
            content = {
                Column(
                    Modifier
                        .clip(RoundedCornerShape(Metrics.radius))
                        .background(colors.panelRaised)
                        .border(1.dp, colors.borderStrong, RoundedCornerShape(Metrics.radius))
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    if (event.type == PointerEventType.Press || event.type == PointerEventType.Release) {
                                        event.changes.forEach { it.consume() }
                                    }
                                }
                            }
                        }
                        .padding(vertical = 3.dp),
                ) {
                    for ((index, offer) in items.withIndex().drop(first).take(maxRows)) {
                        val (letter, tint) = symbolMark(offer.kind)
                        val hover = rememberHover()
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .height(rowHeight)
                                .background(if (index == now.chosen) colors.selection else if (hover.hovered) colors.hover else Color.Transparent)
                                .hoverable(hover.source)
                                .pointerInput(index, offer) {
                                    awaitPointerEventScope {
                                        var downAt: Offset? = null
                                        while (true) {
                                            val event = awaitPointerEvent()
                                            val change = event.changes.firstOrNull() ?: continue
                                            when (event.type) {
                                                PointerEventType.Press -> {
                                                    downAt = change.position
                                                    open?.let { cur ->
                                                        if (index in cur.offers.indices && cur.chosen != index) {
                                                            open = Open(cur.offers, cur.starts, cur.revision, cur.caret, index, cur.asked)
                                                        }
                                                    }
                                                    change.consume()
                                                }
                                                PointerEventType.Release -> {
                                                    val start = downAt
                                                    downAt = null
                                                    change.consume()
                                                    if (start != null && (change.position - start).getDistance() < 24f * density) {
                                                        accept(offer)
                                                    }
                                                }
                                                PointerEventType.Exit -> if (!change.pressed) downAt = null
                                            }
                                        }
                                    }
                                }
                                .padding(horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                Modifier.size(16.dp).clip(RoundedCornerShape(3.dp)).background(tint.copy(alpha = 0.18f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Label(letter, style = Theme.type.small, color = tint)
                            }
                            Spacer(Modifier.width(8.dp))
                            Label(offer.text, style = Theme.type.mono, color = colors.text, maxLines = 1)
                            if (offer.detail.isNotEmpty()) {
                                Spacer(Modifier.width(10.dp))
                                Label(offer.detail, Modifier.weight(1f), style = Theme.type.small, color = colors.textMuted, maxLines = 1)
                            }
                        }
                    }
                    if (items.size > maxRows) {
                        Label(
                            "{at} of {count}".loc("at" to now.chosen + 1, "count" to items.size),
                            Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            style = Theme.type.small,
                            color = colors.textMuted,
                        )
                    }
                }
            },
        ) { measurables, constraints ->
            val margin = 8.dp.roundToPx()
            val desiredWidth = min(420.dp.roundToPx(), max(160.dp.roundToPx(), constraints.maxWidth - margin * 2))
            val placeable = measurables.single().measure(
                Constraints(minWidth = min(220.dp.roundToPx(), desiredWidth), maxWidth = desiredWidth, maxHeight = max(0, constraints.maxHeight - margin * 2)),
            )
            val w = placeable.width
            val h = placeable.height
            val x = under.left.toInt().coerceIn(margin, max(margin, constraints.maxWidth - w - margin))
            val belowY = under.bottom.toInt() + 2
            val aboveY = under.top.toInt() - h - 2
            val y = when {
                belowY + h <= constraints.maxHeight - margin -> belowY
                aboveY >= margin -> aboveY
                else -> (constraints.maxHeight - h - margin).coerceAtLeast(margin)
            }
            layout(constraints.maxWidth, constraints.maxHeight) {
                placeable.place(x, y)
            }
        }
    }

    companion object {
        fun symbolMark(kind: CodeSymbolKind): Pair<String, Color> = when (kind) {
            CodeSymbolKind.CLASS -> "C" to Color(0xFF6FD0C5)
            CodeSymbolKind.INTERFACE -> "I" to Color(0xFF6FD0C5)
            CodeSymbolKind.OBJECT -> "O" to Color(0xFF6FD0C5)
            CodeSymbolKind.ENUM -> "E" to Color(0xFF6FD0C5)
            CodeSymbolKind.TYPE_ALIAS -> "T" to Color(0xFF6FD0C5)
            CodeSymbolKind.FUNCTION -> "f" to Color(0xFFC59BFF)
            CodeSymbolKind.PROPERTY -> "p" to Color(0xFFE8C46A)
            CodeSymbolKind.LOCAL -> "v" to Color(0xFF8AB4FF)
            CodeSymbolKind.PARAMETER -> "v" to Color(0xFF8AB4FF)
            CodeSymbolKind.KEYWORD -> "k" to Color(0xFFA3A7B3)
        }
    }
}

/**
 * Full-featured embeddable dittoCODE editor widget combining [CodeView] with live diagnostics, completion popup,
 * hover documentation, and mobile touch/IME editing out of the box.
 */
@Composable
fun EmbeddedCodeView(
    editor: CodeEditor,
    theme: CodeTheme,
    modifier: Modifier = Modifier,
    font: CodeFont? = null,
    intelligence: CodeIntelligence? = null,
    focusRequester: FocusRequester = remember { FocusRequester() },
    takeKeys: Int = 0,
    onKey: (KeyEvent) -> Boolean = { false },
    onBlur: () -> Unit = {},
    onGoTo: ((Place) -> Unit)? = null,
    onContextMenu: ((Place, IntOffset) -> Unit)? = null,
    overlay: @Composable (CodeLayoutInfo) -> Unit = {},
) {
    val completion = remember(editor, intelligence) {
        intelligence?.let { CodeAssistantCompletion(editor, it) }
    }
    var marks by remember(editor, intelligence) { mutableStateOf(Anchored.none<CodeMark>()) }

    if (completion != null) {
        LaunchedEffect(completion) { completion.follow() }
    }
    if (intelligence != null) {
        LaunchedEffect(editor, intelligence) {
            var first = true
            snapshotFlow { editor.revision }.collectLatest { revision ->
                if (!first) delay(DIAGNOSTIC_DEBOUNCE_MILLIS)
                first = false
                val text = editor.text
                val diagnosed = intelligence.checkText(text)
                if (editor.revision == revision) {
                    marks = anchoredMarks(diagnosed)
                }
            }
        }
    }

    CodeView(
        editor = editor,
        theme = theme,
        modifier = modifier,
        font = font,
        marks = marks,
        focusRequester = focusRequester,
        takeKeys = takeKeys,
        onBlur = {
            completion?.close()
            onBlur()
        },
        onKey = { event ->
            (completion?.key(event) == true) || onKey(event)
        },
        onTyped = { typed ->
            completion?.typed(typed)
        },
        onGoTo = onGoTo,
        documentation = intelligence?.let { intel ->
            { place -> intel.describeAt(editor.text, editor.buffer.offsetOf(place)) }
        },
        onContextMenu = onContextMenu,
        overlay = { layout ->
            completion?.Popup(layout)
            overlay(layout)
        },
    )
}

/** Adapts a lightweight [CodeIntelligence] into a [DocumentAnalysis] for [CodeDocument] panels (e.g. on Wasm). */
class CodeIntelligenceAnalysis(
    private val intelligence: CodeIntelligence,
    private val editor: CodeEditor,
    private val marks: DocumentMarks,
) : DocumentAnalysis {
    private val completion = CodeAssistantCompletion(editor, intelligence)

    @Composable
    override fun Run() {
        LaunchedEffect(completion) { completion.follow() }
        LaunchedEffect(editor, intelligence) {
            var first = true
            val compiler = intelligence as? AsyncDiagnostics
            snapshotFlow { editor.revision to compiler?.dependencies() }.collectLatest { (revision, dependencies) ->
                if (!first) delay(DIAGNOSTIC_DEBOUNCE_MILLIS)
                first = false
                val text = editor.text
                val diagnosed = intelligence.checkText(text)
                if (editor.revision == revision && dependencies == compiler?.dependencies()) {
                    marks.problems = anchoredMarks(diagnosed)
                }
            }
        }
    }

    override fun key(event: KeyEvent): Boolean = completion.key(event)

    override fun typed(text: String) = completion.typed(text)

    override fun closeCompletion() = completion.close()

    @Composable
    override fun Popups(layout: CodeLayoutInfo) {
        completion.Popup(layout)
    }

    @Composable
    override fun Status() = Unit

    override val complete: () -> Unit = { completion.offer(asked = true) }

    override val offered: List<String>? get() = completion.open?.offers?.map { it.text }

    override val documentation: suspend (Place) -> String? = { place ->
        intelligence.describeAt(editor.text, editor.buffer.offsetOf(place))
    }

    override fun onBlur() = completion.close()
}

private const val DIAGNOSTIC_DEBOUNCE_MILLIS = 200L
