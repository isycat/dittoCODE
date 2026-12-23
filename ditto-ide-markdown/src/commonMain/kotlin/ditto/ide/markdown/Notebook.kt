package ditto.ide.markdown

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ditto.commonmark.node.FencedCodeBlock
import ditto.commonmark.node.Node
import ditto.ide.BlockRun
import ditto.ide.CodeRunner
import ditto.ide.LanguageModule
import ditto.ide.RunStop
import ditto.ide.code.Anchored
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeTheme
import ditto.ide.code.Place
import ditto.ide.interfaceThread
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * A Markdown document as a notebook: its code blocks a language can run ([LanguageModule.runner]) run, those of one
 * language together as one program, top to bottom, and each shows under it what it printed and gave. Any Markdown
 * document is one once a block of it is run ([started]); until then its blocks do nothing for it, so a document never
 * run costs what it did without this (NotebookCostTest). What ran is kept while the document is open, never in its file.
 */
class Notebook(private val editor: CodeEditor) : AutoCloseable {
    /** A block that ran, where it stands now: its fence's line to its last, its place among those that run, its code as it ran. */
    class Cell(val start: Place, val end: Place, val ordinal: Int, val code: String, val run: BlockRun)

    /** A block that can run, as the text has it: the word its fence names, its code, and where it starts and ends. */
    class Fence(val word: String, val code: String, val start: Int, val end: Int)

    /** Whether a block of it ran since it opened: from then on its blocks' Run buttons stay, and its bar has Run all. */
    var started by mutableStateOf(false)
        private set

    /** Whether a run is under way. */
    var running by mutableStateOf(false)
        private set

    /** Where the block the caret is in starts, told by its Run button while it shows; null where none. Its keys run that block. */
    internal var caretAt: (() -> Int)? = null

    /** Where the block the caret is in starts, where that block can run and a view shows it. */
    val caret: Int? get() = caretAt?.invoke()

    /** Where its runs are: from the first on, until its document closes, whichever views show it. */
    private val scope by lazy(LazyThreadSafetyMode.NONE) { CoroutineScope(SupervisorJob() + interfaceThread) }

    private var cells by mutableStateOf(Anchored.none<Cell>())

    /** The first block, by its place, whose result is older than a change to a block above it or to itself. */
    private var staleFrom by mutableIntStateOf(Int.MAX_VALUE)
    private var stop: RunStop? = null
    private var listening: AutoCloseable? = null

    /** Whether its keys can run the caret's block now. */
    val canRunAtCaret: Boolean get() = caretAt != null

    /** What the block starting at [offset] of the text did when it last ran; null where it did not. */
    fun ranAt(offset: Int): Cell? {
        val cells = cells
        if (cells.size == 0) return null
        cells.version
        return cells.startingOn(editor.buffer.placeOf(offset).line).firstOrNull()
    }

    /** Whether [cell]'s result is older than its code, now [code], or than a block above it. */
    fun stale(cell: Cell, code: String): Boolean = cell.ordinal >= staleFrom || cell.code != code

    override fun close() {
        if (!started) return
        stop()
        scope.cancel()
        listening?.close()
    }

    /** Ends the run under way. */
    fun stop() {
        stop?.stop()
    }

    /**
     * Runs the block [at] an offset of the text lies in, with the blocks of its language above it; every block that
     * can run, each language's as a program of its own, where [at] is null. [then] is told once it is done.
     */
    fun run(at: Int?, then: () -> Unit = {}) {
        stop?.stop()
        val text = editor.text
        val revision = editor.revision
        val stop = RunStop().also { this.stop = it }
        started = true
        running = true
        scope.launch {
            try {
                val (found, runs, last) = withContext(Dispatchers.Default) {
                    val found = fences(text)
                    val target = at?.let { offset -> found.lastOrNull { offset >= it.start && offset <= it.end } }
                    val runs = arrayOfNulls<BlockRun>(found.size)
                    if (at == null || target != null) {
                        val words = if (target != null) listOf(target.word) else found.map { it.word }.distinct()
                        for (word in words) {
                            val runner = runnerOf(word) ?: continue
                            val group = found.indices.filter { found[it].word == word && (target == null || found[it].start <= target.start) }
                            val results = runner.run(group.map { found[it].code }, stop)
                            group.forEachIndexed { index, fence -> runs[fence] = results.getOrNull(index) }
                        }
                    }
                    Triple(found, runs, target?.let(found::indexOf) ?: found.lastIndex)
                }
                // The text as it stands now: where it changed while its blocks ran, a block keeps its result where its code did.
                val now = if (editor.revision == revision) found else fences(editor.text)
                place(now, found, runs, last)
            } finally {
                if (this@Notebook.stop === stop) {
                    this@Notebook.stop = null
                    running = false
                }
            }
            then()
        }
    }

    /** Where the block that runs after the one starting at [offset] has its first line of code; null where none follows. */
    fun nextAfter(offset: Int): Place? {
        val line = editor.buffer.placeOf(offset).line
        var next: Place? = null
        cells.forEach { cell -> if (next == null && cell.start.line > line) next = Place(cell.start.line + 1, 0) }
        return next
    }

