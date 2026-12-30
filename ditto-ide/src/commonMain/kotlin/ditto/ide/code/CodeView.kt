package ditto.ide.code

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.atomicfu.locks.synchronized
import kotlinx.atomicfu.locks.SynchronizedObject
import ditto.ide.Bundled
import ditto.ide.Inspection
import toolkit.ui.wheelLines
import toolkit.ui.wheelNotches
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isAltPressed as pointerAlt
import androidx.compose.ui.input.pointer.isCtrlPressed as pointerCtrl
import androidx.compose.ui.input.pointer.isMetaPressed as pointerMeta
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed as pointerShift
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import toolkit.ui.middleButtonAutoScroll
import toolkit.ui.windowPlace
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.editableText
import androidx.compose.ui.semantics.insertTextAtCursor
import androidx.compose.ui.semantics.requestFocus
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setSelection
import androidx.compose.ui.semantics.setText
import androidx.compose.ui.semantics.textSelectionRange
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.jetbrains.skia.Paint
import org.jetbrains.skia.PaintMode
import org.jetbrains.skia.PathEffect
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** The light bulb on line [line]: of an intention, or of a fix for a problem there. */
data class CodeBulb(val line: Int, val kind: BulbKind)

enum class BulbKind { INTENTION, QUICK_FIX }

/** IntelliJ's light bulbs (its new UI's icons, Apache 2.0), drawn from their SVGs: light and dark kinds. */
internal object BulbIcons : SynchronizedObject() {
    private val doms = HashMap<String, org.jetbrains.skia.svg.SVGDOM>()

    // Views and off-screen scenes may draw on different threads; the documents are shared and sized per draw.
    fun draw(canvas: org.jetbrains.skia.Canvas, kind: BulbKind, dark: Boolean, left: Float, top: Float, size: Float) = synchronized(this) {
        val name = (if (kind == BulbKind.QUICK_FIX) "quickfixBulb" else "intentionBulb") + if (dark) "_dark" else ""
        val dom = doms.getOrPut(name) {
            val bytes = Bundled.bytes("icons/$name.svg")!!
            org.jetbrains.skia.svg.SVGDOM(org.jetbrains.skia.Data.makeFromBytes(bytes))
        }
        canvas.save()
        canvas.translate(left, top)
        dom.setContainerSize(size, size)
        dom.root?.let { root ->
            root.width = org.jetbrains.skia.svg.SVGLength(size)
            root.height = org.jetbrains.skia.svg.SVGLength(size)
        }
        dom.render(canvas)
        canvas.restore()
    }
}

/**
 * A tick on the scrollbar at line [line], in the stripe colour the theme gives [key] (none where it gives none); a
 * click on it puts the caret at [column] of the line.
 */
data class CodeStripe(val line: Int, val key: HighlightKey, val column: Int = 0)

/**
 * What a compiler says of a range: an error or a warning, and its [message]. [underlined]: whether the view underlines
 * it. [key]: what the highlighter paints it with, where the language's colours mark it: where the theme styles that key
 * and the editor is coloured by keys, the highlighter's line is the underline and the view draws none (Kotlin's
 * diagnostics under a JetBrains scheme).
 */
/** A hint drawn before the text at [place]: [text], dimmed, in no column of its own. */
data class CodeHint(val place: Place, val text: String)

/**
 * What a language says of a declaration on a row of its own above it, as IntelliJ's code vision ("3 usages"): [text],
 * dimmed, from [place], where the declaration begins; a click on it is told with [target], the declaration's name.
 */
data class CodeVision(val place: Place, val text: String, val target: Place)

/** [marks] as the view takes them, moving with the text as it is edited. */
fun anchoredMarks(marks: List<CodeMark>): Anchored<CodeMark> = Anchored.of(marks, { it.start }, { it.end }) { mark, start, end -> mark.copy(start = start, end = end) }

/** [hints] as the view takes them, moving with the text as it is edited. */
fun anchoredHints(hints: List<CodeHint>): Anchored<CodeHint> = Anchored.of(hints, { it.place }, { it.place }) { hint, place, _ -> hint.copy(place = place) }

/** [visions] as the view takes them, moving with the text as it is edited, each from its place to its target. */
fun anchoredVisions(visions: List<CodeVision>): Anchored<CodeVision> =
    Anchored.of(visions, { it.place }, { it.target }) { vision, place, target -> vision.copy(place = place, target = target) }

data class CodeMark(val start: Place, val end: Place, val error: Boolean, val message: String? = null, val underlined: Boolean = true, val key: HighlightKey? = null, val spelling: Boolean = false)

/** Where things are drawn in a code view, for what lies over it, as completion beneath the word it completes. */
interface CodeLayoutInfo {
    /** Where the caret at [place] is drawn, in the view's own pixels. */
    fun caretRect(place: Place): Rect

    /** The place a point in the view's own pixels lies at. */
    fun placeAt(point: Offset): Place

    /** How tall the view is, in its own pixels. */
    val visibleHeight: Float get() = Float.MAX_VALUE
}

/**
 * A code editor's view: line numbers with marks, then the code, coloured by its highlighter in [theme]'s styles, its
 * selections, carets, matched brackets and indent guides, and the [marks] a compiler made, each underlined and said at
 * its line's end. Only the lines in sight are laid out and drawn, each shaped once while it stands, so a huge file
 * scrolls and types as a small one does. Its keys are a code editor's ([CodeKeys]); [onKey] hears each key first, as
 * completion does while it is open, [onTyped] each text typed, and [onGoTo] a Ctrl+click. Where [inspect] is
 * given, the pointer resting on a name with no problem there shows what it says of the name, as [inspecting] shows it by key. Where [linkable] is, Ctrl held over a name it says a Ctrl+click goes from shows it as a
 * link, with the hand pointer, as IntelliJ and VS Code do.
 */
@Composable
fun CodeView(
    editor: CodeEditor,
    theme: CodeTheme,
    modifier: Modifier = Modifier,
    font: CodeFont? = null,
    /** Empty room over the first line, which scrolls away with the text: what floats over the view's top leaves it clear. */
    topRoom: Dp = 0.dp,
    /** The size of what floats at the view's bottom right, its margins with it; null for nothing. The text scrolls on where the caret would be under it. */
    corner: () -> Size? = { null },
    marks: Anchored<CodeMark> = Anchored.none(),
    /** Hints drawn in the code, each before the text at its place (a parameter's name before its argument). */
    hints: Anchored<CodeHint> = Anchored.none(),
    /** What is said of declarations on rows above them, each line's in order across it. */
    visions: Anchored<CodeVision> = Anchored.none(),
    /** Told of a click on a vision. */
    onVision: (CodeVision) -> Unit = {},
    stripes: List<CodeStripe> = emptyList(),
    bulb: CodeBulb? = null,
    onBulb: () -> Unit = {},
    /** Told when the view loses the keyboard, so what floats over it can close. */
    onBlur: () -> Unit = {},
    focusRequester: FocusRequester = remember { FocusRequester() },
    /**
     * Each time it changes to above 0, the view takes the keyboard, asked where its focus node is made, so it is there
     * by then: a tab brought forward asks with its count of times shown.
     */
    takeKeys: Int = 0,
    onKey: (KeyEvent) -> Boolean = { false },
    onTyped: (String) -> Unit = {},
    onGoTo: ((Place) -> Unit)? = null,
    /** What is at a place or selected ([ditto.ide.DocumentAnalysis.inspect]); null where nothing says. */
    inspect: (suspend (Selection, Boolean) -> Inspection?)? = null,
    inspecting: ditto.ide.InspectState? = null,
    /** Whether a Ctrl+click on the name starting at a place goes somewhere ([onGoTo]); null where none is known. */
    linkable: (suspend (Place) -> Boolean)? = null,
    /**
     * Where a link is that is not a name, from its start to its end, by a place in it: a Markdown link, `[text](address)`
     * whole. Ctrl held over one shows it as a link, as over a name [linkable] says goes somewhere; null for none.
     */
    linkAt: ((Place) -> Pair<Place, Place>?)? = null,
    /**
     * Told of a right click on the code, the place under it and the point in the window, for a menu to open there: none
     * opens by itself. The editor's own menu is [ditto.ide.EditorMenuState.request], drawn by [ditto.ide.EditorMenu].
     */
    onContextMenu: ((Place, androidx.compose.ui.unit.IntOffset) -> Unit)? = null,
    overlay: @Composable (CodeLayoutInfo) -> Unit = {},
) {
    val density = LocalDensity.current.density
    // A font given to the view is drawn as given; else the theme's, in the family chosen in Preferences where one is.
    val wanted = font ?: CodeThemes.withChosenFamily(theme.font ?: DEFAULT_FONT)
    val faces = remember(wanted, density) {
        val pixels = if (wanted.lineHeightPixels) wanted.lineSpacing * density else null
        CodeFaces(wanted.families, wanted.size * density, wanted.ligatures, if (wanted.lineHeightPixels) 1f else wanted.lineSpacing, pixels)
    }
    val layouts = remember { LineLayouts() }
    DisposableEffect(faces) { onDispose { layouts.clear(); faces.close() } }
    DisposableEffect(theme) { onDispose { layouts.clear() } }
    val state = remember(editor) { CodeViewState(editor) }
    val imeBridge = remember(editor) { CodeImeBridge(editor, onTyped) }
    imeBridge.onTyped = onTyped
    state.imeBridge = imeBridge
    // Commands run from the keymap scroll and page this view that had the keyboard last.
    DisposableEffect(editor, state) {
        onDispose {
            if (editor.keyboardIn === state) editor.keyboardIn = null
            state.closeRows()
        }
    }
    editor.colourFor(theme)
    state.faces = faces
    state.theme = theme
    state.layouts = layouts
    state.marks = marks
    state.hints = hints
    // Rows coming or going above the text keep the line at the view's top where it is.
    if (state.visions !== visions) state.keepingTopLine { state.visions = visions }
    state.onVision = onVision
    state.stripes = stripes
    state.bulb = bulb
    state.inspect = inspect
    state.inspecting = inspecting
    state.linkable = linkable.takeIf { onGoTo != null }
    state.linkAt = linkAt.takeIf { onGoTo != null }
    // The name Ctrl is held over shows as a link once the language says a click on it goes somewhere.
    val linkWord = state.linkWord
    LaunchedEffect(linkWord) {
        val ask = state.linkable
        if (linkWord == null || ask == null) return@LaunchedEffect state.showLink(null)
        if (runCatching { ask(linkWord) }.getOrDefault(false) && state.linkWord == linkWord) state.showLink(linkWord)
    }
    state.onBulb = onBulb
    state.onContextMenu = onContextMenu
    state.density = density
    state.topRoom = topRoom.value * density
    state.corner = corner

    var focused by remember { mutableStateOf(false) }
    var viewOriginInRoot by remember { mutableStateOf(Offset.Zero) }
    var blink by remember { mutableIntStateOf(0) }
    // Typing hides touch handles and action menu so the editor stays unobstructed.
    LaunchedEffect(editor) {
        var first = true
        snapshotFlow { editor.revision }.collect {
            if (first) {
                first = false
            } else {
                state.showTouchMenu = false
                if (state.activeHandle == null && state.loupePoint == null) {
                    state.showSelectionHandles = false
                }
            }
        }
    }
    // The caret blinks while the view has the keyboard, shown again at once by anything done. What is watched is read
    // inside the effect, so typing never composes the view anew: a key costs only the frame that draws it.
    LaunchedEffect(editor, focused) {
        if (!focused) return@LaunchedEffect
        snapshotFlow { editor.revision to editor.selections }.collectLatest {
            blink = 0
            while (isActive) {
                delay(530)
                blink++
            }
        }
    }
    // Brings the primary caret into sight as typing or a jump asks.
    LaunchedEffect(editor) { snapshotFlow { editor.reveals }.collect { state.revealPrimary() } }
    // A slow grammar reads on a slice a frame, the view drawing what it has, until it has caught up with what shows.
    LaunchedEffect(editor) {
        snapshotFlow { Triple(editor.revision, editor.styleRevision, editor.scrollY) }.collectLatest {
            while (isActive && !editor.highlighter.caughtUp) {
                withFrameNanos { }
                val highlighter = editor.highlighter
                val before = highlighter.cleanLine
                val wasLong = highlighter.readingLongLine
                val done = highlighter.readOn(nanoTime() + READING_SLICE)
                val after = highlighter.cleanLine
                // Redraw only once lines in view (or a long line) were actually read: catching up across lines far
                // above the viewport after Ctrl+End must not trigger continuous full-view redraws or bust bracket cache.
                if (done || (wasLong && !highlighter.readingLongLine) || (after > before && after > state.shownFirstLine)) {
                    state.readings++
                }
            }
        }
    }

    val windowFocused = androidx.compose.ui.platform.LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(windowFocused) {
        if (!windowFocused) {
            state.clearCtrl()
            editor.clearModifiers()
            imeBridge.clearComposition()
            state.dismissTouchUi()
        }
    }

    BoxWithConstraints(modifier) {
        state.viewWidth = constraints.maxWidth.toFloat()
        state.viewHeight = constraints.maxHeight.toFloat()
        // Here, in the layout that makes the focus node, not outside it: an effect of the composition around runs
        // before this layout has made the node, and the request is lost.
        LaunchedEffect(takeKeys) { if (takeKeys > 0) focusRequester.requestFocus() }
        // The on-screen keyboard takes the view's lower part as it opens: the caret tapped there stays in sight.
        val height = state.viewHeight
        LaunchedEffect(height) { state.heightChanged(height, keepCaret = focused) }
        Box(
            Modifier.fillMaxSize()
                .onGloballyPositioned { coords -> viewOriginInRoot = coords.positionInRoot() }
                .focusRequester(focusRequester)
                .onFocusChanged {
                    if (focused && !it.isFocused) { onBlur(); inspecting?.run { interrupted(); close() } }
                    focused = it.isFocused
                    if (it.isFocused) editor.keyboardIn = state
                    else {
                        state.clearCtrl()
                        editor.clearModifiers()
                        imeBridge.clearComposition()
                        state.dismissTouchUi()
                    }
                }
                .focusable()
                .codeTextInput(
                    bridge = imeBridge,
                    focused = focused,
                    readOnly = editor.readOnly,
                    keyboardRequests = state.keyboardRequests,
                    focusedRectInRoot = {
                        if (state.viewWidth <= 0f || state.viewHeight <= 0f) null
                        else state.caretRect(editor.primary.caret).translate(viewOriginInRoot)
                    },
                    fieldRectInRoot = {
                        if (state.viewWidth <= 0f || state.viewHeight <= 0f) null
                        else Rect(viewOriginInRoot, Size(state.viewWidth, state.viewHeight))
                    },
                )
                .onKeyEvent { event -> state.ctrlKey(event); CodeKeys.handle(editor, event, state, onTyped, onGoTo, host = onKey) }
                .pointerHoverIcon(state.pointerIcon)
                .windowPlace(state.windowPlace)
                // The middle button set to autoscroll (Preferences ▸ Code, or the language's module): the press the view leaves scrolls it both ways.
                .then(if (MiddleButton.autoscrollIn(editor.language)) Modifier.middleButtonAutoScroll(editor, state::scrolls, vertical = true, horizontal = true) { state.scrollBy(it.x, it.y) } else Modifier)
                .pointerInput(editor) { state.pointer(this, focusRequester, onGoTo) }
                .drawBehind {
                    // What is drawn reads the editor's state, so a change redraws without composing anew.
                    editor.revision
                    editor.styleRevision
                    editor.selections
                    editor.scrollX
                    editor.scrollY
                    editor.folds.version
                    state.gutterHover
                    state.visions
                    state.hoveredVision
                    state.link
                    state.readings
                    state.longLinesDone
                    state.showSelectionHandles
                    state.activeHandle
                    state.loupePoint
                    imeBridge.composingRange
                    state.draw(this, caretShown = focused && blink % 2 == 0, focused = focused)
                },
        )
        // The language's fold regions, found again a moment after the text stops changing, off the interface's thread,
        // as IntelliJ updates its folding.
        val folding = editor.language.folding
        if (folding != null) LaunchedEffect(editor, folding) {
            var first = true
            snapshotFlow { editor.revision }.collectLatest { revision ->
                if (!first) delay(CodeViewState.FOLD_PAUSE_MILLIS)
                first = false
                // The lines as they stand, read where they lie (no copy), found and put in order there: the view's thread only takes them.
                val lines = editor.buffer.snapshot()
                val length = editor.buffer.length
                // A pass stops once the text changes again (collectLatest cancels it), rather than run to its end for nothing.
                val found = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    val job = coroutineContext[kotlinx.coroutines.Job]
                    try {
                        LinesText(lines, length, job).let { text -> editor.folds.found(text, folding.found(text)) }
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        warn("Could not find the fold regions of ${editor.language.displayName}: $failure")
                        null
                    }
                } ?: return@collectLatest
                if (editor.revision == revision) state.keepingTopLine { editor.folds.update(found) }
            }
        }
        // What screen readers and tests read of the text, kept apart so only it follows each key.
        CodeSemantics(editor, focusRequester, onTyped)
        // What the problem the pointer rests on says, as IntelliJ shows it.
        ProblemTipView(state, onGoTo)
        TouchActionBar(state)
        overlay(state)
    }
}

