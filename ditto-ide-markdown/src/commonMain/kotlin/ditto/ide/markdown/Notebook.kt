package ditto.ide.markdown

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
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
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ditto.commonmark.node.FencedCodeBlock
import ditto.commonmark.node.Node
import ditto.ide.BlockError
import ditto.ide.BlockRun
import ditto.ide.CodeRunner
import ditto.ide.LanguageModule
import ditto.ide.RunStop
import ditto.ide.code.Anchored
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeTheme
import ditto.ide.code.Place
import ditto.ide.interfaceThread
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import toolkit.text.loc
import kotlin.math.roundToInt

/**
 * A Markdown document as a notebook: its code blocks a language can run ([LanguageModule.runner]) run, those of one
 * language together as one program, top to bottom, and each shows under it what it printed and gave. Any Markdown
 * document is one once a block of it is run ([started]); until then its blocks do nothing for it, so a document never
 * run costs what it did without this (NotebookCostTest). What ran is kept while the document is open, never in its file.
 */
class Notebook(private val editor: CodeEditor) : AutoCloseable {
    /** What a block did when it last ran: [program] is the code it ran as, its own last, those of its language above it before. */
    @Stable
    class Result(val program: List<String>, run: BlockRun) {
        /** What it did, as far as it has come while it runs. */
        var run by mutableStateOf(run)
            internal set

        /** Whether its code, or that of a block above it, is another now. */
        var old by mutableStateOf(false)
            internal set
    }

    /** A block that ran, where it stands now: its fence's line to its last. */
    class Cell(val start: Place, val end: Place, val result: Result)

    /** A block that can run, as the text has it: the word its fence names, its code, and where it starts and ends. */
    class Fence(val word: String, val code: String, val start: Int, val end: Int)

    /** Whether a block of it ran since it opened: from then on its blocks' Run buttons stay, and its bar has Run all. */
    var started by mutableStateOf(false)
        private set

    /** Whether a run is under way that has taken a moment: one done at once never shows as running. */
    var running by mutableStateOf(false)
        private set

    /** Where the block the caret is in starts, told by its Run button while it shows; null where none. Its keys run that block. */
    internal var caretAt: (() -> Int)? = null

    /** Where the block the caret is in starts, where that block can run and a view shows it. */
    val caret: Int? get() = caretAt?.invoke()

    /** Where its runs are: from the first on, until its document closes, whichever views show it. */
    private val scope by lazy(LazyThreadSafetyMode.NONE) { CoroutineScope(SupervisorJob() + interfaceThread) }

    private var cells by mutableStateOf(Anchored.none<Cell>())
    private var stop: RunStop? = null
    private var listening: AutoCloseable? = null
    private var checking: Job? = null

    /** Whether its keys can run the caret's block now. */
    val canRunAtCaret: Boolean get() = caretAt != null

    /** What the block starting at [offset] of the text did when it last ran; null where it did not. */
    fun ranAt(offset: Int): Result? {
        val cells = cells
        if (cells.size == 0) return null
        cells.version
        return cells.startingOn(editor.buffer.placeOf(offset).line).firstOrNull()?.result
    }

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
     * can run, each language's as a program of its own, where [at] is null. [next] is told at once where the code of
     * the block after it begins, where one follows.
     */
    fun run(at: Int?, next: ((Place) -> Unit)? = null) {
        stop()
        val text = editor.text
        val revision = editor.revision
        val stop = RunStop().also { this.stop = it }
        started = true
        if (listening == null) {
            // Results move with the text, and are old once the code they came from is another.
            listening = editor.buffer.listen { change ->
                cells.edited(change)
                checkSoon()
            }
        }
        scope.launch {
            val found = withContext(Dispatchers.Default) { fences(text) }
            val target = at?.let { offset -> found.indexOfLast { offset >= it.start && offset <= it.end } }
            if (target != null && next != null) found.getOrNull(target + 1)?.let { next(Place(editor.buffer.placeOf(it.start).line + 1, 0)) }
            val printed = Printed(found.size)
            val runs = arrayOfNulls<BlockRun>(found.size)
            val work = async(Dispatchers.Default) { runBlocks(found, target, stop, printed) }
            try {
                // What it prints shows as it prints it; what it gives, once it is done.
                while (withTimeoutOrNull(SHOWN_EVERY_MS) { work.join() } == null) {
                    if (this@Notebook.stop === stop) running = true
                    if (printed.take(runs)) place(if (editor.revision == revision) found else fences(editor.text), found, runs)
                }
                work.await().copyInto(runs)
                place(if (editor.revision == revision) found else fences(editor.text), found, runs)
            } finally {
                if (this@Notebook.stop === stop) {
                    this@Notebook.stop = null
                    running = false
                }
            }
        }
    }

