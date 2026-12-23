package ditto.ide.markdown

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import ditto.commonmark.node.FencedCodeBlock
import ditto.commonmark.node.Node
import ditto.ide.BlockError
import ditto.ide.BlockPicture
import ditto.ide.BlockRun
import ditto.ide.BlockVariable
import ditto.ide.CodeRunner
import ditto.ide.LanguageModule
import ditto.ide.RunStop
import ditto.ide.code.CodeEditor
import ditto.ide.code.EditKind
import ditto.ide.code.Place
import ditto.ide.code.Selection
import ditto.ide.code.TextBuffer
import ditto.ide.interfaceThread
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import toolkit.files.FilePath
import toolkit.text.loc

/**
 * A Markdown document as a notebook: its code blocks a language can run ([LanguageModule.runner]) run, those of one
 * language together as one program, top to bottom, and what each printed and gave is written under it in the document
 * ([NotebookOutput]), where it shows as any Markdown does. Any Markdown document is one once a block of it is run
 * ([started]); until then its blocks do nothing for it, so a document never run costs what it did without this
 * (NotebookCostTest).
 */
class Notebook(private val editor: CodeEditor) : AutoCloseable {
    /**
     * A block that can run, as the text has it: the word its fence names, its code, and where it starts and ends;
     * whether its fence is [closed], and where the [output] under it stands.
     */
    class Fence(val word: String, val code: String, val start: Int, val end: Int, val closed: Boolean = true, val output: IntRange? = null)

    /** Whether a block of it ran since it opened: from then on its blocks' Run buttons stay, and its bar has Run all. */
    var started by mutableStateOf(false)
        private set

    /** Whether a run is under way that has taken a moment: one done at once never shows as running. */
    var running by mutableStateOf(false)
        private set

    /** What the last run of each language left in its variables, by the word its blocks name it with; a language with none left out. */
    var variables: Map<String, List<BlockVariable>> by mutableStateOf(emptyMap())
        private set

    /** Where the block the caret is in starts, told by its Run button while it shows; null where none. Its keys run that block. */
    internal var caretAt: (() -> Int)? = null

    /** Where its runs are: from the first on, until its document closes, whichever views show it. */
    private val scope by lazy(LazyThreadSafetyMode.NONE) { CoroutineScope(SupervisorJob() + interfaceThread) }

    private var stop: RunStop? = null

    /** What completes and checks its blocks: from its first run on, or since completion was asked for in one. */
    internal var assist: NotebookAssist? by mutableStateOf(null)
        private set

    private fun assisted(): NotebookAssist = assist ?: NotebookAssist(this, editor).also { assist = it }

    /** A key, before the text's own: whether the completion list took it. */
    internal fun key(event: KeyEvent): Boolean = assist?.completion?.key(event) == true

    /** Text typed: completion follows it in a block that can run, once the document was run. */
    internal fun typed(text: String) {
        if (started && blockAtCaret() != null) assisted().completion.typed(text)
    }

    /** Offers completion in the caret's block, as Ctrl+Space asks. */
    internal fun complete() {
        if (blockAtCaret() != null) assisted().completion.offer(asked = true)
    }

    /**
     * Where the block the caret is in starts, where it can run: known already in a view that shows its Run button, read
     * from the text in the source, so asked there only for a key that needs it.
     */
    fun blockAtCaret(): Int? {
        caretAt?.let { return it() }
        val caret = editor.buffer.offsetOf(editor.primary.caret)
        return blocks().firstOrNull { caret > it.start && caret <= it.end }?.start
    }

    private var read: List<Fence> = emptyList()
    private var readAt = -1L

    /** The blocks of the text as it stands, read again only after a change. */
    internal fun blocks(): List<Fence> {
        if (readAt != editor.revision) {
            read = fences(editor.text)
            readAt = editor.revision
        }
        return read
    }