/**
 * What problems say, and where: hung by its top left corner from [x], [y] in the code, under the line pointed at, or
 * above [lineTop] where there is no room under it; [onStripe], by its top right corner left of [x], the scrollbar's
 * left edge, from [y], a tick's middle. In the view's pixels.
 */
internal data class ProblemTip(val text: String, val x: Float, val y: Float, val onStripe: Boolean, val lineTop: Float = y)

/** What of [at] shows, with its [box]'s place; [inspection] is of a name or an expression, in place of a problem's words. */
private class ShownTip(val box: ProblemTip, val inspection: Inspection? = null, val at: Place? = null)

/** The name the pointer rests on, by where its [word] starts, and where its documentation shows, as [ProblemTip]'s. */
internal class Resting(val word: Place, val x: Float, val y: Float, val lineTop: Float, val now: Boolean = false) {
    override fun equals(other: Any?) = other is Resting && other.word == word && other.now == now
    override fun hashCode() = word.hashCode() * 31 + now.hashCode()
}

/** How long the pointer rests on a problem in the code or a name before what is said of it shows: VS Code's hover delay. */
private const val TOOLTIP_DELAY_MILLIS = 300L

/**
 * What the problems the pointer is on say, drawn in the view as IntelliJ draws its editor's hints, in the window
 * itself: in the code once the pointer has rested [TOOLTIP_DELAY_MILLIS] on them, on the error stripe at once. Nothing
 * opens to show them, so they show the frame they are due; scrolling or typing puts them away.
 */
@Composable
private fun ProblemTipView(state: CodeViewState, onGoTo: ((Place) -> Unit)?) {
    val editor = state.editor
    LaunchedEffect(editor) {
        snapshotFlow { Triple(editor.scrollX, editor.scrollY, editor.revision) }.collect {
            state.putTipAway()
            editor.hint = null
        }
    }
    state.inspecting?.let { inspecting -> LaunchedEffect(inspecting) { inspecting.follow() } }
    val tip = state.problemTip
    val resting = state.resting
    val hint = editor.hint
    val inspected = state.inspecting?.shown
    var shown by remember { mutableStateOf<ShownTip?>(null) }
    LaunchedEffect(tip, resting, hint, inspected) {
        if (tip == null || !tip.onStripe) shown = null
        if (inspected != null) {
            // Asked for by the person: drawn below, whatever the pointer rests on.
            shown = null
            state.quieten()
        } else if (hint != null) {
            // An editor hint, under the primary caret at once, as IntelliJ's HintManager shows one.
            val at = state.caretRect(editor.primary.caret)
            shown = ShownTip(ProblemTip(hint, at.left, at.bottom, onStripe = false, lineTop = at.top))
        } else if (tip != null) {
            if (!tip.onStripe) delay(TOOLTIP_DELAY_MILLIS)
            shown = ShownTip(tip)
        } else if (resting != null) {
            // What a name is, after the same rest; nothing where the language says nothing of it.
            val inspect = state.inspect ?: return@LaunchedEffect
            val word = Selection(resting.word)
            // Alt and a middle click asks for it at once, as IntelliJ's quick documentation by the mouse.
            // Else it is asked for halfway through the rest, as VS Code asks, so the answer is there as the rest ends.
            val said = if (resting.now) runCatching { inspect(word, true) }.getOrNull() else coroutineScope {
                delay(TOOLTIP_DELAY_MILLIS / 2)
                val asked = async { runCatching { inspect(word, false) }.getOrNull() }
                delay(TOOLTIP_DELAY_MILLIS - TOOLTIP_DELAY_MILLIS / 2)
                asked.await()
            }
            if (said == null) return@LaunchedEffect
            shown = ShownTip(ProblemTip("", resting.x, resting.y, onStripe = false, lineTop = resting.lineTop), said, resting.word)
        }
    }
    // Under what it is of, and with it as the view scrolls; not while that is out of sight.
    val tipShown = if (inspected == null) shown else {
        val from = state.caretRect(inspected.at.start)
        val to = state.caretRect(inspected.at.end)
        ShownTip(ProblemTip("", from.left, to.bottom, onStripe = false, lineTop = from.top), inspected.inspection, inspected.at.start)
            .takeIf { to.bottom > 0f && from.top < state.viewHeight }
    }
    if (tipShown == null) {
        state.tipShownAt = null
        return
    }
    val showing = tipShown.box
    androidx.compose.ui.layout.Layout({
        val inspection = tipShown.inspection
        if (inspection == null) toolkit.ui.TipText(showing.text, wrap = true)
        else ditto.ide.InspectionContent(inspection, editor.language, onGoTo?.let { go -> { state.putTipAway(); state.inspecting?.close(); tipShown.at?.let(go) } })
    }) { measurables, constraints ->
        val d = state.density
        // What a name is stays off its line, scrolled where the larger side of that has no room for it all.
        val room = if (tipShown.inspection == null) constraints.maxHeight else max(constraints.maxHeight - showing.y, showing.lineTop).toInt().coerceIn(0, constraints.maxHeight)
        val box = measurables.single().measure(androidx.compose.ui.unit.Constraints(maxWidth = max(0, constraints.maxWidth - (6f * d).toInt()), maxHeight = room))
        val w = box.width.toFloat()
        val h = box.height.toFloat()
        val width = constraints.maxWidth.toFloat()
        val height = constraints.maxHeight.toFloat()
        val x: Float
        val y: Float
        if (showing.onStripe) {
            // 10 pixels short of the scrollbar, then 3 on and 1 + 3 down, kept inside: IntelliJ's TooltipController and
            // LineTooltipRenderer.correctLocation.
            x = min(max(0f, showing.x - 10f * d - w) + 3f * d, width - 10f * d - w).coerceAtLeast(3f * d)
            y = min(showing.y + 4f * d, height - h).coerceAtLeast(3f * d)
        } else {
            x = min(showing.x, width - w - 3f * d).coerceAtLeast(3f * d)
            y = if (showing.y + h <= height) showing.y else max(0f, showing.lineTop - h)
        }
        state.tipShownAt = Rect(x, y, x + w, y + h)
        layout(constraints.maxWidth, constraints.maxHeight) { box.place(x.toInt(), y.toInt()) }
    }
}

/**
 * Tracks the semantic text window for a [CodeEditor] with hysteresis so caret movement within a large file does not
 * copy up to [SEMANTIC_CHARS] on every arrow key or click.
 */
internal class SemanticWindow {
    private var firstLine = -1
    private var startOffset = -1

    fun lines(lineCount: Int, caretLine: Int): Pair<Int, Int> {
        if (lineCount <= SEMANTIC_LINES) {
            firstLine = 0
            return 0 to (lineCount - 1)
        }
        val maxFirst = lineCount - SEMANTIC_LINES
        val kept = firstLine
        val first = if (kept in 0..maxFirst) {
            val last = kept + SEMANTIC_LINES - 1
            val minSafe = if (kept == 0) 0 else kept + SEMANTIC_LINE_MARGIN
            val maxSafe = if (last == lineCount - 1) last else last - SEMANTIC_LINE_MARGIN
            if (caretLine in minSafe..maxSafe) kept
            else (caretLine - SEMANTIC_LINES / 2).coerceIn(0, maxFirst)
        } else {
            (caretLine - SEMANTIC_LINES / 2).coerceIn(0, maxFirst)
        }
        firstLine = first
        return first to (first + SEMANTIC_LINES - 1)
    }

    fun start(lineStart: Int, lineEnd: Int, caretOffset: Int): Int {
        if (lineEnd - lineStart <= SEMANTIC_CHARS) {
            startOffset = lineStart
            return lineStart
        }
        val maxStart = lineEnd - SEMANTIC_CHARS
        val kept = startOffset
        val start = if (kept in lineStart..maxStart) {
            val end = kept + SEMANTIC_CHARS
            val minSafe = if (kept == lineStart) lineStart else kept + SEMANTIC_CHAR_MARGIN
            val maxSafe = if (end == lineEnd) lineEnd else end - SEMANTIC_CHAR_MARGIN
            if (caretOffset in minSafe..maxSafe) kept
            else (caretOffset - SEMANTIC_CHARS / 2).coerceIn(lineStart, maxStart)
        } else {
            (caretOffset - SEMANTIC_CHARS / 2).coerceIn(lineStart, maxStart)
        }
        startOffset = start
        return start
    }
}

/**
 * The text as screen readers and tests read and change it: the whole text where it is short, else, as VS Code gives
 * its screen readers, the page of lines round the caret (up to [SEMANTIC_LINES] lines, and [SEMANTIC_CHARS] characters
 * round the caret where they hold more, as a minified file's one line does), so a huge file costs a key no more than a
 * small one does.
 */
@Composable
private fun CodeSemantics(editor: CodeEditor, focusRequester: FocusRequester, onTyped: (String) -> Unit) {
    val revision = editor.revision
    val primary = editor.primary
    val buffer = editor.buffer
    val window = remember(editor) { SemanticWindow() }
    val whole = buffer.lineCount <= SEMANTIC_LINES
    val (first, last) = window.lines(buffer.lineCount, primary.caret.line)
    val lineStart = buffer.offsetOf(Place(first, 0))
    val lineEnd = buffer.offsetOf(Place(last, buffer.lineLength(last)))
    val start = if (lineEnd - lineStart <= SEMANTIC_CHARS) lineStart
    else window.start(lineStart, lineEnd, buffer.offsetOf(primary.caret))
    val from = buffer.placeOf(start)
    val to = buffer.placeOf(minOf(lineEnd, start + SEMANTIC_CHARS))
    val text = remember(revision, from, to) { if (whole && start == lineStart && to == buffer.end) editor.text else buffer.text(from, to) }
    val annotated = remember(text) { AnnotatedString(text) }
    val base = start
    fun offset(place: Place) = (buffer.offsetOf(place) - base).coerceIn(0, text.length)
    Box(
        Modifier.fillMaxSize().semantics {
            editableText = annotated
            requestFocus {
                focusRequester.requestFocus()
                true
            }
            textSelectionRange = TextRange(offset(primary.anchor), offset(primary.caret))
            setText { typed ->
                // The text given replaces what was given out, the page round the caret where the file is long.
                editor.select(listOf(Selection(from, to)))
                CodeActions.type(editor, typed.text)
                onTyped(typed.text)
                true
            }
            insertTextAtCursor { typed ->
                CodeActions.type(editor, typed.text)
                onTyped(typed.text)
                true
            }
            setSelection { start, end, _ ->
                editor.selectOne(buffer.placeOf(base + start), buffer.placeOf(base + end))
                true
            }
        },
    )
}

/** How long a frame spends reading lines with a slow grammar, in nanoseconds. */
private const val READING_SLICE = 3_000_000L

/** The most lines screen readers and tests are given at once, as VS Code's accessibility page. */
internal const val SEMANTIC_LINES = 2000

/** Margin kept inside [SEMANTIC_LINES] before recentering the semantic window on caret movement. */
internal const val SEMANTIC_LINE_MARGIN = SEMANTIC_LINES / 8

/** The most characters screen readers and tests are given at once, round the caret. */
internal const val SEMANTIC_CHARS = 200_000

/** Margin kept inside [SEMANTIC_CHARS] before recentering the semantic char window on caret movement. */
internal const val SEMANTIC_CHAR_MARGIN = SEMANTIC_CHARS / 8

/** A finger lifted this long after it last moved had come to rest: nothing is flung. */
private const val TOUCH_REST_MILLIS = 40L

/** How a flung text slows: its speed falls to 1/e in a fifth of a second. */
private const val FLING_FRICTION = 5f

/** The IDE's own code font: the editor's monospaced one at 13 points, lines 22 high. */
val DEFAULT_FONT = CodeFont(CodeFaces.FALLBACK.drop(2), 13f, 22f, lineHeightPixels = true)

/** What a code view works out as it draws and as it is pointed at: where lines lie, what is in sight, the gutter. */
internal class CodeViewState(val editor: CodeEditor) : CodeLayoutInfo, KeyView {
    /** Counts the slices of reading done since the last change, so each redraws what it coloured. */
    var readings by mutableIntStateOf(0)

    /** The first document line drawn in the last frame, so off-screen catch-up does not force redundant redraws. */
    var shownFirstLine = 0
        private set

    /** Platform IME bridge connected by [CodeView], used to render active composition underlines. */
    var imeBridge: CodeImeBridge? = null

    /** Incremented on touch tap to ask the platform to open/re-open the soft keyboard. */
    var keyboardRequests by mutableIntStateOf(0)

    /** Mobile touch interaction UI state: teardrop handles, active dragged handle, loupe focus point, action bar. */
    var showSelectionHandles by mutableStateOf(false)
    var activeHandle by mutableStateOf<TouchHandle?>(null)
    var loupePoint by mutableStateOf<Offset?>(null)
    var showTouchMenu by mutableStateOf(false)

    fun dismissTouchMenu() {
        showTouchMenu = false
    }

    fun dismissTouchUi() {
        showTouchMenu = false
        showSelectionHandles = false
        activeHandle = null
        loupePoint = null
    }

    lateinit var faces: CodeFaces
    lateinit var theme: CodeTheme
    var layouts: LineLayouts = LineLayouts()
        set(value) {
            field = value
            value.progress = ::longLineDone
        }

    // A long line's edit since it was last laid out, by line: the text it was laid out as, where the edit is, what it
    // took away and put in; its next layout follows it ([LaidLine.edited]). Null where edits since cannot be followed
    // (several at once). Lines laid out last, by line, as long lines' texts. Both forgotten where lines come or go.
    private class LongEdit(val before: String, val column: Int, val removed: Int, val inserted: Int)
    private val longEdits = HashMap<Int, LongEdit?>()
    private val longLaid = HashMap<Int, String>()
    private val longEditing = editor.buffer.listen { change ->
        if (longLaid.isEmpty() && longEdits.isEmpty()) return@listen
        val line = change.start.line
        if (change.oldEnd.line != line || change.newEnd.line != line) {
            longEdits.clear()
            longLaid.clear()
            return@listen
        }
        val before = longLaid[line] ?: return@listen
        longEdits[line] = if (longEdits.containsKey(line)) null else LongEdit(before, change.start.column, change.removedLength, change.insertedLength)
    }
    /** What compilers and the spell checker say, which move with the text: the view asks only for those it shows. */
    var marks: Anchored<CodeMark> by mutableStateOf(Anchored.none())
    private var checkedErrorsFor: Anchored<CodeMark>? = null
    private var cachedHasErrors = false
    private fun marksHaveErrors(): Boolean {
        val current = marks
        if (current !== checkedErrorsFor) {
            checkedErrorsFor = current
            cachedHasErrors = current.any { it.error }
        }
        return cachedHasErrors
    }

    /** Hints in the code, which a line's layout holds where they stand. */
    var hints: Anchored<CodeHint> by mutableStateOf(Anchored.none())
    private val hintsByLine: Map<Int, List<LineHint>> by androidx.compose.runtime.derivedStateOf { HintLines(hints) }

    /** What is said above declarations, on rows of their own ([BlockRows]). */
    var visions: Anchored<CodeVision> by mutableStateOf(Anchored.none())
    var onVision: (CodeVision) -> Unit = {}
    private val visionLines: IntArray by androidx.compose.runtime.derivedStateOf { visions.version; visions.lines() }

    /** Whether the highlighter already draws [mark]'s line, by its key in the theme, so the view draws none. */
    private fun paintedByKey(mark: CodeMark): Boolean = editor.colouredByKeys && mark.key != null && theme.style(mark.key) != TokenStyle.PLAIN

    /** Whether a Ctrl+click on the name starting at a place goes somewhere ([CodeView]'s linkable). */
    var linkable: (suspend (Place) -> Boolean)? = null

    /** Where a link that is not a name is, by a place in it ([CodeView]'s linkAt). */
    var linkAt: ((Place) -> Pair<Place, Place>?)? = null

    /** Where the name starts that Ctrl and the pointer are on, asked of [linkable]; null for none. */
    var linkWord by mutableStateOf<Place?>(null)
        private set

    /** The name shown as a link, from its start to its end: one a Ctrl+click goes from. */
    var link by mutableStateOf<Pair<Place, Place>?>(null)
        private set

    // Where the pointer last was over the view, and whether Ctrl was held, so Ctrl pressed or let go there shows or
    // takes away the link without the pointer moving.
    private var pointerAt: Offset? = null
    private var ctrlHeld = false

    /** Shows the name starting at [word] as a link (null: none): JetBrains' style where the theme colours by keys, else an underline. */
    fun showLink(word: Place?) {
        val line = word?.let { editor.buffer.line(it.line) }
        val range = if (word == null || line == null) null else {
            var end = word.column
            while (end < line.length && (line[end].isLetterOrDigit() || line[end] == '_')) end++
            word to Place(word.line, end)
        }
        showRange(range)
    }

    /** Whether the theme draws a link in a style of its own (JetBrains'); where it does not, the view underlines it. */
    val linkStyled: Boolean get() = editor.colouredByKeys && theme.style(ditto.ide.code.languages.Links.CTRL_CLICKABLE) != TokenStyle.PLAIN

    /** Shows [range] as a link (null: none), as [showLink] shows a name. */
    private fun showRange(range: Pair<Place, Place>?) {
        if (range == link) return
        link = range
        editor.highlighter.link(range?.first?.line ?: 0, range?.first?.column ?: 0, range?.second?.column ?: 0, if (range != null && linkStyled) ditto.ide.code.languages.Links.CTRL_CLICKABLE else null)
        pointerAt?.let(::hovering)
    }