    /** Runs the blocks of [found] that running its block [target] takes, or all of them where it is null, and says what each did; null for one not run. */
    private fun runBlocks(found: List<Fence>, target: Int?, stop: RunStop, printed: Printed): Array<BlockRun?> {
        val runs = arrayOfNulls<BlockRun>(found.size)
        if (target == -1) return runs
        for (word in if (target != null) listOf(found[target].word) else found.map { it.word }.distinct()) {
            val runner = runnerOf(word) ?: continue
            val group = found.indices.filter { found[it].word == word && (target == null || it <= target) }
            val results = runner.run(group.map { found[it].code }, stop) { block, text -> group.getOrNull(block)?.let { printed.add(it, text) } }
            group.forEachIndexed { index, fence -> runs[fence] = results.getOrNull(index) }
        }
        // The block asked for says why it did nothing, where the one that failed may be out of sight.
        if (target != null && runs[target]?.ran == false) runs[target] = BlockRun(error = BlockError("Not run: a block above it failed".loc))
        return runs
    }

    /** Puts what [ran] did (the blocks of [found], each null where it did not run) under the blocks of the text as it is [now]. */
    private fun place(now: List<Fence>, found: List<Fence>, ran: Array<BlockRun?>) {
        val buffer = editor.buffer
        val before = cells
        val placed = ArrayList<Cell>()
        // Text changed while it ran: a block is the one that ran where its code is the same, in the same order.
        var from = 0
        for (fence in now) {
            val line = buffer.placeOf(fence.start).line
            val was = before.startingOn(line).firstOrNull()?.result
            val same = (from until found.size).firstOrNull { found[it].code == fence.code && found[it].word == fence.word }
            if (same != null) from = same + 1
            val run = same?.let { ran[it] }
            val result = when {
                // One this run left alone keeps what it did before.
                run == null -> was ?: continue
                // One it did not come to, for one above it that failed.
                !run.ran -> continue
                else -> {
                    val program = programOf(found, same)
                    if (was != null && was.program == program) was.also { it.run = run } else Result(program, run)
                }
            }
            placed += Cell(Place(line, 0), Place(buffer.placeOf(fence.end).line, 0), result)
        }
        cells = Anchored.of(placed, { it.start }, { it.end }) { cell, start, end -> Cell(start, end, cell.result) }
        check(now)
    }

    /** Looks at what is old a moment after a change, off the interface's thread; changes that follow meanwhile are looked at together. */
    private fun checkSoon() {
        if (checking?.isActive == true || cells.size == 0) return
        checking = scope.launch {
            while (true) {
                delay(CHECKED_AFTER_MS)
                val revision = editor.revision
                val text = editor.text
                val now = withContext(Dispatchers.Default) { fences(text) }
                if (editor.revision == revision) {
                    check(now)
                    break
                }
            }
        }
    }

    /** Says of each result whether the program it came from is still the text's, whose blocks are [now]. */
    private fun check(now: List<Fence>) {
        for ((index, fence) in now.withIndex()) {
            val result = ranAt(fence.start) ?: continue
            result.old = result.program != programOf(now, index)
        }
    }

    /** What blocks print as they run, added on the thread that runs them and taken on the interface's. */
    private class Printed(blocks: Int) : SynchronizedObject() {
        private val texts = arrayOfNulls<StringBuilder>(blocks)
        private var more = false

        fun add(block: Int, text: String) = synchronized(this) {
            (texts[block] ?: StringBuilder().also { texts[block] = it }).append(text)
            more = true
        }