    override fun close() {
        assist?.close()
        if (!started) return
        stop()
        scope.cancel()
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
        val directory = editor.file()?.parent
        val stop = RunStop().also { this.stop = it }
        started = true
        val assisted = assisted()
        assisted.completion.close()
        scope.launch {
            val found = withContext(Dispatchers.Default) { fences(text) }
            val target = at?.let { offset -> found.indexOfLast { offset >= it.start && offset <= it.end } }
            if (target != null && next != null) found.getOrNull(target + 1)?.let { next(Place(editor.buffer.placeOf(it.start).line + 1, 0)) }
            // Read before it is first typed in, so no key waits for it.
            launch(Dispatchers.Default) { found.map { it.word }.distinct().forEach { assisted.intelligenceOf(it)?.complete("", 0, 0) } }
            val held = LinkedHashMap<String, List<BlockVariable>>()
            val work = async(Dispatchers.Default) { runBlocks(found, target, stop, directory, held) }
            try {
                if (withTimeoutOrNull(SHOWN_AFTER_MS) { work.join() } == null && this@Notebook.stop === stop) running = true
                val ran = work.await()
                if (held.isNotEmpty()) variables = (variables + held).filterValues { it.isNotEmpty() }
                // The text as it is only now: it may have been typed in meanwhile.
                write(if (editor.revision == revision) found else fences(editor.text), found, ran, target)
            } finally {
                if (this@Notebook.stop === stop) {
                    this@Notebook.stop = null
                    running = false
                }
            }
        }
    }

    /** Runs the blocks of [found] that running its block [target] takes, or all of them where it is null, and says what each did; null for one not run. What each language's variables held then goes in [held]. */
    private fun runBlocks(
        found: List<Fence>, target: Int?, stop: RunStop, directory: FilePath?, held: MutableMap<String, List<BlockVariable>>,
    ): Array<BlockRun?> {
        val runs = arrayOfNulls<BlockRun>(found.size)
        if (target == -1) return runs
        for (word in if (target != null) listOf(found[target].word) else found.map { it.word }.distinct()) {
            val runner = runnerOf(word) ?: continue
            val group = found.indices.filter { found[it].word == word && (target == null || it <= target) }
            val results = runner.run(group.map { found[it].code }, stop, directory)
            group.forEachIndexed { index, fence -> runs[fence] = results.getOrNull(index) }
            held[word] = results.flatMap { it.variables }
        }
        // The block asked for says why it did nothing, where the one that failed may be out of sight.
        if (target != null && runs[target]?.ran == false) runs[target] = BlockRun(error = BlockError("not run, as a block above it failed"))
        return runs
    }

    /**
     * Writes what [ran] did (the blocks of [found], each null where it did not run) under the blocks of the text as it
     * is [now], in place of what stands there, as one step to undo, the carets left where they are. A run for one block,
     * [target], writes that block's, that of the block that failed above it, and anew what the blocks above it have.
     */
    private fun write(now: List<Fence>, found: List<Fence>, ran: Array<BlockRun?>, target: Int?) {
        val text = editor.text
        class Change(val from: Int, val to: Int, val text: String)
        val changes = ArrayList<Change>()
        // Text changed while it ran: a block is the one that ran where its code is the same, in the same order.
        var from = 0
        for (fence in now) {
            val same = (from until found.size).firstOrNull { found[it].code == fence.code && found[it].word == fence.word } ?: continue
            from = same + 1
            // One it did not come to, for one above it that failed, keeps what it has.
            val run = ran[same]?.takeIf { it.ran } ?: continue
            if (target != null && same != target && run.error == null && fence.output == null) continue
            // What each line of the block stands behind, in a list or a quote.
            val opening = text.substring(text.lastIndexOf('\n', fence.start - 1) + 1, fence.start)
            val before = opening.map { if (it == '>' || it == '\t') it else ' ' }.joinToString("")
            val old = fence.output
            val lines = NotebookOutput.write(run, pictures(text, old))
            val put = lines.joinToString("\n") { if (it.isEmpty()) before.trimEnd() else before + it }.removePrefix(before)
            when {
                old == null -> if (lines.isNotEmpty()) {
                    val closing = if (fence.closed) "" else "\n" + before + text.substring(fence.start).takeWhile { it == text[fence.start] }
                    changes += Change(fence.end, fence.end, closing + "\n" + before.trimEnd() + "\n" + before + put)
                }
                lines.isEmpty() -> changes += Change(fence.end, old.last, "")
                text.substring(old.first, old.last) != put -> changes += Change(old.first, old.last, put)
            }
        }
        if (changes.isEmpty()) return
        fun moved(offset: Int): Int {
            var by = 0
            for (change in changes) when {
                offset <= change.from -> break
                offset >= change.to -> by += change.text.length - (change.to - change.from)
                else -> return change.from + by
            }
            return offset + by
        }
        val buffer = editor.buffer
        val selections = editor.selections.map { moved(buffer.offsetOf(it.anchor)) to moved(buffer.offsetOf(it.caret)) }
        val after = StringBuilder(text)
        for (change in changes.asReversed()) after.setRange(change.from, change.to, change.text)
        val starts = TextBuffer(after.toString())
        editor.change(
            EditKind.OTHER, changes.map { CodeEditor.Replacement(buffer.placeOf(it.from), buffer.placeOf(it.to), it.text) },
            selections.map { (anchor, caret) -> Selection(starts.placeOf(anchor), starts.placeOf(caret)) }, title = "Run".loc,
        )
    }