    /** Clears held link-modifier state when focus leaves the editor or window, or after following a link. */
    fun clearCtrl() {
        if (!ctrlHeld && link == null && linkWord == null) return
        ctrlHeld = false
        linkWord = null
        showLink(null)
        pointerAt?.let(::hovering)
    }

    /** Hears Ctrl (or Cmd on macOS) pressed or let go, so the name under the pointer becomes a link or stops being one. */
    fun ctrlKey(event: KeyEvent) {
        val isLinkModifier = event.key == Key.CtrlLeft || event.key == Key.CtrlRight ||
            (ditto.ide.Disk.mac && (event.key == Key.MetaLeft || event.key == Key.MetaRight))
        if (!isLinkModifier) return
        val held = event.type == KeyEventType.KeyDown
        if (held == ctrlHeld) return
        ctrlHeld = held
        pointerAt?.let(::hovering)
    }

    /** The vision the pointer is on, drawn underlined as a link. */
    var hoveredVision by mutableStateOf<CodeVision?>(null)
        private set

    /** Told of a right click, with the place and the window point; null where the view has no menu. */
    var onContextMenu: ((Place, androidx.compose.ui.unit.IntOffset) -> Unit)? = null
    val windowPlace = toolkit.ui.WindowPlace()

    /**
     * The pointer as IntelliJ shows it over each part of the view: an I-beam over the code, an arrow over the gutter and
     * the scrollbar, a hand over what a click works (a fold's chevron, the light bulb, a fold's placeholder).
     */
    var pointerIcon by mutableStateOf(PointerIcon.Text)
        private set

    /** What the problems the pointer is on say, and where that shows: in the code, or by the scrollbar; null for none. */
    var problemTip by mutableStateOf<ProblemTip?>(null)
        private set

    /** Where the problems' words show in the view while they do: the pointer on them keeps them, as IntelliJ keeps its hint. */
    var tipShownAt: Rect? = null

    /** What the view's language says of a place, where it says anything ([CodeView]'s inspect). */
    var inspect: (suspend (Selection, Boolean) -> Inspection?)? = null

    /** Inspect, whose popup shows here ([CodeView]'s inspecting). */
    var inspecting: ditto.ide.InspectState? by mutableStateOf(null)

    /** The name the pointer rests on where no problem is, which is told of after a rest; null for none. */
    var resting by mutableStateOf<Resting?>(null)
        private set

    /** Where the pointer was as Inspect showed: until it moves from there, what it rests on is not told of again. */
    private var quietAt: Offset? = null

    /** Leaves what the pointer rests on untold until it moves. */
    fun quieten() {
        quietAt = pointerAt
        resting = null
    }

    /** Puts the problems' words away, as the view scrolls or the text changes under them. */
    fun putTipAway() {
        problemTip = null
        resting = null
    }

    /** Where the pointer is: what it looks like there, and what the problems it is on say. */
    private fun hovering(point: Offset) {
        pointerAt = point
        if (inspecting?.shown != null) quietAt = point
        val onScrollbar = point.x >= viewWidth - SCROLLBAR * density && scrollTotal() > viewHeight
        if (thumbGrab < 0f) thumbLit = if (onScrollbar && thumb().let { (top, height) -> point.y in top..top + height }) ScrollLane.HOVER else ScrollLane.REST
        val inText = ctrlHeld && point.x >= gutterWidth && !onScrollbar
        val ranged = linkAt
        val onLink = if (ranged != null) {
            val range = if (inText) onTextAt(point)?.let(ranged) else null
            showRange(range)
            range != null
        } else {
            val linkFrom = if (inText && linkable != null) wordAt(point) else null
            if (linkFrom != linkWord) {
                linkWord = linkFrom
                if (link?.first != linkFrom) showLink(null)
            }
            linkFrom != null && link?.first == linkFrom
        }
        val iconsLeft = gutterWidth - GUTTER_GAP * density - GUTTER_ICONS * density
        val onBulb = bulb?.let { shown -> point.x >= iconsLeft && point.x < iconsLeft + GUTTER_ICONS * density && floor((point.y + rowsFrom) / lineHeight).toInt() == rows().rowOf(shown.line) } == true
        val onFold = point.x >= gutterWidth - GUTTER_GAP * density && point.x < gutterWidth && markerAt(point.y) != null
        val vision = if (point.x >= gutterWidth && !onScrollbar) visionAt(point) else null
        if (vision != hoveredVision) hoveredVision = vision
        val ticks = if (onScrollbar) ticksAt(point.y) else emptyList()
        pointerIcon = when {
            // A tick, which a click goes to, as IntelliJ's error stripe shows one.
            onLink || onBulb || onFold || vision != null || (onScrollbar && markedAt(point.y, ticks) != null) || (point.x >= gutterWidth && !onScrollbar && placeholderAt(point) != null) -> PointerIcon.Hand
            onScrollbar || point.x < gutterWidth -> PointerIcon.Default
            else -> PointerIcon.Text
        }
        // On the words shown, they stay, so the pointer can go onto them.
        if (tipShownAt?.contains(point) == true) return
        val tip = when {
            // By the nearest tick's middle, left of the scrollbar, as IntelliJ's error stripe shows its tooltip.
            ticks.isNotEmpty() -> said(ticks)?.let { words ->
                val nearest = ticks.minBy { kotlin.math.abs(tickTop(it) + density - point.y) }
                ProblemTip(words, viewWidth - SCROLLBAR * density, tickTop(nearest) + density, onStripe = true)
            }
            onScrollbar || point.x < gutterWidth -> null
            else -> {
                val place = placeAt(point)
                val at = caretRect(place)
                // The character pointed at: over its right half, the nearest caret place is the one after it.
                val under = if (point.x < at.left && place.column > 0) Place(place.line, place.column - 1) else place
                // On the text itself, not past the line's end: every problem there, whether the view or the highlighter
                // draws its squiggle.
                val on = if (point.x > at.left + faces.cell) emptyList() else marks.on(place.line, place.line).filter { if (it.end == it.start) place == it.start else under in it.start..<it.end }
                said(on)?.let { words ->
                    // From the place pointed at, under its line; under the problem's last line where it runs on past
                    // it, as IntelliJ's HoverPopupContext places its popup.
                    val end = caretRect(on.minBy { if (it.error) 0 else 1 }.end)
                    val y = if (end.top <= at.top) at.bottom else if (end.left > at.left) end.bottom else end.top
                    ProblemTip(words, at.left, y, onStripe = false, lineTop = at.top)
                }
            }
        }
        // Moving within the same problems keeps their words where they are, and their wait.
        if (tip?.text != problemTip?.text || tip?.onStripe != problemTip?.onStripe) problemTip = tip
        // Off any problem, on a name: what it is, where the language says. Moving within the name keeps it.
        val word = if (tip != null || inspect == null || point == quietAt || onScrollbar || point.x < gutterWidth) null else wordAt(point)
        val rest = word?.let { start ->
            val at = caretRect(placeAt(point))
            Resting(start, at.left, at.bottom, at.top)
        }
        // What a click asked for stays while the pointer is on the same name.
        if (rest != resting && !(resting?.now == true && rest?.word == resting?.word)) resting = rest
    }

    /** Where the name the point is on starts: letters, digits and `_`; null off the text or off a name. */
    /** The place [point] is on, on the text itself, not past its line's end; null past it. */
    private fun onTextAt(point: Offset): Place? {
        val place = placeAt(point)
        return if (point.x > caretRect(place).left + faces.cell) null else place
    }

    private fun wordAt(point: Offset): Place? {
        val place = placeAt(point)
        if (point.x > caretRect(place).left + faces.cell) return null
        val line = editor.buffer.line(place.line)
        fun named(i: Int) = i in line.indices && (line[i].isLetterOrDigit() || line[i] == '_')
        val column = if (named(place.column)) place.column else if (named(place.column - 1)) place.column - 1 else return null
        var start = column
        while (named(start - 1)) start--
        return Place(place.line, start)
    }

    /** What [marks] say, errors first; null where they say nothing. */
    private fun said(marks: List<CodeMark>): String? =
        marks.sortedBy { if (it.error) 0 else 1 }.mapNotNull { it.message }.distinct().joinToString("\n").ifEmpty { null }

    /** The top of [mark]'s tick on the scrollbar, where the scrollbar draws it. */
    private fun tickTop(mark: CodeMark): Float = tickTop(mark.start.line)

    /** The top of the scrollbar tick of what stands on [line]. */
    private fun tickTop(line: Int, rows: Rows = rows()): Float =
        ScrollLane.tickTop((topRoom + rows.rowOf(line) * lineHeight) / (scrollTotal() - viewHeight + lineHeight), viewHeight, density)

    /**
     * Where a click at [y] on the scrollbar takes the caret: the place of the tick nearest it, of any kind the scrollbar
     * draws; null off every tick. Where two are as near, the one drawn over the other: a problem (errors first, then the
     * first in the text), a match the find bar found, a use of the name at the caret.
     */
    private fun markedAt(y: Float, precomputedTicks: List<CodeMark>? = null): Place? {
        if (scrollTotal() <= viewHeight) return null
        val rows = rows()
        var best: Place? = null
        var nearest = Float.MAX_VALUE
        fun offer(line: Int, place: () -> Place) {
            val top = tickTop(line, rows)
            val away = abs(top + density - y)
            if (away < nearest && ScrollLane.onTick(y, top, density)) {
                nearest = away
                best = place()
            }
        }
        (precomputedTicks ?: ticksAt(y)).sortedWith(compareBy<CodeMark> { !it.error }.thenBy { it.start }).forEach { offer(it.start.line) { it.start } }
        editor.found?.takeIf { it.revision == editor.revision }?.let { found ->
            val buffer = editor.buffer
            // The matches stand in the text's order, their ticks so too: the nearest are each side of the point.
            var low = 0
            var high = found.starts.size
            while (low < high) {
                val middle = (low + high) / 2
                if (tickTop(buffer.placeOf(found.starts[middle]).line, rows) + density < y) low = middle + 1 else high = middle
            }
            // Of those on one tick, the first: the search above the point ends on the last of its line's.
            if (low > 0) {
                val above = tickTop(buffer.placeOf(found.starts[low - 1]).line, rows)
                var first = low - 1
                var from = 0
                while (from < first) {
                    val middle = (from + first) / 2
                    if (tickTop(buffer.placeOf(found.starts[middle]).line, rows) < above) from = middle + 1 else first = middle
                }
                val place = buffer.placeOf(found.starts[first])
                offer(place.line) { place }
            }
            if (low < found.starts.size) {
                val place = buffer.placeOf(found.starts[low])
                offer(place.line) { place }
            }
        }
        for (stripe in stripes) {
            if (theme.style(stripe.key).stripe != null) offer(stripe.line) { Place(stripe.line, stripe.column) }
        }
        return best
    }

    /**
     * Goes to what a tick marks: one caret there and no selection, in the middle of the view, as IntelliJ's error stripe
     * goes to it.
     */
    private fun goToMarked(place: Place) {
        editor.selectOne(place)
        editor.reveal(centre = true)
        putTipAway()
    }

    /** The problems whose scrollbar ticks lie at [y], within a few pixels, as IntelliJ's error stripe finds them. */
    private fun ticksAt(y: Float): List<CodeMark> {
        val total = scrollTotal()
        if (total <= viewHeight || marks.size == 0) return emptyList()
        val track = viewHeight - 2f * density
        if (track <= 0f) return emptyList()
        val rows = rows()
        val document = total - viewHeight + lineHeight
        val minTop = y - ScrollLane.TICK_REACH_BELOW * density
        val maxTop = y + ScrollLane.TICK_REACH_ABOVE * density
        val minRow = (floor((minTop / track * document - topRoom) / lineHeight).toInt() - 1).coerceIn(0, rows.total - 1)
        val maxRow = (ceil((maxTop / track * document - topRoom) / lineHeight).toInt() + 1).coerceIn(0, rows.total - 1)
        val fromLine = rows.lineAt(minRow)
        val endLine = rows.lineAt(maxRow)
        val toLine = folding().foldedOf(endLine)?.lastLine ?: endLine
        return marks.startingIn(fromLine, toLine).filter { mark -> ScrollLane.onTick(y, tickTop(mark.start.line, rows), density) }
    }
    var stripes: List<CodeStripe> = emptyList()
    var bulb: CodeBulb? = null
    var onBulb: () -> Unit = {}
    var density = 1f
    var viewWidth = 0f
    var viewHeight = 0f

    /** Whether the caret asked to be brought into sight before the view was measured. */
    var pendingReveal = false

    /** The widest line laid out so far, which the view scrolls across to. */
    private var widest = 0f

    override val lineHeight: Float get() = faces.lineHeight

    /** The same for every file of up to 999 lines, and a digit wider for each digit more. */
    val gutterWidth: Float get() {
        val usual = max(GUTTER * density, GUTTER_DIGITS * faces.cell + (GUTTER_LEAD + GUTTER_ICONS + GUTTER_GAP) * density)
        return ceil(usual + max(0, editor.buffer.lineCount.toString().length - GUTTER_DIGITS) * faces.cell)
    }
    val textLeft: Float get() = gutterWidth + TEXT_INSET * density

    /** How many rows fit in the view, for Page Up and Page Down. */
    override val linesInSight: Int get() = max(1, floor(viewHeight / lineHeight).toInt())

    // The rows wrapped lines stand in, kept while the width they wrap at stands.
    private var wrapped: WrapRows? = null

    /** Lets go of the wrapped rows, which follow the text's changes, and cached Skia objects as the view goes. */
    fun closeRows() {
        longEditing.close()
        wrapped?.close()
        wrapped = null
        closeSkiaCache()
    }

    private var skiaCacheDensity = -1f
    private var dottedEffect: PathEffect? = null
    private var foldPath: org.jetbrains.skia.Path? = null
    private var foldBottomPath: org.jetbrains.skia.Path? = null
    private var unfoldPath: org.jetbrains.skia.Path? = null

    private fun closeSkiaCache() {
        dottedEffect?.close()
        dottedEffect = null
        foldPath?.close()
        foldPath = null
        foldBottomPath?.close()
        foldBottomPath = null
        unfoldPath?.close()
        unfoldPath = null
        skiaCacheDensity = -1f
    }

    private fun ensureSkiaCache() {
        if (skiaCacheDensity == density && dottedEffect != null) return
        closeSkiaCache()
        skiaCacheDensity = density
        dottedEffect = PathEffect.makeDash(floatArrayOf(2f * density, 2f * density), 0f)
        fun chevronPath(points: FloatArray): org.jetbrains.skia.Path {
            val builder = org.jetbrains.skia.PathBuilder()
            return try {
                builder.moveTo(points[0] * density, points[1] * density)
                builder.lineTo(points[2] * density, points[3] * density)
                builder.lineTo(points[4] * density, points[5] * density)
                builder.detach()
            } finally {
                builder.close()
            }
        }
        foldPath = chevronPath(FOLD)
        foldBottomPath = chevronPath(FOLD_BOTTOM)
        unfoldPath = chevronPath(UNFOLD)
    }
    private var lines: LineRows? = null

    // The rows with folds collapsed over the rows under them, which follow the folds and the text by themselves.
    private var foldRows: FoldRows? = null

    // Those rows with the visions' rows above their lines.
    private var blockRows: BlockRows? = null

    /** The folded rows of the rows the view shows. */
    private fun folding(): FoldRows {
        rows()
        return foldRows!!
    }

    /** Whether the pointer is over the gutter, where the folds' markers show, as IntelliJ shows them. */
    var gutterHover by mutableStateOf(false)

    /**
     * How the lines stand in rows: wrapped at the view's width, less the scrollbar and a cell, where the editor wraps,
     * else one row a line. Told to the editor, so moving up and down goes by the same rows.
     */
    fun rows(): Rows {
        val base = if (editor.wrap && viewWidth > 0f && ::faces.isInitialized) {
            val columns = max(8, floor((viewWidth - textLeft - SCROLLBAR * density - faces.cell) / faces.cell).toInt())
            (wrapped?.takeIf { it.width == columns } ?: WrapRows(editor.buffer, columns, ::longLineDone).also { wrapped?.close(); wrapped = it }).also { if (it.hints !== hintsByLine) it.hints = hintsByLine }
        } else {
            // Wrapped rows are let go, the long lines they wrap no longer waited for.
            wrapped?.close()
            wrapped = null
            lines ?: LineRows(editor.buffer).also { lines = it }
        }
        // Where folds are collapsed, the rows they leave, worked out again as they or the text change.
        val folded = foldRows?.takeIf { it.base === base } ?: FoldRows(editor.buffer, base, editor.folds).also { foldRows = it }
        // The visions' rows, over the folded ones, so a line folded away shows none.
        val rows = blockRows?.takeIf { it.base === folded } ?: BlockRows(editor.buffer, folded).also { blockRows = it }
        rows.lines = visionLines
        if (editor.rows !== rows) editor.rows = rows
        if (editor.wrap) editor.scrollX = 0f
        return rows
    }