        /** Puts what each has printed so far in [runs]; whether any printed since it was last asked. */
        fun take(runs: Array<BlockRun?>): Boolean = synchronized(this) {
            if (!more) return@synchronized false
            more = false
            for ((index, text) in texts.withIndex()) if (text != null && text.length != runs[index]?.output?.length) runs[index] = BlockRun(text.toString())
            true
        }
    }

    companion object {
        /** What runs blocks whose fence names [word]; null where nothing does. */
        fun runnerOf(word: String): CodeRunner? {
            if (word.isEmpty()) return null
            val language = languageOf(word) ?: return null
            return LanguageModule.of(language)?.runner(language, word)
        }

        /** The code the block [index] of [fences] runs as: its own, after that of the blocks of its language above it. */
        private fun programOf(fences: List<Fence>, index: Int): List<String> = (0..index).filter { fences[it].word == fences[index].word }.map { fences[it].code }

        /** How often what a run prints is shown, and how long after a change what is old is looked at. */
        private const val SHOWN_EVERY_MS = 60L
        private const val CHECKED_AFTER_MS = 120L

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

/**
 * What the block at [offset], whose code is [code], printed and gave when it last ran, under it; nothing where it did
 * not run. Fainter once older than the code; its copy button shows while the pointer is over it.
 */
@Composable
internal fun RunResult(notebook: Notebook, offset: () -> Int, code: String, look: MarkdownLook, theme: CodeTheme, clipboard: ditto.ide.code.CodeClipboard) {
    val result = notebook.ranAt(offset()) ?: return
    val run = result.run
    val output = run.output.trimEnd('\n')
    if (output.isEmpty() && run.value == null && run.error == null) return
    // Each line as tall as the code's, the first and last too, so what it gave stands a line below what it printed.
    val style = TextStyle(
        color = look.foreground, fontFamily = look.code, fontSize = look.codeFontSize.sp, lineHeight = look.codeLineHeight.sp,
        lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
    )
    var over by remember { mutableStateOf(false) }
    Box(
        Modifier.fillMaxWidth().pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    when (awaitPointerEvent().type) {
                        PointerEventType.Enter -> over = true
                        PointerEventType.Exit -> over = false
                    }
                }
            }
        },
    ) {
        Column(Modifier.fillMaxWidth().alpha(if (result.old || result.program.last() != code) STALE else 1f).padding(start = 16.dp, end = 16.dp, top = 8.dp)) {
            if (output.isNotEmpty()) {
                val shown = remember(output) { Shown.of(output) }
                if (shown.hidden > 0) BasicText(shown.hidden.let { "$it earlier lines not shown; Copy has them" }, style = style.copy(color = look.muted))
                BasicText(shown.text, style = style)
            }
            run.value?.let { BasicText(remember(it) { Shown.of(it).text }, style = style.copy(color = look.muted)) }
            run.error?.let { error -> BasicText(error.line?.let { "Line $it: ${error.message}" } ?: error.message, style = style.copy(color = theme.palette.error)) }
        }
        if (over) {
            val all = listOfNotNull(output.ifEmpty { null }, run.value, run.error?.message).joinToString("\n")
            // Its middle on the first line's, taking no height of its own.
            CopyButton(all, look, clipboard, Modifier.align(Alignment.TopEnd).layout { measurable, _ ->
                val button = measurable.measure(Constraints())
                layout(button.width, 0) { button.place(0, (8.dp.toPx() + look.codeLineHeight.dp.toPx() / 2 - button.height / 2f).roundToInt()) }
            })
        }
    }
}

/** As much of what a block printed as is laid out: its last lines, [hidden] how many before them are not. */
private class Shown(val text: String, val hidden: Int) {
    companion object {
        private const val LINES = 50
        private const val CHARACTERS = 20_000

        fun of(all: String): Shown {
            var from = all.length
            var lines = 0
            while (from > 0 && lines < LINES && all.length - from < CHARACTERS) {
                if (all[from - 1] == '\n') lines++
                from--
            }
            // Stopped at a line's end: that line is the first left out.
            if (lines == LINES) from++
            if (from == 0) return Shown(all, 0)
            return Shown(all.substring(from), all.subSequence(0, from).count { it == '\n' })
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