    /**
     * How a picture a block drew is written in place of its output [old] in [text]: into the text, or, where that is chosen,
     * as a file beside the document, over the one its block had there if nothing else in the document names that.
     */
    private fun pictures(text: String, old: IntRange?): (BlockPicture) -> String {
        val document = editor.file()?.takeIf { MarkdownModule.PICTURES.value == MarkdownModule.PICTURES_APART }
        val had = ArrayDeque<String>()
        if (document != null && old != null) for (link in PICTURE.findAll(text.substring(old.first, old.last))) {
            val address = link.groupValues[1]
            if (text.indexOf("($address)") == text.lastIndexOf("($address)")) percentDecoded(address)?.let { had += it }
        }
        return { picture ->
            document?.let { MarkdownPaste.besides(picture.mimeType, picture.bytes, it, listOfNotNull(had.removeFirstOrNull())) }?.let { MarkdownPaste.link("", it) }
                ?: MarkdownPaste.inFile("", picture.mimeType, picture.bytes)
        }
    }

    companion object {
        /** A picture that is a file beside the document. */
        private val PICTURE = Regex("""!\[]\(([^()\s:/\\]+)\)""")

        /** What runs blocks whose fence names [word]; null where nothing does. */
        fun runnerOf(word: String): CodeRunner? {
            if (word.isEmpty()) return null
            val language = languageOf(word) ?: return null
            return LanguageModule.of(language)?.runner(language, word)
        }

        /** How long a run goes on before it shows as one. */
        private const val SHOWN_AFTER_MS = 60L

        /** The blocks of [text] that can run, in order; code a block put out is no block of the document's. */
        fun fences(text: String): List<Fence> {
            val out = ArrayList<Fence>()
            var after = 0
            fun visit(node: Node) {
                if (node is FencedCodeBlock) {
                    val word = node.info.trim().substringBefore(' ')
                    val start = startOf(node)
                    val end = endOf(node)
                    if (start != null && end != null && start >= after && runnerOf(word) != null) {
                        val output = NotebookOutput.of(node)
                        if (output != null) after = output.last
                        out += Fence(word, node.literal, start, end, node.closingFenceLength != null, output)
                    }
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

/** A triangle and a square, 16 px each, drawn for this. */
private val RUN_ICON by lazy { androidx.compose.ui.graphics.vector.PathParser().parsePathString(
    "M4 2.75v10.5a.75.75 0 0 0 1.16.63l8-5.25a.75.75 0 0 0 0-1.26l-8-5.25A.75.75 0 0 0 4 2.75Z",
).toPath() }
private val STOP_ICON by lazy { androidx.compose.ui.graphics.vector.PathParser().parsePathString(
    "M4.25 3h7.5C12.44 3 13 3.56 13 4.25v7.5c0 .69-.56 1.25-1.25 1.25h-7.5C3.56 13 3 12.44 3 11.75v-7.5C3 3.56 3.56 3 4.25 3Z",
).toPath() }