    /**
     * Does [change] to the rows (folds found or collapsed) with the line at the view's top kept there: folds found
     * above it, as an import list collapsing once the file's regions are read, never carry the view away from what it
     * showed or was just scrolled to.
     */
    fun keepingTopLine(change: () -> Unit) {
        // At the very top it stays there, the rows above the first line in sight.
        if (!::faces.isInitialized || lineHeight <= 0f || rowsFrom <= 0f) return change()
        val lh = lineHeight
        val before = rows()
        val row = floor(rowsFrom / lh).toInt().coerceIn(0, max(0, before.total - 1))
        val within = rowsFrom - row * lh
        val line = before.lineAt(row)
        val segment = row - before.rowOf(line)
        change()
        val after = rows()
        // On a vision's row, kept on it, or where it went, on its line's first row.
        val kept = if (segment < 0) -min(after.above(line), -segment) else segment
        editor.scrollY = (topRoom + (after.rowOf(line) + kept) * lh + within).coerceIn(0f, maxScrollY())
    }

    /** Empty room over the first row, scrolled away with the rows, in pixels. */
    var topRoom = 0f

    /** What floats at the view's bottom right, in pixels. */
    var corner: () -> Size? = { null }

    /** Where the view's top is in the rows: below nought while the room over them shows. */
    private val rowsFrom: Float get() = editor.scrollY - topRoom

    fun maxScrollY(): Float = topRoom + max(0f, (rows().total - 1) * lineHeight)
    fun maxScrollX(): Float = if (editor.wrap) 0f else max(0f, widest + faces.cell * 4 - (viewWidth - textLeft))

    override fun scrollBy(dx: Float, dy: Float) {
        editor.scrollY = (editor.scrollY + dy).coerceIn(0f, maxScrollY())
        editor.scrollX = (editor.scrollX + dx).coerceIn(0f, maxScrollX())
    }

    /**
     * Where line [line]'s row [segment] draws its text from: the text's left, less the columns earlier rows hold and
     * the view's scroll across, more the indent a wrapped row keeps.
     */
    private fun rowShift(rows: Rows, line: Int, segment: Int, from: Int, laid: LaidLine): Float =
        if (segment == 0) textLeft - editor.scrollX
        else textLeft + rows.indent(line) * faces.cell - laid.xStart(from)

    fun laid(line: Int): LaidLine {
        val text = editor.buffer.line(line)
        // Lines are read before a frame draws them, a slice at a time (see draw); here only what is read is taken, and
        // a line not reached yet shows colours guessed.
        val tokens = editor.highlighter.tokens(line, budgetNanos = 0, guess = true)
        val hints = hintsByLine[line] ?: NO_HINTS
        val cached = layouts.find(text, tokens, hints)
        if (cached != null) {
            if (cached.width > widest) widest = cached.width
            return cached
        }
        val plain = theme.style(DefaultKeys.TEXT)
        val styled = editor.highlighter.lexer as? StyledLexer
        val style: (Int) -> TokenStyle = if (styled != null) styled::style else theme::style
        val lay = { LaidLine.lay(text, tokens, faces, style, plain, hints, progress = ::longLineDone) }
        val laid = if (text.length > LaidLine.LONG_LINE) {
            val edit = longEdits.remove(line)
            val laid = layouts.long(text, tokens, hints, edited = edit?.let { e ->
                { layouts.longLaid(e.before)?.edited(text, e.column, e.removed, e.inserted, ::longLineDone) }
            }, lay = lay)
            longLaid[line] = text
            laid
        } else {
            layouts.get(text, tokens, hints, lay)
        }
        // A long line's pieces shaped on their own thread since it was last read move it into place.
        laid.adopt()
        if (laid.width > widest) widest = laid.width
        return laid
    }

    /** Counts the times a long line's threads have shaped more of it or wrapped it, so each redraws with it. */
    private val longLines = SharedState(0)
    val longLinesDone: Int get() = longLines.value

    /** Told on a long line's thread as it shapes more of the line, or has wrapped it. */
    private fun longLineDone() {
        longLines.update { it + 1 }
    }

    override val visibleHeight: Float get() = viewHeight

    override fun caretRect(place: Place): Rect {
        val p = editor.buffer.clamp(place)
        val (row, x) = locate(rows(), p)
        val y = row * lineHeight - rowsFrom
        return Rect(x, y, x + 2f * density, y + lineHeight)
    }

    /**
     * A part of a folded row as it shows on one of its rows ([segment]): columns [from] to [to] of [line] from [x], or a
     * fold's placeholder there ([fold], from [to] on its line).
     */
    private class FoldSpan(val segment: Int, val line: Int, val from: Int, val to: Int, val fold: Fold?, val x: Float, val width: Float)

    /**
     * [row]'s text and placeholders as they show, row by row: each piece's text cut where the row's wrapped breaks fall
     * in it, each placeholder whole on the row its first cell is on; each row after the first in by the row's indent.
     */
    private fun spansOf(row: FoldedRow): List<FoldSpan> {
        val out = ArrayList<FoldSpan>()
        val left = textLeft - editor.scrollX
        var segment = 0
        var x = left
        var cell = 0
        fun moveTo(next: Int) {
            segment = next
            x = left + row.indent * faces.cell
        }
        for (piece in row.pieces) {
            val text = editor.buffer.line(piece.line)
            val laid = laid(piece.line)
            val base = CodeActions.visualColumn(text, piece.from)
            val cells = CodeActions.visualColumn(text, piece.to) - base
            var from = piece.from
            // A row that begins with this piece's text, after the placeholder before it.
            if (segment < row.breaks.size && row.breaks[segment] <= cell && cells > 0) moveTo(segment + 1)
            // The rows that begin inside the piece's text, each with a span of its own.
            while (segment < row.breaks.size && row.breaks[segment] < cell + cells) {
                val to = CodeActions.columnAt(text, base + row.breaks[segment] - cell).coerceIn(from, piece.to)
                out += FoldSpan(segment, piece.line, from, to, null, x, laid.x(to) - laid.x(from))
                from = to
                moveTo(segment + 1)
            }
            out += FoldSpan(segment, piece.line, from, piece.to, null, x, laid.x(piece.to) - laid.x(from))
            x += laid.x(piece.to) - laid.x(from)
            cell += cells
            val fold = piece.fold ?: continue
            if (segment < row.breaks.size && row.breaks[segment] <= cell) moveTo(segment + 1)
            out += FoldSpan(segment, piece.line, piece.to, piece.to, fold, x, placeholderWidth(fold))
            x += placeholderWidth(fold)
            cell += fold.placeholder.length
        }
        return out
    }

    /** Where [place] shows: its row, and its x in the view; on a folded row, among its pieces and placeholders. */
    private fun locate(rows: Rows, place: Place): Pair<Int, Float> {
        folding().foldedOf(place.line)?.let { row ->
            val segment = rows.segmentOf(place)
            val spans = spansOf(row)
            val span = spans.lastOrNull { it.fold == null && it.segment == segment && it.line == place.line && place.column in it.from..it.to }
                ?: spans.lastOrNull { it.fold == null && it.line == place.line && place.column in it.from..it.to }
            if (span != null) return rows.rowOf(row.line) + span.segment to span.x + laid(span.line).let { it.x(place.column) - it.x(span.from) }
            val last = spans.last()
            return rows.rowOf(row.line) + last.segment to last.x + last.width
        }
        val breaks = rows.breaks(place.line)
        val segment = Rows.segmentOf(breaks, place.column)
        val from = Rows.segmentStart(breaks, segment)
        val laid = laid(place.line)
        return rows.rowOf(place.line) + segment to rowShift(rows, place.line, segment, from, laid) + laid.x(place.column)
    }

    /** Where selecting [line] whole ends: the start of the line after its row, a folded row's last line included. */
    private fun rowEnd(line: Int): Place {
        val last = folding().foldedOf(line)?.lastLine ?: line
        return if (last + 1 < editor.buffer.lineCount) Place(last + 1, 0) else Place(last, editor.buffer.lineLength(last))
    }

    /** The collapsed fold whose placeholder is at [point], if one is. */
    fun placeholderAt(point: Offset): Fold? {
        val rows = rows()
        val row = floor((point.y + rowsFrom) / lineHeight).toInt().coerceIn(0, rows.total - 1)
        val line = rows.lineAt(row)
        val folded = folding().folded(line) ?: return null
        val segment = row - rows.rowOf(line)
        if (segment < 0) return null
        return spansOf(folded).firstOrNull { it.fold != null && it.segment == segment && point.x >= it.x && point.x < it.x + it.width }?.fold
    }

    override fun placeAt(point: Offset): Place {
        val rows = rows()
        val row = floor((point.y + rowsFrom) / lineHeight).toInt().coerceIn(0, rows.total - 1)
        val line = rows.lineAt(row)
        folding().folded(line)?.let { folded ->
            // On the row clicked: before a placeholder, on the line before it; after it, on the line after. A
            // vision's row, above the text, as its first row.
            val segment = max(0, row - rows.rowOf(line))
            val spans = spansOf(folded).filter { it.segment == segment }
            for ((index, span) in spans.withIndex()) {
                val fold = span.fold
                if (fold == null) {
                    val laid = laid(span.line)
                    val shift = span.x - laid.x(span.from)
                    if (point.x < span.x + span.width || index == spans.lastIndex) {
                        // A row's end before its break stands before the text the next row begins with.
                        val last = if (index == spans.lastIndex && segment < folded.breaks.size && span.to > span.from) span.to - 1 else span.to
                        return Place(span.line, laid.column(point.x - shift).coerceIn(span.from, maxOf(span.from, last)))
                    }
                } else {
                    if (point.x < span.x + span.width / 2) return fold.start
                    if (point.x < span.x + span.width || index == spans.lastIndex) return fold.end
                }
            }
        }
        // A vision's row, above the line's text, as its first row.
        val breaks = rows.breaks(line)
        val segment = (row - rows.rowOf(line)).coerceIn(0, breaks.size)
        val laid = laid(line)
        val length = editor.buffer.lineLength(line)
        val start = Rows.segmentStart(breaks, segment)
        val end = Rows.segmentEnd(breaks, segment, length)
        // Past a wrapped row's end, the caret stands before the space it ends with, which shows at the row's end.
        val last = if (end == length) end else max(start, end - 1)
        return Place(line, laid.column(point.x - rowShift(rows, line, segment, start, laid)).coerceIn(start, last))
    }

    /** Scrolls so the primary caret is in sight, a line's margin kept round it; a third of the way down when asked. */
    fun revealPrimary() {
        // Before the view is measured, the ask waits for its first frame.
        if (viewHeight <= 0f) {
            pendingReveal = true
            return
        }
        pendingReveal = false
        val caret = editor.primary.caret
        val rows = rows()
        val (row, across) = locate(rows, caret)
        val top = row * lineHeight
        val margin = lineHeight
        val under = corner()?.takeIf { across + faces.cell * 2 > viewWidth - it.width }?.height ?: 0f
        if (editor.revealCentre) {
            if (top < rowsFrom || top + lineHeight > rowsFrom + viewHeight) editor.scrollY = (topRoom + top - viewHeight / 3).coerceIn(0f, maxScrollY())
        } else if (rowsFrom > 0f && top - margin < rowsFrom) {
            // At the first row the room over it shows too.
            editor.scrollY = if (top > margin) topRoom + top - margin else 0f
        } else if (top + lineHeight + max(margin, under) > rowsFrom + viewHeight) {
            editor.scrollY = min(maxScrollY(), topRoom + top + lineHeight + max(margin, under) - viewHeight)
        }
        if (editor.wrap) return
        val x = across - (textLeft - editor.scrollX)
        val width = viewWidth - textLeft
        if (x - faces.cell * 2 < editor.scrollX) editor.scrollX = max(0f, x - faces.cell * 4)
        else if (x + faces.cell * 2 > editor.scrollX + width) editor.scrollX = x + faces.cell * 4 - width
    }

    /** Whether the caret drawn at [caret] is in sight, neither scrolled off nor under the line numbers, so that its handle shows. */
    fun handleShown(caret: Rect): Boolean = caret.bottom >= 0f && caret.top <= viewHeight && caret.left >= gutterWidth - density && caret.left <= viewWidth

    /** The height last given to [heightChanged]. */
    private var heightBefore = 0f

    /** Whether the view was last pressed with a finger. */
    private var touched = false

    /** The view is [height] high now: less, under a finger, the caret in sight before is again where [keepCaret]. */
    fun heightChanged(height: Float, keepCaret: Boolean) {
        val before = heightBefore
        heightBefore = height
        if (!keepCaret || !touched || height >= before) return
        val caret = caretRect(editor.primary.caret)
        if (caret.top >= 0f && caret.bottom <= before) revealPrimary()
    }

    // Pointing.