    /** Puts what [ran] did (the blocks of [found], run up to its block [last]) under the blocks of the text as it is [now]. */
    private fun place(now: List<Fence>, found: List<Fence>, ran: Array<BlockRun?>, last: Int) {
        val buffer = editor.buffer
        val before = cells
        val placed = ArrayList<Cell>()
        for ((index, fence) in now.withIndex()) {
            val start = buffer.placeOf(fence.start)
            // The same block as it ran: in the same place among them, its code unchanged.
            val same = found.getOrNull(index)?.takeIf { it.code == fence.code && it.word == fence.word }
            val run = same?.let { ran[index] }?.takeIf { it.ran }
                // One this run left alone keeps what it did before.
                ?: before.startingOn(start.line).firstOrNull()?.takeIf { same != null && ran[index] == null && it.code == fence.code }?.run
                ?: continue
            placed += Cell(Place(start.line, 0), Place(buffer.placeOf(fence.end).line, 0), index, fence.code, run)
        }
        // Blocks below the one run stay as old as they were.
        staleFrom = if (staleFrom <= last) last + 1 else staleFrom
        cells = Anchored.of(placed, { it.start }, { it.end }) { cell, start, end -> Cell(start, end, cell.ordinal, cell.code, cell.run) }
        if (listening == null) {
            // Results move with the text; a change inside a block makes its result and those below it old.
            listening = buffer.listen { change ->
                val cells = cells
                cells.on(change.start.line, change.start.line).firstOrNull()?.let { if (it.ordinal < staleFrom) staleFrom = it.ordinal }
                cells.edited(change)
            }
        }
    }

    companion object {
        /** What runs blocks whose fence names [word]; null where nothing does. */
        fun runnerOf(word: String): CodeRunner? {
            if (word.isEmpty()) return null
            val language = languageOf(word) ?: return null
            return LanguageModule.of(language)?.runner(language, word)
        }

        /** The blocks of [text] that can run, in order. */
        fun fences(text: String): List<Fence> {
            val out = ArrayList<Fence>()
            fun visit(node: Node) {
                if (node is FencedCodeBlock) {
                    val word = node.info.trim().substringBefore(' ')
                    val start = startOf(node)
                    val end = endOf(node)
                    if (start != null && end != null && runnerOf(word) != null) out += Fence(word, node.literal, start, end)
                    return
                }
                var child = node.firstChild
                while (child != null) {
                    visit(child)
                    child = child.next
                }
            }
            visit(Markdown.parse(text))
            return out
        }
    }
}

/**
 * What runs the block at [offset], in its top right corner left of the copy button and as large. While a run is under
 * way it stops it. With the caret in the block ([caretIn]) the block is the one its keys run.
 */
@Composable
internal fun RunButton(notebook: Notebook, offset: () -> Int, caretIn: Boolean, look: MarkdownLook, modifier: Modifier) {
    if (caretIn) {
        androidx.compose.runtime.DisposableEffect(notebook, offset) {
            notebook.caretAt = offset
            onDispose { if (notebook.caretAt === offset) notebook.caretAt = null }
        }
    }
    val running = notebook.running
    var hovered by remember { mutableStateOf(false) }
    val icon = if (running) STOP_ICON else RUN_ICON
    androidx.compose.foundation.layout.Box(
        modifier.padding(8.dp).width(32.dp).height(32.dp)
            .pointerHoverIcon(PointerIcon.Default)
            .semantics { contentDescription = if (running) "Stop" else "Run" }
            .pointerInput(notebook, offset) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        when (event.type) {
                            PointerEventType.Enter -> hovered = true
                            PointerEventType.Exit -> hovered = false
                            PointerEventType.Press -> {
                                event.changes.forEach { it.consume() }
                                if (notebook.running) notebook.stop() else notebook.run(offset())
                            }
                        }
                    }
                }
            }
            .drawBehind {
                if (hovered) drawRoundRect(look.hover, cornerRadius = CornerRadius(6.dp.toPx()))
                val unit = 1.dp.toPx()
                val inset = (size.width - 16 * unit) / 2
                translate(inset, inset) {
                    scale(unit, unit, pivot = Offset.Zero) { drawPath(icon, look.muted) }
                }
            },
    )
}

/** What the block at [offset], whose code is [code], printed and gave when it last ran, under it; nothing where it did not run. Fainter once older than the code. */
@Composable
internal fun RunResult(notebook: Notebook, offset: () -> Int, code: String, look: MarkdownLook, theme: CodeTheme, modifier: Modifier) {
    val cell = notebook.ranAt(offset()) ?: return
    val run = cell.run
    val output = run.output.trimEnd('\n')
    if (output.isEmpty() && run.value == null && run.error == null) return
    val style = TextStyle(color = look.foreground, fontFamily = look.code, fontSize = look.codeFontSize.sp, lineHeight = look.codeLineHeight.sp)
    Column(modifier.fillMaxWidth().alpha(if (notebook.stale(cell, code)) STALE else 1f).padding(start = 16.dp, end = 16.dp, top = 8.dp)) {
        if (output.isNotEmpty()) BasicText(output, style = style)
        run.value?.let { BasicText(it, style = style.copy(color = look.muted)) }
        run.error?.let { error ->
            if (output.isNotEmpty()) Spacer(Modifier.height(4.dp))
            BasicText(error.line?.let { "Line $it: ${error.message}" } ?: error.message, style = style.copy(color = theme.palette.error))
        }
    }
}

/** How faint a result older than its code shows. */
private const val STALE = 0.45f

/** A triangle and a square, 16 px each, drawn for this. */
private val RUN_ICON by lazy { androidx.compose.ui.graphics.vector.PathParser().parsePathString(
    "M4 2.75v10.5a.75.75 0 0 0 1.16.63l8-5.25a.75.75 0 0 0 0-1.26l-8-5.25A.75.75 0 0 0 4 2.75Z",
).toPath() }
private val STOP_ICON by lazy { androidx.compose.ui.graphics.vector.PathParser().parsePathString(
    "M4.25 3h7.5C12.44 3 13 3.56 13 4.25v7.5c0 .69-.56 1.25-1.25 1.25h-7.5C3.56 13 3 12.44 3 11.75v-7.5C3 3.56 3.56 3 4.25 3Z",
).toPath() }