    suspend fun pointer(scope: androidx.compose.ui.input.pointer.PointerInputScope, focus: FocusRequester, onGoTo: ((Place) -> Unit)?) = coroutineScope {
        val touchScope = this
        var longPressJob: Job? = null
        var flingJob: Job? = null
        var touchDownPoint = Offset.Zero
        var touchLastPoint = Offset.Zero
        var touchScrolling = false
        val touchVelocity = VelocityTracker()
        var touchMoved = 0L
        // 0 = none, 1 = long-press word select, 2 = long-press hold-drag caret
        var touchLongPressMode = 0
        var touchLongPressAnchor: Pair<Place, Place>? = null
        var touchHandleAnchor: Place? = null
        var touchHandleMoved = false
        var lastTouchTapTime = 0L
        var lastTouchTapPoint = Offset.Zero
        var touchInGutterOrBar = false
        // The finger followed: the first down. Others down beside it change nothing.
        var touchFinger: PointerId? = null

        fun updateLoupeAt(place: Place) {
            val rect = caretRect(place)
            loupePoint = Offset(rect.left, rect.top + lineHeight * 0.5f)
        }

        fun autoScrollForDrag(point: Offset) {
            val edge = 28f * density
            if (point.y < edge) scrollBy(0f, (point.y - edge) * 0.35f)
            else if (point.y > viewHeight - edge) scrollBy(0f, (point.y - (viewHeight - edge)) * 0.35f)
            if (!editor.wrap) {
                if (point.x < gutterWidth + edge) scrollBy((point.x - (gutterWidth + edge)) * 0.35f, 0f)
                else if (point.x > viewWidth - edge) scrollBy((point.x - (viewWidth - edge)) * 0.35f, 0f)
            }
        }

        scope.awaitPointerEventScope {
        var lastPress = 0L
        var clicks = 0
        var lastPoint = Offset.Zero
        // A drag extends the selection by what the press began with: characters, words or lines.
        var dragFrom: Pair<Place, Place>? = null
        var dragUnit = 1
        var dragging = false
        var adding = false
        // A rectangle of columns being dragged out: from its first corner, a place and its cell, kept beside [blockBase].
        var blockOrigin: Place? = null
        var blockFromX = 0
        var blockBase = emptyList<Selection>()
        var blockBaseAges = LongArray(0)
        fun startBlock(origin: Place, fromX: Int, add: Boolean) {
            blockOrigin = origin
            blockFromX = fromX
            blockBase = if (add) editor.selections else emptyList()
            blockBaseAges = if (add) LongArray(editor.selections.size) { editor.ageOf(it) } else LongArray(0)
        }
        fun dragBlock(point: Offset) {
            val origin = blockOrigin ?: return
            val (row, x) = cellAt(point)
            CodeCarets.selectBlock(editor, origin, blockFromX, row - rowOf(origin), x, blockBase, blockBaseAges)
        }
        while (true) {
            val event = awaitPointerEvent()
            val followed = event.changes.firstOrNull { it.id == touchFinger }
            if (followed != null && event.changes.size > 1 && (event.type == PointerEventType.Press || event.type == PointerEventType.Release && followed.pressed)) {
                longPressJob?.cancel()
                longPressJob = null
                event.changes.forEach { it.consume() }
                continue
            }
            val change = followed ?: event.changes.firstOrNull { it.pressed && !it.previousPressed } ?: event.changes.firstOrNull() ?: continue
            if (change.type == PointerType.Touch) {
                // A finger that stayed down after the one followed was lifted.
                if (event.type != PointerEventType.Press && touchFinger != null && followed == null) continue
                if (event.type == PointerEventType.Press) touchFinger = change.id
                touched = true
                val point = change.position
                val now = change.uptimeMillis
                val slop = 10f * density
                when (event.type) {
                    PointerEventType.Press -> {
                        flingJob?.cancel()
                        flingJob = null
                        longPressJob?.cancel()
                        longPressJob = null
                        resting = null
                        inspecting?.close()
                        editor.hint = null
                        editor.lastAction = null
                        touchDownPoint = point
                        touchLastPoint = point
                        touchVelocity.resetTracking()
                        touchVelocity.addPosition(now, point)
                        touchScrolling = false
                        touchLongPressMode = 0
                        touchLongPressAnchor = null
                        touchHandleAnchor = null
                        touchHandleMoved = false
                        touchInGutterOrBar = false

                        // Hit-test active teardrop handles first so dragging them never scrolls.
                        val hit = if (showSelectionHandles) CodeTouchUi.hitHandle(point, editor.primary, ::caretRect, density, ::handleShown) else null
                        if (hit != null) {
                            focus.requestFocus()
                            activeHandle = hit
                            showTouchMenu = false
                            touchHandleAnchor = when (hit) {
                                TouchHandle.CARET -> editor.primary.caret
                                TouchHandle.START -> editor.primary.end
                                TouchHandle.END -> editor.primary.start
                            }
                            updateLoupeAt(
                                when (hit) {
                                    TouchHandle.CARET -> editor.primary.caret
                                    TouchHandle.START -> editor.primary.start
                                    TouchHandle.END -> editor.primary.end
                                },
                            )
                            change.consume()
                            continue
                        }

                        // Gutter fold chevron or bulb on touch.
                        if (point.x >= gutterWidth - GUTTER_GAP * density && point.x < gutterWidth) {
                            markerAt(point.y)?.let { fold ->
                                if (fold.collapsed) editor.folds.expand(fold) else {
                                    editor.folds.collapse(fold)
                                    CodeFolding.settle(editor)
                                }
                                touchInGutterOrBar = true
                                change.consume()
                                continue
                            }
                        }
                        if (point.x < gutterWidth) {
                            val iconsLeft = gutterWidth - GUTTER_GAP * density - GUTTER_ICONS * density
                            val row = floor((point.y + rowsFrom) / lineHeight).toInt()
                            val bulbRow = bulb?.let { rows().rowOf(it.line) }
                            if (bulbRow == row && point.x >= iconsLeft && point.x < iconsLeft + GUTTER_ICONS * density) {
                                onBulb()
                                touchInGutterOrBar = true
                                change.consume()
                                continue
                            }
                        }

                        // Arm long-press: selects word (with handles + loupe) or enters hold-drag caret mode on whitespace.
                        val downAt = point
                        longPressJob = touchScope.launch {
                            delay(420L)
                            if (touchScrolling || activeHandle != null) return@launch
                            focus.requestFocus()
                            val place = placeAt(downAt)
                            val word = wordAt(downAt)
                            if (word != null) {
                                val (wStart, wEnd) = CodeActions.wordAt(editor.buffer, place)
                                editor.selectOne(wStart, wEnd)
                                touchLongPressMode = 1
                                touchLongPressAnchor = wStart to wEnd
                                showSelectionHandles = true
                                showTouchMenu = false
                                updateLoupeAt(wEnd)
                            } else {
                                editor.selectOne(place)
                                touchLongPressMode = 2
                                showSelectionHandles = true
                                showTouchMenu = false
                                updateLoupeAt(place)
                            }
                        }
                        change.consume()
                    }
                    PointerEventType.Move -> {
                        if (!change.pressed || touchInGutterOrBar) continue
                        // Another finger's move says this one's place again, at that time.
                        if (point != change.previousPosition) {
                            touchVelocity.addPosition(now, point)
                            touchMoved = now
                        }
                        val handle = activeHandle
                        if (handle != null) {
                            if ((point - touchDownPoint).getDistance() > 4f * density) touchHandleMoved = true
                            // Sample slightly above the finger so the teardrop doesn't obscure the targeted line.
                            val sample = Offset(point.x, point.y - CodeTouchUi.HANDLE_RADIUS_DP * 1.4f * density)
                            autoScrollForDrag(sample)
                            val place = placeAt(sample)
                            when (handle) {
                                TouchHandle.CARET -> {
                                    editor.selectOne(place)
                                    updateLoupeAt(place)
                                }
                                TouchHandle.START, TouchHandle.END -> {
                                    val fixed = touchHandleAnchor ?: editor.primary.anchor
                                    if (place != fixed) {
                                        editor.selectOne(fixed, place)
                                    } else {
                                        editor.selectOne(place)
                                    }
                                    updateLoupeAt(place)
                                }
                            }
                            change.consume()
                            continue
                        }

                        if (touchLongPressMode == 2) {
                            autoScrollForDrag(point)
                            val place = placeAt(point)
                            editor.selectOne(place)
                            updateLoupeAt(place)
                            change.consume()
                            continue
                        }

                        if (touchLongPressMode == 1) {
                            autoScrollForDrag(point)
                            val place = placeAt(point)
                            val (wStart, wEnd) = CodeActions.wordAt(editor.buffer, place)
                            val (aStart, aEnd) = touchLongPressAnchor ?: (wStart to wEnd)
                            val selection = if (wStart < aStart) Selection(aEnd, wStart) else Selection(aStart, maxOf(wEnd, aEnd))
                            editor.select(listOf(selection))
                            updateLoupeAt(selection.caret)
                            change.consume()
                            continue
                        }

                        if (!touchScrolling && (point - touchDownPoint).getDistance() > slop) {
                            longPressJob?.cancel()
                            longPressJob = null
                            touchScrolling = true
                            showTouchMenu = false
                        }
                        if (touchScrolling) {
                            val dx = point.x - touchLastPoint.x
                            val dy = point.y - touchLastPoint.y
                            scrollBy(-dx, -dy)
                            touchLastPoint = point
                            change.consume()
                        }
                    }
                    PointerEventType.Release -> {
                        longPressJob?.cancel()
                        longPressJob = null
                        if (touchInGutterOrBar) {
                            touchInGutterOrBar = false
                            continue
                        }
                        val handle = activeHandle
                        if (handle != null) {
                            activeHandle = null
                            loupePoint = null
                            showSelectionHandles = true
                            showTouchMenu = if (handle == TouchHandle.CARET && !touchHandleMoved) !showTouchMenu else !editor.primary.empty
                            change.consume()
                            continue
                        }
                        if (touchLongPressMode != 0) {
                            touchLongPressMode = 0
                            touchLongPressAnchor = null
                            loupePoint = null
                            showSelectionHandles = true
                            showTouchMenu = true
                            change.consume()
                            continue
                        }
                        if (touchScrolling) {
                            touchScrolling = false
                            val speed = if (now - touchMoved > TOUCH_REST_MILLIS) androidx.compose.ui.unit.Velocity.Zero else touchVelocity.calculateVelocity()
                            // In pixels a second.
                            var vx = -speed.x
                            var vy = -speed.y
                            if (kotlin.math.abs(vx) > 72f || kotlin.math.abs(vy) > 72f) {
                                flingJob = touchScope.launch {
                                    var last = withFrameNanos { it }
                                    while (isActive && (kotlin.math.abs(vx) > 30f || kotlin.math.abs(vy) > 30f)) {
                                        // As fast and as far whatever the screen's rate.
                                        val frame = withFrameNanos { it }
                                        val seconds = (frame - last) / 1e9f
                                        last = frame
                                        val beforeX = editor.scrollX
                                        val beforeY = editor.scrollY
                                        scrollBy(vx * seconds, vy * seconds)
                                        if (editor.scrollX == beforeX) vx = 0f
                                        if (editor.scrollY == beforeY) vy = 0f
                                        val kept = kotlin.math.exp(-FLING_FRICTION * seconds)
                                        vx *= kept
                                        vy *= kept
                                    }
                                }
                            }
                            change.consume()
                            continue
                        }

                        // Quick tap: focus editor, open soft keyboard, place caret (or double-tap to select word).
                        focus.requestFocus()
                        val tapPlace = placeAt(point)
                        val isDoubleTap = (now - lastTouchTapTime) < 360L && (point - lastTouchTapPoint).getDistance() < 24f * density
                        lastTouchTapTime = now
                        lastTouchTapPoint = point
                        if (isDoubleTap && point.x >= gutterWidth) {
                            val (wStart, wEnd) = CodeActions.wordAt(editor.buffer, tapPlace)
                            editor.selectOne(wStart, wEnd)
                            showSelectionHandles = true
                            showTouchMenu = true
                            keyboardRequests++
                        } else if (point.x >= gutterWidth) {
                            // Tapping fold placeholder expands it cleanly.
                            val folded = placeholderAt(point)
                            if (folded != null) {
                                editor.folds.expand(folded)
                                editor.selectOne(folded.start)
                                showSelectionHandles = false
                                showTouchMenu = false
                            } else {
                                val prevCaret = editor.primary
                                val sameCaret = prevCaret.empty && prevCaret.caret == tapPlace && showSelectionHandles
                                editor.selectOne(tapPlace)
                                showSelectionHandles = true
                                showTouchMenu = if (sameCaret) !showTouchMenu else false
                                keyboardRequests++
                            }
                        }
                        change.consume()
                    }
                    PointerEventType.Exit -> {
                        longPressJob?.cancel()
                        longPressJob = null
                    }
                }
                continue
            }
            touched = false
            when (event.type) {
                PointerEventType.Scroll -> {
                    dismissTouchUi()
                    ctrlHeld = event.keyboardModifiers.let { it.pointerCtrl || (ditto.ide.Disk.mac && it.pointerMeta) }
                    val delta = event.wheelNotches()
                    // As many lines a notch as the system scrolls, a page where it turns a notch into one.
                    val page = (viewHeight / lineHeight).coerceAtLeast(1f)
                    val down = event.wheelLines(delta.y, page) * lineHeight
                    // Sideways a page is the view's width.
                    val across = event.wheelLines(delta.x, (viewWidth / lineHeight).coerceAtLeast(1f)) * lineHeight
                    val shifted = event.wheelLines(delta.y, (viewWidth / lineHeight).coerceAtLeast(1f)) * lineHeight
                    if (event.keyboardModifiers.pointerShift && delta.x == 0f) scrollBy(shifted, 0f)
                    else scrollBy(across, down)
                    change.consume()
                }
                PointerEventType.Press -> {
                    dismissTouchUi()
                    val primary = event.buttons.isPrimaryPressed
                    val middle = event.buttons.isTertiaryPressed && !primary
                    if (event.buttons.isSecondaryPressed && !primary && !middle) {
                        val menu = onContextMenu
                        if (menu != null && change.position.x >= gutterWidth) {
                            focus.requestFocus()
                            menu(placeAt(change.position), windowPlace.at(change.position))
                            change.consume()
                        }
                        continue
                    }
                    if (!primary && !middle) continue
                    // A press puts what a name is away, as IntelliJ's does, until the pointer rests again.
                    resting = null
                    inspecting?.close()
                    editor.hint = null
                    editor.lastAction = null
                    focus.requestFocus()
                    val point = change.position
                    if (middle) {
                        // The middle button, as IntelliJ binds it: a drag selects a rectangle of columns; with Alt and
                        // Shift, the rectangle from the caret to the click; with Alt, what the name is.
                        val onScrollbar = point.x >= viewWidth - SCROLLBAR * density && scrollTotal() > viewHeight
                        if (point.x < gutterWidth || onScrollbar) continue
                        val m = event.keyboardModifiers
                        // Chosen in Preferences, a plain press is left to the view's autoscroll (middleButtonAutoScroll).
                        if (MiddleButton.autoscrollIn(editor.language) && !m.pointerCtrl && !m.pointerAlt && !m.pointerShift) continue
                        val (_, x) = cellAt(point)
                        when {
                            m.pointerCtrl -> continue
                            m.pointerAlt && m.pointerShift -> {
                                val caret = editor.primary.caret
                                startBlock(caret, editor.rows.xOf(editor.buffer, caret), add = false)
                                dragBlock(point)
                            }
                            m.pointerAlt -> {
                                val word = wordAt(point)
                                if (word != null && inspect != null) {
                                    val at = caretRect(placeAt(point))
                                    resting = Resting(word, at.left, at.bottom, at.top, now = true)
                                }
                                change.consume()
                                continue
                            }
                            m.pointerShift -> continue
                            else -> {
                                val place = placeAt(point)
                                startBlock(place, x, add = false)
                                CodeCarets.selectBlock(editor, place, x, 0, x)
                            }
                        }
                        dragging = false
                        change.consume()
                        continue
                    }
                    // The scrollbar: its thumb drags, a tick goes to what it marks (under the thumb too, as the press
                    // is let go where it was made), the track beside them pages there.
                    if (point.x >= viewWidth - SCROLLBAR * density && scrollTotal() > viewHeight) {
                        val (thumbTop, thumbHeight) = thumb()
                        val onThumb = point.y in thumbTop..thumbTop + thumbHeight
                        val marked = markedAt(point.y)
                        if (marked != null && !onThumb) {
                            goToMarked(marked)
                            change.consume()
                            continue
                        }
                        thumbGrab = if (onThumb) point.y - thumbTop else thumbHeight / 2
                        // A tick under the thumb: a click goes to it, a drag takes the thumb.
                        heldMark = marked
                        heldAt = point.y
                        if (marked == null) dragScroll(point.y)
                        change.consume()
                        continue
                    }
                    if (point.x >= gutterWidth - GUTTER_GAP * density && point.x < gutterWidth) {
                        markerAt(point.y)?.let { fold ->
                            if (fold.collapsed) editor.folds.expand(fold) else {
                                editor.folds.collapse(fold)
                                CodeFolding.settle(editor)
                            }
                            change.consume()
                            continue
                        }
                    }
                    val plain = event.keyboardModifiers.let { !it.pointerShift && !it.pointerCtrl && !it.pointerAlt }
                    if (plain && point.x >= gutterWidth) visionAt(point)?.let { vision ->
                        onVision(vision)
                        change.consume()
                        continue
                    }
                    if (plain && point.x >= gutterWidth) placeholderAt(point)?.let { fold ->
                        editor.folds.expand(fold)
                        editor.selectOne(fold.start)
                        change.consume()
                        continue
                    }
                    if (point.x < gutterWidth) {
                        val line = placeAt(Offset(textLeft, point.y)).line
                        // A press on the light bulb (the row it is drawn on) opens its actions.
                        val iconsLeft = gutterWidth - GUTTER_GAP * density - GUTTER_ICONS * density
                        val row = floor((point.y + rowsFrom) / lineHeight).toInt()
                        val bulbRow = bulb?.let { rows().rowOf(it.line) }
                        if (bulbRow == row && point.x >= iconsLeft && point.x < iconsLeft + GUTTER_ICONS * density) {
                            onBulb()
                            change.consume()
                            continue
                        }
                        // A press on the line numbers selects the line: a folded row's every line.
                        val end = rowEnd(line)
                        editor.selectOne(Place(line, 0), end)
                        dragFrom = Place(line, 0) to end
                        dragUnit = 3
                        dragging = true
                        change.consume()
                        continue
                    }
                    val now = change.uptimeMillis
                    clicks = if (now - lastPress < 450 && (point - lastPoint).getDistance() < 6f * density) clicks % 3 + 1 else 1
                    lastPress = now
                    lastPoint = point
                    val place = placeAt(point)
                    val modifiers = event.keyboardModifiers
                    val alt = modifiers.pointerAlt
                    val shift = modifiers.pointerShift
                    val ctrl = modifiers.pointerCtrl || (ditto.ide.Disk.mac && modifiers.pointerMeta)
                    ctrlHeld = ctrl
                    blockOrigin = null
                    if (ctrl && !alt && !shift && onGoTo != null && clicks == 1) {
                        clearCtrl()
                        editor.selectOne(place)
                        onGoTo(place)
                        change.consume()
                        continue
                    }
                    // A rectangle of columns, as IntelliJ selects one: Alt and a drag (a plain drag in column
                    // selection mode, where Alt selects plainly), Ctrl+Alt+Shift and a drag adding it to the
                    // selections; Shift and a click in column selection mode, from the rectangle's first corner.
                    val block = when {
                        ctrl && alt && shift -> clicks == 1
                        ctrl -> false
                        alt && !shift -> !editor.columnMode && clicks == 1
                        editor.columnMode && !alt -> clicks == 1
                        else -> false
                    }
                    if (block) {
                        val (_, x) = cellAt(point)
                        val current = editor.block?.takeIf { it.made == editor.selections }
                        when {
                            shift && !ctrl -> {
                                val primary = editor.primary
                                if (current != null) startBlock(current.origin, current.fromX, add = false)
                                else startBlock(primary.anchor, editor.rows.xOf(editor.buffer, primary.anchor), add = false)
                                dragBlock(point)
                            }
                            else -> {
                                startBlock(place, x, add = ctrl)
                                CodeCarets.selectBlock(editor, place, x, 0, x, blockBase, blockBaseAges)
                            }
                        }
                        dragging = false
                        change.consume()
                        continue
                    }
                    // Alt+Shift and a click adds a caret, or takes away the one clicked, as IntelliJ's do.
                    adding = alt && shift && !ctrl
                    if (adding && clicks == 1) {
                        val on = editor.selections.indexOfFirst { it.caret == place }
                        if (on >= 0 && editor.selections.size > 1) {
                            val kept = editor.selections.indices.filter { it != on }
                            val newest = kept.indexOfFirst { index -> kept.all { editor.ageOf(it) <= editor.ageOf(index) } }
                            editor.select(kept.map { editor.selections[it] }, newest, made = LongArray(kept.size) { editor.ageOf(kept[it]) })
                            dragging = false
                            change.consume()
                            continue
                        }
                    }
                    val (from, to) = when (clicks) {
                        2 -> CodeActions.wordAt(editor.buffer, place)
                        3 -> Place(place.line, 0) to rowEnd(place.line)
                        else -> place to place
                    }
                    dragUnit = clicks
                    dragFrom = from to to
                    dragging = true
                    when {
                        adding -> editor.select(editor.selections + Selection(from, to))
                        modifiers.pointerShift && clicks == 1 -> {
                            val primary = editor.primary
                            editor.select(listOf(Selection(primary.anchor, place)))
                            dragFrom = primary.anchor to primary.anchor
                        }
                        else -> editor.selectOne(from, to)
                    }
                    change.consume()
                }
                // Coming back into the view, a drag goes on as it moves.
                PointerEventType.Move, PointerEventType.Enter -> {
                    val primary = event.buttons.isPrimaryPressed || (change.type == PointerType.Touch && change.pressed)
                    gutterHover = change.position.x < gutterWidth && change.position.x >= 0f
                    ctrlHeld = event.keyboardModifiers.let { it.pointerCtrl || (ditto.ide.Disk.mac && it.pointerMeta) }
                    if (!primary && !event.buttons.isTertiaryPressed) hovering(change.position)
                    if (thumbGrab >= 0f && primary) {
                        if (heldMark != null && abs(change.position.y - heldAt) > CLICK_SLOP * density) heldMark = null
                        if (heldMark == null) dragScroll(change.position.y)
                        change.consume()
                        continue
                    }
                    if (blockOrigin != null && (primary || event.buttons.isTertiaryPressed)) {
                        val point = change.position
                        // Dragging past the edges scrolls.
                        if (point.y < 0) scrollBy(0f, point.y / 2)
                        if (point.y > viewHeight) scrollBy(0f, (point.y - viewHeight) / 2)
                        dragBlock(point)
                        change.consume()
                        continue
                    }
                    if (!dragging || !primary) continue
                    val (from, to) = dragFrom ?: continue
                    val point = change.position
                    // Dragging past the edges scrolls.
                    if (point.y < 0) scrollBy(0f, point.y / 2)
                    if (point.y > viewHeight) scrollBy(0f, (point.y - viewHeight) / 2)
                    val place = placeAt(point)
                    val (start, end) = when (dragUnit) {
                        2 -> CodeActions.wordAt(editor.buffer, place)
                        3 -> Place(place.line, 0) to rowEnd(place.line)
                        else -> place to place
                    }
                    val selection = if (start < from) Selection(to, start) else Selection(from, maxOf(end, to))
                    // Alt and a drag changes the selection it added, the primary one, among the others.
                    if (adding) {
                        val kept = editor.selections.indices.filter { it != editor.primaryIndex }
                        val made = LongArray(kept.size + 1) { if (it < kept.size) editor.ageOf(kept[it]) else editor.ageOf(editor.primaryIndex) }
                        editor.select(kept.map { editor.selections[it] } + selection, made = made)
                    } else {
                        editor.select(listOf(selection))
                    }
                    change.consume()
                }
                PointerEventType.Exit -> {
                    ctrlHeld = false
                    gutterHover = false
                    pointerAt = null
                    linkWord = null
                    showLink(null)
                    hoveredVision = null
                    problemTip = null
                    resting = null
                    if (thumbGrab < 0f) thumbLit = ScrollLane.REST
                }
                PointerEventType.Release -> {
                    dragging = false
                    if (!event.buttons.isPrimaryPressed && !event.buttons.isTertiaryPressed) blockOrigin = null
                    val ctrl = event.keyboardModifiers.let { it.pointerCtrl || (ditto.ide.Disk.mac && it.pointerMeta) }
                    val ctrlChanged = ctrl != ctrlHeld
                    ctrlHeld = ctrl
                    if (thumbGrab >= 0f) {
                        heldMark?.let { if (abs(change.position.y - heldAt) <= CLICK_SLOP * density) goToMarked(it) }
                        heldMark = null
                        thumbGrab = -1f
                        // Let go over the thumb, it stays lit as the pointer is on it.
                        val point = change.position
                        if (point.x >= viewWidth - SCROLLBAR * density && thumb().let { (top, height) -> point.y in top..top + height }) thumbLit = ScrollLane.HOVER
                    }
                    if (ctrlChanged && !event.buttons.isPrimaryPressed && !event.buttons.isTertiaryPressed) hovering(change.position)
                }
            }
        }
        }
    }

    /** The row of the view [point] is on, and the cell across it, counted past the row's text where it is beyond it. */
    private fun cellAt(point: Offset): Pair<Int, Int> {
        val rows = rows()
        val row = floor((point.y + rowsFrom) / lineHeight).toInt().coerceIn(0, rows.total - 1)
        val place = placeAt(point)
        val x = editor.rows.xOf(editor.buffer, place)
        // Past a line's end the rectangle reaches as far as the pointer, as IntelliJ's goes into virtual space; not past
        // a wrapped row's break or on a folded row, whose ends are not the line's.
        val breaks = rows.breaks(place.line)
        val atEnd = place.column == editor.buffer.lineLength(place.line) && folding().foldedOf(place.line) == null &&
            Rows.segmentOf(breaks, place.column) == breaks.size
        if (!atEnd) return row to x
        val beyond = floor((point.x - caretRect(place).left) / faces.cell + 0.5f).toInt()
        return row to x + max(0, beyond)
    }

    /** The row of the view [place] is on. */
    private fun rowOf(place: Place): Int = locate(rows(), editor.buffer.clamp(place)).first

    // Where the scrollbar's thumb was grabbed, from its top; below nought while it is not held.
    private var thumbGrab = -1f
        set(value) {
            field = value
            thumbLit = if (value >= 0f) ScrollLane.HELD else ScrollLane.REST
        }

    // The tick pressed on under the thumb, and where: gone to as the press is let go there.
    private var heldMark: Place? = null
    private var heldAt = 0f

    /** How the scrollbar's thumb is lit ([ScrollLane.REST], [ScrollLane.HOVER], [ScrollLane.HELD]). */
    var thumbLit by mutableIntStateOf(ScrollLane.REST)
        private set

    /** How tall everything is that scrolls: the room over the rows, every row, and a view's height less a row beyond the last. */
    /** Whether the text is longer than the view, so it scrolls. */
    fun scrolls(): Boolean = scrollTotal() > viewHeight

    private fun scrollTotal(): Float = topRoom + rows().total * lineHeight + viewHeight - lineHeight

    /** The scrollbar thumb's top and height. */
    private fun thumb(): Pair<Float, Float> = ScrollLane.thumb(viewHeight, scrollTotal(), editor.scrollY, density)

    /** Scrolls so the thumb's grabbed point is at [y]. */
    private fun dragScroll(y: Float) {
        val (_, height) = thumb()
        val fraction = ScrollLane.fractionAt(y, thumbGrab, viewHeight, height)
        editor.scrollY = (fraction * (scrollTotal() - viewHeight)).coerceIn(0f, maxScrollY())
    }

    // Drawing.

    private val paint = Paint().apply { isAntiAlias = true }
    private val strokePaint = Paint().apply { isAntiAlias = true; mode = PaintMode.STROKE }
    private val caretLinesBuf = HashSet<Int>()

    // The highlighter the kept layouts were coloured by: a line's layout is kept by its text and spans' codes, which
    // another highlighter's codes may equal while meaning other colours.
    private var laidBy: Highlighter? = null

    /** Draws the view, its long lines' shaping thread waiting the while, so what the view shapes never waits on it. */
    fun draw(scope: DrawScope, caretShown: Boolean, focused: Boolean) = LongLines.forView { drawNow(scope, caretShown, focused) }

    private fun drawNow(scope: DrawScope, caretShown: Boolean, focused: Boolean) = with(scope) {
        if (editor.highlighter !== laidBy) {
            layouts.clear()
            laidBy = editor.highlighter
        }
        layouts.frame()
        if (pendingReveal) revealPrimary()
        val rows = rows()
        val lh = lineHeight
        val scrollY = editor.scrollY.coerceIn(0f, maxScrollY()) - topRoom
        val firstRow = floor(scrollY / lh).toInt().coerceIn(0, rows.total - 1)
        val lastRow = min(rows.total - 1, floor((scrollY + size.height) / lh).toInt())
        // What shows is read first, for no longer than a slice; what is not read yet draws as it last did.
        val folding = folding()
        val lastShown = rows.lineAt(lastRow).let { line -> folding.foldedOf(line)?.lastLine ?: line }
        editor.highlighter.readUpTo(min(editor.buffer.lineCount - 1, lastShown + 1), nanoTime() + READING_SLICE)
        val palette = theme.palette
        val buffer = editor.buffer
        val first = rows.lineAt(firstRow)
        val last = rows.lineAt(lastRow)
        shownFirstLine = first
        editor.shown(first, lastShown)
        val gutter = gutterWidth
        val selections = editor.selections
        val caretLines = caretLinesBuf.also { set ->
            set.clear()
            for (i in selections.indices) if (selections[i].empty) set.add(selections[i].caret.line)
        }
        val primaryCaret = editor.primary.caret
        val plain = theme.style(DefaultKeys.TEXT)
        val background = plain.background ?: palette.background
        drawRect(background)
        val bracket = if (selections.size == 1 && selections[0].empty) matchingBrackets(primaryCaret) else null
        val marksByLine = if (marks.size == 0) emptyMap() else marks.on(first, last).let { if (it.isEmpty()) emptyMap() else it.groupBy { m -> m.start.line } }
        val found = editor.found?.takeIf { it.revision == editor.revision }?.on(buffer, first, last)?.takeIf { it.isNotEmpty() }?.groupBy { it.first.line }

        drawIntoCanvas { canvas ->
            val skia = canvas.nativeCanvas
            skia.save()
            skia.clipRect(org.jetbrains.skia.Rect.makeLTRB(gutter, 0f, size.width, size.height))
            for (line in first..last) {
                if (rows.hidden(line)) continue
                if (rows.above(line) > 0) {
                    val row = rows.rowOf(line) - 1
                    if (row in firstRow..lastRow) drawVisions(skia, line, row * lh - scrollY, plain, palette)
                }
                folding.folded(line)?.let { folded ->
                    val row = rows.rowOf(line)
                    if (row + folded.breaks.size >= firstRow && row <= lastRow) drawFolded(skia, folded, row, firstRow, lastRow, selections, caretLines, bracket, marksByLine, found, plain, palette, size.width)
                    continue
                }
                val laid = laid(line)
                val length = buffer.lineLength(line)
                val breaks = rows.breaks(line)
                val segments = breaks.size + 1
                // Only the rows in sight: a long line wrapped stands in tens of thousands.
                val lineRow = rows.rowOf(line)
                for (segment in max(0, firstRow - lineRow)..min(segments - 1, lastRow - lineRow)) {
                    val row = lineRow + segment
                    val top = row * lh - scrollY
                    val from = Rows.segmentStart(breaks, segment)
                    val to = Rows.segmentEnd(breaks, segment, length)
                    // What of a long line this row shows is shaped before it is placed: a wrapped row its columns, a
                    // line's only row what lies across the view.
                    if (segments > 1) laid.showingColumns(from, to) else laid.showing(gutter - (textLeft - editor.scrollX), size.width - (textLeft - editor.scrollX))
                    val shift = rowShift(rows, line, segment, from, laid)
                    val lastSegment = segment == segments - 1
                    drawRow(skia, line, segment, lastSegment, laid, top, shift, from, to, selections, caretLines, bracket, marksByLine, found, plain, palette, size.width)
                }
            }
            // The name a Ctrl+click goes from, where the theme has no style of its own for it (VS Code's, or one of
            // JetBrains' that leaves it out): underlined in the text's colour, as VS Code underlines it.
            val linked = link
            if (linked != null && !linkStyled && linked.first.line in first..last) {
                val (row, x) = locate(rows, linked.first)
                val (endRow, endX) = locate(rows, linked.second)
                if (row == endRow && row in firstRow..lastRow) {
                    val top = row * lh - scrollY
                    paint.color = (plain.foreground ?: palette.foreground).toArgb()
                    val y = top + faces.baseline + 1.5f * density
                    skia.drawRect(org.jetbrains.skia.Rect.makeLTRB(x, y, endX, y + max(1f, floor(density))), paint)
                }
            }
            // Active IME composing underline (mobile soft keyboard / CJK composition).
            val composing = imeBridge?.composingRange
            if (composing != null && composing.first < composing.second) {
                paint.color = (plain.foreground ?: palette.foreground).copy(alpha = 0.72f).toArgb()
                val startLine = max(first, composing.first.line)
                val endLine = min(last, composing.second.line)
                for (cLine in startLine..endLine) {
                    if (rows.hidden(cLine)) continue
                    val colA = if (cLine == composing.first.line) composing.first.column else 0
                    val colB = if (cLine == composing.second.line) composing.second.column else buffer.lineLength(cLine)
                    if (colB <= colA) continue
                    val (rowA, xA) = locate(rows, Place(cLine, colA))
                    val (rowB, xB) = locate(rows, Place(cLine, colB))
                    if (rowA == rowB && rowA in firstRow..lastRow) {
                        val y = rowA * lh - scrollY + faces.baseline + 1.5f * density
                        skia.drawRect(org.jetbrains.skia.Rect.makeLTRB(xA, y, xB, y + max(1f, 1.5f * density)), paint)
                    }
                }
            }
            // Carets, over everything.
            if (caretShown) {
                paint.color = palette.caret.toArgb()
                for (selection in selections) {
                    val caret = selection.caret
                    if (caret.line < first || caret.line > last) continue
                    val (row, x) = locate(rows, caret)
                    if (row < firstRow || row > lastRow) continue
                    val top = row * lh - scrollY
                    skia.drawRect(org.jetbrains.skia.Rect.makeLTRB(floor(x), top, floor(x) + max(1f, floor(2f * density)), top + lh), paint)
                }
            }
            skia.restore()
            drawGutter(skia, rows, firstRow, lastRow, scrollY, caretLines, marksByLine, palette, focused)
            drawScrollbar(skia, rows, palette)
            // Mobile touch teardrop handles (drawn unclipped over code/gutter edge for clear grabbing), of places in sight.
            if (showSelectionHandles && focused) {
                val primary = editor.primary
                val handleColour = palette.caret
                if (primary.empty) {
                    val rect = caretRect(primary.caret)
                    if (handleShown(rect)) {
                        CodeTouchUi.drawHandle(skia, paint, strokePaint, TouchHandle.CARET, rect.left + density, rect.bottom, density, handleColour)
                    }
                } else {
                    val sRect = caretRect(primary.start)
                    if (handleShown(sRect)) {
                        CodeTouchUi.drawHandle(skia, paint, strokePaint, TouchHandle.START, sRect.left, sRect.bottom, density, handleColour)
                    }
                    val eRect = caretRect(primary.end)
                    if (handleShown(eRect)) {
                        CodeTouchUi.drawHandle(skia, paint, strokePaint, TouchHandle.END, eRect.left, eRect.bottom, density, handleColour)
                    }
                }
            }
            // Android-style magnifying-glass loupe while dragging a handle or long-press-dragging the cursor.
            val loupe = loupePoint
            if (loupe != null) {
                CodeTouchUi.drawLoupe(
                    skia = skia,
                    paint = paint,
                    strokePaint = strokePaint,
                    focusPoint = loupe,
                    viewWidth = size.width,
                    viewHeight = size.height,
                    density = density,
                    background = background,
                    border = palette.caret,
                ) {
                    val focusRow = floor((loupe.y + scrollY) / lh).toInt().coerceIn(0, rows.total - 1)
                    val lFirstRow = max(firstRow, focusRow - 2)
                    val lLastRow = min(lastRow, focusRow + 2)
                    val lFirst = rows.lineAt(lFirstRow)
                    val lLast = rows.lineAt(lLastRow)
                    for (line in lFirst..lLast) {
                        if (rows.hidden(line)) continue
                        if (folding.folded(line) != null) continue
                        val laid = laid(line)
                        val length = buffer.lineLength(line)
                        val breaks = rows.breaks(line)
                        val segments = breaks.size + 1
                        val lineRow = rows.rowOf(line)
                        for (segment in max(0, lFirstRow - lineRow)..min(segments - 1, lLastRow - lineRow)) {
                            val row = lineRow + segment
                            val top = row * lh - scrollY
                            val from = Rows.segmentStart(breaks, segment)
                            val to = Rows.segmentEnd(breaks, segment, length)
                            val shift = rowShift(rows, line, segment, from, laid)
                            drawRow(skia, line, segment, segment == segments - 1, laid, top, shift, from, to, selections, caretLines, bracket, marksByLine, found, plain, palette, size.width, guides = false)
                        }
                    }
                    paint.color = palette.caret.toArgb()
                    val caret = editor.primary.caret
                    val (cRow, cX) = locate(rows, caret)
                    val cTop = cRow * lh - scrollY
                    skia.drawRect(org.jetbrains.skia.Rect.makeLTRB(floor(cX), cTop, floor(cX) + max(1f, floor(2f * density)), cTop + lh), paint)
                }
            }
        }
    }

    /**
     * One row: line [line]'s columns [from] to [to], its text drawn from [shift]. A wrapped line's rows each show their
     * part, clipped to it; its last row what follows the text, a selection's reach and what compilers say.
     */
    private fun drawRow(
        skia: org.jetbrains.skia.Canvas, line: Int, segment: Int, lastSegment: Boolean, laid: LaidLine, top: Float, shift: Float,
        from: Int, to: Int, selections: List<Selection>, caretLines: Set<Int>, bracket: List<Place>?,
        marksByLine: Map<Int, List<CodeMark>>, found: Map<Int, List<Triple<Place, Place, Boolean>>>?, plain: TokenStyle, palette: EditorPalette, width: Float,
        guides: Boolean = true,
    ) {
        val lh = lineHeight
        val gutter = gutterWidth
        val buffer = editor.buffer
        // The caret's line, lit across the whole width, every row of it.
        if (line in caretLines) {
            fill(skia, palette.caretRow, gutter, top, width, top + lh)
            // A box round the line, two pixels wide, where the theme draws one, as VS Code does.
            palette.caretRowBorder?.let { stroke(skia, it, gutter + density, top + density, width - density, top + lh - density, 2f) }
        }
        // A wrapped row shows its own part of the line only; unwrapped lines skip the extra Skia save/restore.
        val clipRow = !lastSegment || segment > 0
        if (clipRow) {
            skia.save()
            skia.clipRect(org.jetbrains.skia.Rect.makeLTRB(shift + laid.xStart(from) - 1f, top, if (lastSegment) width else shift + laid.xStart(to), top + lh))
        }
        // Each span's own background, under its text; on the caret's line of text coloured by keys, as IntelliJ colours
        // it, only what marks give, the line's colour lying over what the lexer gave.
        val caretRow = line in caretLines && editor.colouredByKeys
        // Runs side by side in one colour are filled as one, so no seam shows where their edges meet between pixels.
        var spanColour: Color? = null
        var spanStart = 0f
        var spanEnd = 0f
        // From the first span reaching the gutter to the last before the view's edge: a long line has many.
        for (k in laid.runFrom(gutter - shift) until laid.runs.size) {
            val run = laid.runs[k]
            if (shift + run.x > width) break
            if (run.firstToken < 0) {
                val bg = if (caretRow) theme.backgroundOnCaretRow(run.key) else run.style.background
                val x0 = run.x
                val x1 = x0 + run.width
                if (bg != null && bg == spanColour && kotlin.math.abs(x0 - spanEnd) < 0.01f) {
                    spanEnd = x1
                } else {
                    spanColour?.let { fill(skia, it, shift + spanStart, top, shift + spanEnd, top + lh) }
                    spanColour = bg
                    spanStart = x0
                    spanEnd = x1
                }
            } else {
                laid.parts(run) { start, end, key ->
                    val bg = if (caretRow) theme.backgroundOnCaretRow(key) else laid.styleOf(key).background
                    val x0 = laid.xIn(run, start)
                    val x1 = laid.xIn(run, end)
                    if (bg != null && bg == spanColour && kotlin.math.abs(x0 - spanEnd) < 0.01f) {
                        spanEnd = x1
                    } else {
                        spanColour?.let { fill(skia, it, shift + spanStart, top, shift + spanEnd, top + lh) }
                        spanColour = bg
                        spanStart = x0
                        spanEnd = x1
                    }
                }
            }
        }
        spanColour?.let { fill(skia, it, shift + spanStart, top, shift + spanEnd, top + lh) }
        if (clipRow) skia.restore()
        // Selections, over the spans' backgrounds, as IntelliJ's selection lies over its highlighters: to the end of the
        // text on each row they cross, and a little beyond where they go on.
        for (selection in selections) {
            if (selection.empty || line < selection.start.line || line > selection.end.line) continue
            val a = if (line == selection.start.line) max(selection.start.column, from) else from
            val b = if (line == selection.end.line) min(selection.end.column, to) else to
            if (b < a || (line == selection.end.line && selection.end.column < from)) continue
            val past = line != selection.end.line && lastSegment
            val x1 = if (past) laid.x(to) + faces.cell * 0.5f else laid.x(b)
            fill(skia, palette.selection, shift + laid.x(a), top, shift + x1, top + lh)
        }
        found?.get(line)?.let { matches -> drawFound(skia, line, matches, laid, top, shift, from, to, palette) }
        // The uses of the name at the caret, where the theme's keys do not mark them (a grammar colours the text).
        editor.uses?.takeIf { it.revision == editor.revision && !editor.colouredByKeys }?.on(editor.buffer, line, line)?.let { uses ->
            for ((start, end, _) in uses) {
                val a = if (start.line == line) max(start.column, from) else from
                val b = if (end.line == line) min(end.column, to) else to
                if (b > a) fill(skia, palette.wordHighlight, shift + laid.x(a), top, shift + laid.x(b), top + lineHeight)
            }
        }
        if (guides) indentGuides(skia, line, top, textLeft - editor.scrollX, palette)
        if (clipRow) {
            skia.save()
            skia.clipRect(org.jetbrains.skia.Rect.makeLTRB(shift + laid.xStart(from) - 1f, top, if (lastSegment) width else shift + laid.xStart(to), top + lh))
        }
        if (bracket != null) for (place in bracket) if (place.line == line && place.column in from until max(from + 1, to)) {
            val x0 = shift + laid.x(place.column)
            val x1 = shift + laid.x(place.column + 1)
            fill(skia, palette.matchedBracket, x0, top, x1, top + lh)
            palette.matchedBracketBorder?.let { stroke(skia, it, x0 + 0.5f, top + 0.5f, x1 - 0.5f, top + lh - 0.5f, 1f) }
        }
        // The text, span by span.
        val baseline = top + faces.baseline
        for (k in laid.runFrom(gutter - shift) until laid.runs.size) {
            val run = laid.runs[k]
            val x = shift + run.x
            if (x > width) break
            val shaped = run.shaped ?: continue
            if (x + run.width < gutter) continue
            val colour = run.style.foreground ?: plain.foreground ?: palette.foreground
            if (run.hint) {
                // A hint: its name dimmed on a faint chip, in no column of the text.
                val chip = org.jetbrains.skia.RRect.makeLTRB(x, top + lh * 0.12f, x + run.width, top + lh * 0.88f, faces.cell * 0.3f)
                paint.color = colour.copy(alpha = 0.10f).toArgb()
                skia.drawRRect(chip, paint)
                paint.color = colour.copy(alpha = 0.62f).toArgb()
                shaped.blob?.let { skia.drawTextBlob(it, x + run.inset, baseline, paint) }
                continue
            }
            if (run.firstToken < 0) {
                paint.color = colour.toArgb()
                shaped.blob?.let { skia.drawTextBlob(it, x, baseline, paint) }
                for ((effect, effectColour) in run.style.effects) drawEffect(skia, effect, effectColour ?: colour, x, x + run.width, top, baseline)
                continue
            }
            // A long line's piece of several spans: shaped as one, each span's glyphs kept apart ([ShapedText.parts]) and
            // drawn in its colour, as each span of a short line is.
            val parts = laid.coloured(run)?.parts ?: continue
            var part = 0
            laid.parts(run) { start, end, key ->
                val partStyle = laid.styleOf(key)
                val partColour = partStyle.foreground ?: plain.foreground ?: palette.foreground
                parts.getOrNull(part++)?.let { blob ->
                    paint.color = partColour.toArgb()
                    skia.drawTextBlob(blob, x, baseline, paint)
                }
                for ((effect, effectColour) in partStyle.effects) drawEffect(skia, effect, effectColour ?: partColour, shift + laid.xIn(run, start), shift + laid.xIn(run, end), top, baseline)
            }
        }
        if (clipRow) skia.restore()
        // What compilers say, underlined where it is; what it says shows as the pointer rests on it.
        marksByLine[line]?.let { said ->
            for (mark in said) {
                if (!mark.underlined || paintedByKey(mark)) continue
                val endColumn = if (mark.end.line == line) mark.end.column else buffer.lineLength(line)
                val a = max(mark.start.column, from)
                val b = min(endColumn, to)
                if (b < a && !(lastSegment && a == b)) continue
                val x0 = shift + laid.x(a)
                val x1 = max(x0 + faces.cell, shift + laid.x(b))
                squiggle(skia, if (mark.error) palette.error else palette.warning, x0, x1, baseline + 2.5f * density)
            }
        }
    }

    private fun drawGutter(skia: org.jetbrains.skia.Canvas, rows: Rows, firstRow: Int, lastRow: Int, scrollY: Float, caretLines: Set<Int>, marksByLine: Map<Int, List<CodeMark>>, palette: EditorPalette, focused: Boolean) {
        val gutter = gutterWidth
        fill(skia, palette.gutter, 0f, 0f, gutter, viewHeight)
        val lh = lineHeight
        val right = gutter - GUTTER_GAP * density - GUTTER_ICONS * density
        // The light bulb, where the caret's line has actions, in the lane between the numbers and the code.
        bulb?.let { shown ->
            val row = rows.rowOf(shown.line)
            if (row in firstRow..lastRow) {
                val size = BULB * density
                val left = right + (GUTTER_ICONS * density - size) / 2
                val top = row * lh - scrollY + (lh - size) / 2
                BulbIcons.draw(skia, shown.kind, palette.background.luminance() < 0.5f, left, top, size)
            }
        }
        drawFoldMarkers(skia, rows, firstRow, lastRow, scrollY, palette)
        // A line's number on its first row only, as wrapped lines show theirs; lines folded away show none.
        for (line in rows.lineAt(firstRow)..rows.lineAt(lastRow)) {
            if (rows.hidden(line)) continue
            val row = rows.rowOf(line)
            if (row < firstRow) continue
            val top = row * lh - scrollY
            val number = plainLine((line + 1).toString())
            paint.color = (if (line in caretLines) palette.lineNumberCaret else palette.lineNumber).toArgb()
            number.runs.firstOrNull()?.shaped?.blob?.let { skia.drawTextBlob(it, right - number.width, top + faces.baseline, paint) }
        }
    }

    /** The vertical scrollbar, with a tick for each mark, drawn over the code's right edge ([ScrollLane]). */
    private fun drawScrollbar(skia: org.jetbrains.skia.Canvas, rows: Rows, palette: EditorPalette) {
        val total = scrollTotal()
        if (total <= viewHeight) return
        val (y, thumb) = thumb()
        ScrollLane.drawThumb(skia, paint, viewWidth, y, thumb, density, palette, thumbLit)
        // Under the problems' ticks, as IntelliJ's error stripe lays the uses of the name at the caret under them.
        val document = total - viewHeight + lineHeight
        for (stripe in stripes) {
            val colour = theme.style(stripe.key).stripe ?: continue
            ScrollLane.drawTick(skia, paint, viewWidth, ScrollLane.tickTop((topRoom + rows.rowOf(stripe.line) * lineHeight) / document, viewHeight, density), density, colour)
        }
        // The find bar's matches, under the problems' ticks: one tick a pixel row, however many matches stand there.
        val track = viewHeight - 2f * density
        val lineCount = editor.buffer.lineCount
        editor.found?.takeIf { it.revision == editor.revision }?.let { found ->
            val buffer = editor.buffer
            val starts = found.starts
            var drawn = Int.MIN_VALUE
            var i = 0
            while (i < starts.size) {
                val line = buffer.placeOf(starts[i]).line
                val row = rows.rowOf(line)
                val top = ScrollLane.tickTop((topRoom + row * lineHeight) / document, viewHeight, density)
                val px = top.toInt()
                if (px != drawn) {
                    drawn = px
                    ScrollLane.drawTick(skia, paint, viewWidth, top, density, palette.searchMatchStripe)
                }
                val nextLine = nextTickLine(px, row, line, document, track, rows, lineCount)
                if (nextLine < 0) break
                val nextOffset = buffer.offsetOf(Place(nextLine, 0))
                i++
                if (i < starts.size && starts[i] < nextOffset) i = lowerBound(starts, i, nextOffset)
            }
        }
        val anyErrors = marksHaveErrors()
        var drawnWarning = Int.MIN_VALUE
        var drawnError = Int.MIN_VALUE
        marks.forEachStarting { line, mark ->
            val row = rows.rowOf(line)
            val top = ScrollLane.tickTop((topRoom + row * lineHeight) / document, viewHeight, density)
            val px = top.toInt()
            if (mark.error) {
                if (px != drawnError) {
                    drawnError = px
                    ScrollLane.drawTick(skia, paint, viewWidth, top, density, palette.error)
                }
                val nextLine = nextTickLine(px, row, line, document, track, rows, lineCount)
                if (nextLine < 0) Int.MAX_VALUE else nextLine
            } else {
                if (px != drawnWarning && px != drawnError) {
                    drawnWarning = px
                    ScrollLane.drawTick(skia, paint, viewWidth, top, density, palette.warning)
                }
                if (!anyErrors) {
                    val nextLine = nextTickLine(px, row, line, document, track, rows, lineCount)
                    if (nextLine < 0) Int.MAX_VALUE else nextLine
                } else line
            }
        }
    }

    /**
     * The earliest line strictly after [line] whose scrollbar tick can fall on pixel row `px + 1` or below (after [row],
     * whose tick was on pixel row [px]); `-1` if no later line exists.
     */
    private fun nextTickLine(px: Int, row: Int, line: Int, document: Float, track: Float, rows: Rows, lineCount: Int): Int {
        if (track <= 0f) return -1
        val nextTop = (px + 1).toFloat()
        val targetRow = floor((nextTop / track * document - topRoom) / lineHeight).toInt()
        val nextRow = max(row + 1, targetRow - 1)
        if (nextRow >= rows.total) return -1
        val nextLine = max(line + 1, rows.lineAt(nextRow))
        return if (nextLine < lineCount) nextLine else -1
    }

    private fun lowerBound(sorted: IntArray, from: Int, target: Int): Int {
        var low = from
        var high = sorted.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (sorted[mid] < target) low = mid + 1 else high = mid
        }
        return low
    }

    /**
     * Thin lines down each indent level a line's code stands in, at each level's column, as VS Code and JetBrains IDEs
     * draw them; a blank line takes the levels of the code round it.
     */
    private fun indentGuides(skia: org.jetbrains.skia.Canvas, line: Int, top: Float, x0: Float, palette: EditorPalette) {
        val levels = indentLevels(line)
        if (levels <= 0) return
        paint.color = palette.indentGuide.toArgb()
        val step = faces.cell * editor.indentSize
        for (level in 0 until levels) {
            val x = floor(x0 + level * step)
            skia.drawRect(org.jetbrains.skia.Rect.makeLTRB(x, top, x + max(1f, floor(density)), top + lineHeight), paint)
        }
    }

    /** How many whole indents line [line]'s code stands in. */
    private fun indentLevels(line: Int): Int {
        val buffer = editor.buffer
        val size = editor.indentSize
        val own = leadingIndentLevels(buffer.line(line), size)
        if (own >= 0) return own
        // A blank line takes the shallower of the code above and below it, looking a little way each side.
        var above = 0
        var below = 0
        for (i in line - 1 downTo max(0, line - 40)) {
            val v = leadingIndentLevels(buffer.line(i), size)
            if (v >= 0) { above = v; break }
        }
        for (i in line + 1..min(buffer.lineCount - 1, line + 40)) {
            val v = leadingIndentLevels(buffer.line(i), size)
            if (v >= 0) { below = v; break }
        }
        return min(above, below)
    }

    /** Whole indents before the first non-blank char of [text], or `-1` if [text] is blank; zero allocations. */
    private fun leadingIndentLevels(text: String, indentSize: Int): Int {
        var visual = 0
        var i = 0
        val n = text.length
        while (i < n) {
            when (text[i]) {
                ' ' -> visual++
                '\t' -> visual = (visual / CodeActions.TAB_SIZE + 1) * CodeActions.TAB_SIZE
                else -> {
                    var j = i
                    while (j < n && text[j].isWhitespace()) j++
                    return if (j == n) -1 else visual / indentSize
                }
            }
            i++
        }
        return -1
    }

    /** Where line [line]'s visions are drawn across its vision row: each with its x and width, in order. */
    private inline fun visionSpans(line: Int, each: (CodeVision, LaidLine, Float) -> Unit) {
        val shown = visions.startingOn(line).ifEmpty { return }
        var x = textLeft - editor.scrollX + laid(line).x(shown.first().place.column.coerceAtMost(editor.buffer.lineLength(line)))
        for (vision in shown) {
            val text = plainLine(vision.text)
            each(vision, text, x)
            x += text.width + faces.cell * VISION_GAP
        }
    }

    /** The vision at [point], on its row above its line, if one is. */
    fun visionAt(point: Offset): CodeVision? {
        if (visions.size == 0) return null
        val rows = rows()
        val row = floor((point.y + rowsFrom) / lineHeight).toInt()
        if (row < 0 || row >= rows.total) return null
        val line = rows.lineAt(row)
        if (rows.above(line) == 0 || rows.rowOf(line) - 1 != row) return null
        visionSpans(line) { vision, text, x -> if (point.x >= x && point.x < x + text.width) return vision }
        return null
    }

    /**
     * Line [line]'s visions on its row above it, from [top]: dimmed, as IntelliJ draws its code vision, the one the
     * pointer is on underlined as a link. The indent guides go on through the row.
     */
    private fun drawVisions(skia: org.jetbrains.skia.Canvas, line: Int, top: Float, plain: TokenStyle, palette: EditorPalette) {
        indentGuides(skia, line, top, textLeft - editor.scrollX, palette)
        val colour = plain.foreground ?: palette.foreground
        val hovered = hoveredVision
        visionSpans(line) { vision, text, x ->
            val on = vision == hovered
            paint.color = colour.copy(alpha = if (on) 0.9f else VISION_ALPHA).toArgb()
            text.runs.firstOrNull()?.shaped?.blob?.let { skia.drawTextBlob(it, x, top + faces.baseline, paint) }
            if (on) skia.drawRect(org.jetbrains.skia.Rect.makeLTRB(x, top + faces.baseline + 1.5f * density, x + text.width, top + faces.baseline + 1.5f * density + max(1f, floor(density))), paint)
        }
    }

    /** [text] shaped plain, as line numbers and messages are, kept among the layouts. */
    private fun plainLine(text: String): LaidLine =
        layouts.find(text, NO_TOKENS) ?: layouts.get(text, NO_TOKENS) { LaidLine.lay(text, NO_TOKENS, faces, theme::style, TokenStyle.PLAIN) }

    // The brackets matched for the text and caret as they last stood: worked out once, not each frame.
    private var bracketsRevision = -1L
    private var bracketsLine = -1
    private var bracketsColumn = -1
    private var bracketsReadings = -1
    private var brackets: List<Place>? = null

    private fun matchingBrackets(caret: Place): List<Place>? {
        val rev = editor.revision
        if (bracketsRevision != rev || bracketsLine != caret.line || bracketsColumn != caret.column || bracketsReadings != readings) {
            brackets = findBrackets(caret)
            bracketsRevision = rev
            bracketsLine = caret.line
            bracketsColumn = caret.column
            bracketsReadings = readings
        }
        return brackets
    }

    /** The bracket at or just before the caret and the one it pairs with, outside strings and comments; null for none. */
    private fun findBrackets(caret: Place): List<Place>? {
        val buffer = editor.buffer
        val pairs = editor.language.brackets
        if (pairs.isEmpty()) return null
        val line = buffer.line(caret.line)
        val rightCol = caret.column
        val leftCol = caret.column - 1
        val rightIsPair = rightCol in line.indices && line[rightCol] in pairs
        val leftIsPair = leftCol in line.indices && line[leftCol] in pairs
        if (!rightIsPair && !leftIsPair) return null
        val caretTokens = editor.highlighter.lexedTokens(caret.line)
        val at = when {
            rightIsPair && inCode(caretTokens, rightCol) -> rightCol
            leftIsPair && inCode(caretTokens, leftCol) -> leftCol
            else -> return null
        }
        val c = line[at]
        val index = pairs.indexOf(c)
        val forward = index % 2 == 0
        val open = pairs[index - index % 2]
        val close = pairs[index - index % 2 + 1]
        var depth = 0
        var l = caret.line
        var col = at
        var scanned = 0
        var charsScanned = 0
        while (l in 0 until buffer.lineCount && scanned < BRACKET_LINES && charsScanned < BRACKET_CHARS) {
            val text = buffer.line(l)
            var tokens: IntArray? = if (l == caret.line) caretTokens else null
            while (col in text.indices && charsScanned < BRACKET_CHARS) {
                val ch = text[col]
                if (ch == open || ch == close) {
                    val lineTokens = tokens ?: editor.highlighter.lexedTokens(l).also { tokens = it }
                    if (inCode(lineTokens, col)) {
                        depth += if (ch == (if (forward) open else close)) 1 else -1
                        if (depth == 0) return listOf(Place(caret.line, at), Place(l, col))
                    }
                }
                col += if (forward) 1 else -1
                charsScanned++
            }
            l += if (forward) 1 else -1
            scanned++
            if (l in 0 until buffer.lineCount) col = if (forward) 0 else buffer.lineLength(l) - 1
        }
        return null
    }

    /** Whether column [column] is code, not a string's or a comment's, binary-searched in a line's sorted [tokens]. */
    private fun inCode(tokens: IntArray, column: Int): Boolean {
        var lo = 0
        var hi = tokens.size / 3 - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val i = mid * 3
            val start = tokens[i]
            if (column < start) {
                hi = mid - 1
            } else if (column >= tokens[i + 1]) {
                lo = mid + 1
            } else {
                return !quiet(tokens[i + 2])
            }
        }
        return true
    }

    private fun quiet(id: Int): Boolean = CodeSpans.quiet(editor, id)

    /**
     * A folded row, over the rows its text wraps to (from [row]): its caret's rows lit, each once; each piece of text
     * drawn as a wrapped row's part is, from where the last ended; each fold's placeholder between, as IntelliJ draws it
     * (`FOLDED_TEXT_ATTRIBUTES` in a box of `FOLDED_TEXT_BORDER_COLOR`), lit as selected where a selection holds the
     * whole fold.
     */
    private fun drawFolded(
        skia: org.jetbrains.skia.Canvas, folded: FoldedRow, row: Int, firstRow: Int, lastRow: Int, selections: List<Selection>, caretLines: Set<Int>, bracket: List<Place>?,
        marksByLine: Map<Int, List<CodeMark>>, found: Map<Int, List<Triple<Place, Place, Boolean>>>?, plain: TokenStyle, palette: EditorPalette, width: Float,
    ) {
        val lh = lineHeight
        fun top(segment: Int) = (row + segment) * lh - rowsFrom
        if (caretLines.any { it in folded.line..folded.lastLine }) for (segment in 0..folded.breaks.size) {
            if (row + segment !in firstRow..lastRow) continue
            val top = top(segment)
            fill(skia, palette.caretRow, gutterWidth, top, width, top + lh)
            palette.caretRowBorder?.let { stroke(skia, it, gutterWidth + density, top + density, width - density, top + lh - density, 2f) }
        }
        var spans = spansOf(folded)
        // What of a long line shows is shaped first, and the spans placed again where that moved them.
        var moved = false
        for (span in spans) if (span.fold == null && row + span.segment in firstRow..lastRow && laid(span.line).showingColumns(span.from, span.to)) moved = true
        if (moved) spans = spansOf(folded)
        for ((index, span) in spans.withIndex()) {
            if (row + span.segment !in firstRow..lastRow) continue
            val top = top(span.segment)
            val fold = span.fold
            if (fold == null) {
                val laid = laid(span.line)
                // The last span of the last piece draws what a line's end draws; a span ending a row draws as a wrapped row's part does.
                val last = index == spans.lastIndex
                drawRow(skia, span.line, 1, last, laid, top, span.x - laid.x(span.from), span.from, span.to, selections, emptySet(), bracket, marksByLine, found, plain, palette, width, guides = index == 0)
            } else {
                val selected = selections.any { !it.empty && it.start <= fold.start && fold.end <= it.end }
                drawPlaceholder(skia, fold, span.x, top, selected, palette)
            }
        }
    }

    private fun placeholderWidth(fold: Fold): Float = plainLine(fold.placeholder).width

    private fun drawPlaceholder(skia: org.jetbrains.skia.Canvas, fold: Fold, x: Float, top: Float, selected: Boolean, palette: EditorPalette) {
        val text = plainLine(fold.placeholder)
        val inset = density
        val box = org.jetbrains.skia.RRect.makeLTRB(x, top + inset, x + text.width, top + lineHeight - inset, 2f * density)
        val background = if (selected) palette.selection else palette.foldedBackground
        background?.let {
            paint.color = it.toArgb()
            skia.drawRRect(box, paint)
        }
        palette.foldedBorder?.let {
            strokePaint.color = it.toArgb()
            strokePaint.strokeWidth = density
            strokePaint.pathEffect = null
            skia.drawRRect(box, strokePaint)
        }
        paint.color = palette.foldedForeground.toArgb()
        text.runs.firstOrNull()?.shaped?.blob?.let { skia.drawTextBlob(it, x, top + faces.baseline, paint) }
    }

    /**
     * The fold whose marker is on the gutter's row at [y]: a collapsed one's at its row, and while the pointer is over the
     * gutter, an expanded one's at its first line or its last.
     */
    private fun markerAt(y: Float): Fold? {
        val rows = rows()
        val row = floor((y + rowsFrom) / lineHeight).toInt()
        val line = rows.lineAt(row.coerceIn(0, rows.total - 1))
        if (rows.rowOf(line) != row) return null
        val starting = editor.folds.startingOn(line, line)
        return starting.firstOrNull { it.collapsed }
            ?: starting.firstOrNull { !it.collapsed }
            ?: editor.folds.endingOn(line, line).lastOrNull { !it.collapsed && !rows.hidden(it.start.line) }
    }

    /**
     * The folds' markers in the gutter, as IntelliJ's new UI draws them (its `expui/gutter` chevrons): a collapsed fold's
     * at its row always; an expanded one's at its first and last lines while the pointer is over the gutter.
     */
    private fun drawFoldMarkers(skia: org.jetbrains.skia.Canvas, rows: Rows, firstRow: Int, lastRow: Int, scrollY: Float, palette: EditorPalette) {
        if (editor.folds.all.isEmpty()) return
        val lh = lineHeight
        val size = 9f * density
        val left = gutterWidth - GUTTER_GAP * density + (GUTTER_GAP * density - size) / 2
        strokePaint.color = (if (palette.background.luminance() < 0.5f) Color(0xFF6F737A) else Color(0xFF818594)).toArgb()
        strokePaint.strokeWidth = density
        strokePaint.pathEffect = null
        ensureSkiaCache()
        val drawn = HashSet<Int>()
        fun chevron(row: Int, path: org.jetbrains.skia.Path) {
            if (row !in firstRow..lastRow || !drawn.add(row)) return
            val top = row * lh - scrollY + (lh - size) / 2
            skia.save()
            skia.translate(left, top)
            skia.drawPath(path, strokePaint)
            skia.restore()
        }
        // Only the folds starting or ending on the lines in sight: a big file holds tens of thousands.
        val firstLine = rows.lineAt(firstRow.coerceIn(0, max(0, rows.total - 1)))
        val lastLine = rows.lineAt(lastRow.coerceIn(0, max(0, rows.total - 1)))
        val hover = gutterHover
        // Where the pointer is over the gutter, the ends of those starting above the view, then each in sight in order.
        if (hover) for (fold in editor.folds.endingOn(firstLine, lastLine)) {
            if (fold.collapsed || fold.start.line >= firstLine || rows.hidden(fold.start.line) || rows.hidden(fold.end.line)) continue
            chevron(rows.rowOf(fold.end.line), foldBottomPath!!)
        }
        for (fold in editor.folds.startingOn(firstLine, lastLine)) {
            if (rows.hidden(fold.start.line)) continue
            val start = rows.rowOf(fold.start.line)
            if (fold.collapsed) chevron(start, unfoldPath!!)
            else if (hover) {
                chevron(start, foldPath!!)
                if (!rows.hidden(fold.end.line)) chevron(rows.rowOf(fold.end.line), foldBottomPath!!)
            }
        }
    }

    /**
     * The find bar's [matches] on [line]'s row from [from] to [to]: their backgrounds and borders where the theme does
     * not mark them by keys (VS Code's decorations, the current one over its selection), and the current one's box.
     */
    private fun drawFound(
        skia: org.jetbrains.skia.Canvas, line: Int, matches: List<Triple<Place, Place, Boolean>>, laid: LaidLine, top: Float, shift: Float,
        from: Int, to: Int, palette: EditorPalette,
    ) {
        val lh = lineHeight
        // Marked by keys where the theme styles found text; else (VS Code's, or a scheme without the style) painted here.
        val byKeys = editor.colouredByKeys && theme.style(FoundMatches.SEARCH_RESULT).background != null
        for ((start, end, current) in matches) {
            val a = if (start.line == line) max(start.column, from) else from
            val b = if (end.line == line) min(end.column, to) else to
            if (b < a || (start.line == line && start.column > to) || (end.line == line && end.column < from)) continue
            val x0 = shift + laid.x(a)
            // An empty match shows as a line a pixel wide, as IntelliJ boxes an empty range.
            val x1 = max(x0 + density, shift + laid.x(b))
            if (!byKeys) fill(skia, if (current) palette.searchMatchCurrent else palette.searchMatch, x0, top, x1, top + lh)
            val border = if (current) palette.searchMatchCurrentBorder else if (!byKeys) palette.searchMatchBorder else null
            border?.let { stroke(skia, it, x0 + 0.5f * density, top + 0.5f * density, x1 - 0.5f * density, top + lh - 0.5f * density, 1f) }
        }
    }

    private fun fill(skia: org.jetbrains.skia.Canvas, colour: Color, l: Float, t: Float, r: Float, b: Float) {
        if (r <= l || colour.alpha == 0f) return
        paint.color = colour.toArgb()
        skia.drawRect(org.jetbrains.skia.Rect.makeLTRB(l, t, r, b), paint)
    }

    private fun stroke(skia: org.jetbrains.skia.Canvas, colour: Color, l: Float, t: Float, r: Float, b: Float, width: Float) {
        strokePaint.color = colour.toArgb()
        strokePaint.strokeWidth = width * density
        strokePaint.pathEffect = null
        skia.drawRect(org.jetbrains.skia.Rect.makeLTRB(l, t, r, b), strokePaint)
    }

    private fun drawEffect(skia: org.jetbrains.skia.Canvas, effect: TextEffect, colour: Color, x0: Float, x1: Float, top: Float, baseline: Float) {
        val under = baseline + max(1f, faces.descent * 0.5f)
        when (effect) {
            TextEffect.UNDERLINE -> fill(skia, colour, x0, under, x1, under + max(1f, density))
            TextEffect.BOLD_UNDERLINE -> fill(skia, colour, x0, under, x1, under + 2f * density)
            TextEffect.WAVE -> squiggle(skia, colour, x0, x1, under + density)
            TextEffect.STRIKEOUT -> {
                val middle = baseline - faces.ascent * 0.3f
                fill(skia, colour, x0, middle, x1, middle + max(1f, density))
            }
            TextEffect.BOX, TextEffect.ROUNDED_BOX -> stroke(skia, colour, x0, top + 0.5f, x1, top + lineHeight - 0.5f, 1f)
            TextEffect.BOLD_DOTTED -> {
                ensureSkiaCache()
                strokePaint.color = colour.toArgb()
                strokePaint.strokeWidth = 2f * density
                strokePaint.pathEffect = dottedEffect
                skia.drawLine(x0, under + density, x1, under + density, strokePaint)
                strokePaint.pathEffect = null
            }
        }
    }

    private fun squiggle(skia: org.jetbrains.skia.Canvas, colour: Color, x0: Float, x1: Float, y: Float) {
        val step = 2f * density
        val builder = org.jetbrains.skia.PathBuilder()
        builder.moveTo(x0, y)
        var x = x0
        var up = true
        while (x < x1) {
            val next = min(x + step, x1)
            builder.lineTo(next, if (up) y - step * 0.75f else y)
            x = next
            up = !up
        }
        strokePaint.color = colour.toArgb()
        strokePaint.strokeWidth = max(1f, density)
        strokePaint.pathEffect = null
        builder.detach().let { path -> try { skia.drawPath(path, strokePaint) } finally { path.close() } }
        builder.close()
    }

    companion object {
        private val NO_TOKENS = IntArray(0)
        private val NO_HINTS = emptyList<LineHint>()

        /** How many lines a bracket's pair is looked for across, each way. */
        const val BRACKET_LINES = 2_000

        /** How many characters a bracket's pair is looked for across on ultra-long lines. */
        const val BRACKET_CHARS = 500_000

        /** How wide the gutter is for line numbers of up to [GUTTER_DIGITS] digits, wider where a large letter needs it. */
        const val GUTTER = 56f
        const val GUTTER_DIGITS = 3

        /** The least room before the line numbers. */
        const val GUTTER_LEAD = 4f

        /** How long the text stays unchanged before its fold regions are found again. */
        const val FOLD_PAUSE_MILLIS = 300L

        // IntelliJ's fold markers (expui/gutter fold, foldBottom, unfold: 9 by 9), as stroked points.
        val FOLD = floatArrayOf(8f, 2.75f, 4.5f, 6.25f, 1f, 2.75f)
        val FOLD_BOTTOM = floatArrayOf(8f, 6.25f, 4.5f, 2.75f, 1f, 6.25f)
        val UNFOLD = floatArrayOf(3f, 8f, 6.5f, 4.5f, 3f, 1f)
        const val GUTTER_GAP = 10f
        /** The lane for the light bulb, between the line numbers and the code, and the bulb's size, in dp. */
        const val GUTTER_ICONS = 18f
        const val BULB = 14f
        const val TEXT_INSET = 8f
        const val SCROLLBAR = ScrollLane.WIDTH

        /** How far a press on the scrollbar may move and still be a click. */
        private const val CLICK_SLOP = 3f

        /** The cells between visions on one row, and how far they are dimmed: as IntelliJ's code vision entries. */
        const val VISION_GAP = 2f
        const val VISION_ALPHA = 0.55f
    }
}

/**
 * Each line's hints, as a layout and the wrapped rows take them, read from [hints] where they now stand: a line's own,
 * found by a search, or a step on from the line asked for before, as a pass over the lines asks.
 */
private class HintLines(private val hints: Anchored<CodeHint>) : AbstractMap<Int, List<LineHint>>() {
    override fun get(key: Int): List<LineHint>? = hints.startingOn(key).takeIf { it.isNotEmpty() }?.map { LineHint(it.place.column, it.text) }

    override fun containsKey(key: Int): Boolean = get(key) != null

    override val entries: Set<Map.Entry<Int, List<LineHint>>>
        get() = hints.toList().groupBy { it.place.line }.mapValues { (_, list) -> list.map { LineHint(it.place.column, it.text) } }.entries
}

/** [lines] joined by `\n`, [length] characters in all: made at its size at once, not grown by doubling, as a huge text would be. */
internal fun joined(lines: List<String>, length: Int): String {
    val out = StringBuilder(length)
    for ((i, line) in lines.withIndex()) {
        if (i > 0) out.append('\n')
        out.append(line)
    }
    return out.toString()
}
