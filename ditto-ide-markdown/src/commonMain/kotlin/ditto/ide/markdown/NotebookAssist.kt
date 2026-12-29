package ditto.ide.markdown

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import ditto.ide.AsyncAssistance
import ditto.ide.AsyncDiagnostics
import ditto.ide.CodeAssistantCompletion
import ditto.ide.CodeIntelligence
import ditto.ide.CodeOffer
import ditto.ide.DocumentMarks
import ditto.ide.code.Anchored
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeLayoutInfo
import ditto.ide.code.CodeMark
import ditto.ide.code.LockedMap
import ditto.ide.code.Place
import ditto.ide.code.anchoredMarks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext

/**
 * Completion and problems inside the blocks of a [notebook] that can run, by what runs them ([ditto.ide.CodeRunner.intelligence]):
 * each block read after the blocks of its language above it, so what those declare is known. Made once the document is
 * run or completion is asked for in one, never before.
 */
internal class NotebookAssist(private val notebook: Notebook, private val editor: CodeEditor) : AutoCloseable {
    /** What knows each language of the blocks, by the word they name it with, from when it is first asked something. */
    private val known = LockedMap<String, Known>()

    private class Known(val intelligence: CodeIntelligence?)

    fun intelligenceOf(word: String): CodeIntelligence? =
        known.getOrPut(word) { Known(Notebook.runnerOf(word)?.intelligence(editor.file()?.parent)) }.intelligence

    override fun close() {
        for (each in known.values) (each.intelligence as? AutoCloseable)?.close()
    }

    /** The problems found, moved with the text by the panel that shows them. */
    var problems by mutableStateOf(Anchored.none<CodeMark>())
        private set

    val completion = CodeAssistantCompletion(editor, object : CodeIntelligence, AsyncAssistance {
        override val answers: Boolean get() = true
        override suspend fun describe(text: String, offset: Int): String? = null

        override suspend fun offers(text: String, wordStart: Int, offset: Int): List<CodeOffer> {
            val blocks = notebook.blocks()
            val at = blocks.indexOfLast { offset > it.start && offset <= it.end }
            val block = blocks.getOrNull(at) ?: return emptyList()
            val intelligence = intelligenceOf(block.word) ?: return emptyList()
            val program = NotebookProgram(blocks.subList(0, at + 1).filter { it.word == block.word }, ::lineOf, editor.buffer::lineLength)
            val from = program.offsetOf(editor.buffer.placeOf(wordStart)) ?: return emptyList()
            val to = from + offset - wordStart
            return if (intelligence is AsyncAssistance) intelligence.offers(program.text, from, to)
            else withContext(Dispatchers.Default) { intelligence.complete(program.text, from, to) }
        }
    })

    private fun lineOf(offset: Int): Int = editor.buffer.placeOf(offset).line

    /** Follows the text while the document shows: the completion list as it is typed, the problems once typing rests. */
    @Composable
    fun Run(marks: DocumentMarks) {
        LaunchedEffect(completion) { completion.follow() }
        LaunchedEffect(marks) {
            snapshotFlow { editor.revision }.collectLatest { revision ->
                delay(CHECKED_AFTER_MS)
                val text = editor.text
                val blocks = withContext(Dispatchers.Default) { Notebook.fences(text) }
                if (editor.revision != revision) return@collectLatest
                val programs = blocks.groupBy { it.word }.mapNotNull { (word, blocks) ->
                    intelligenceOf(word)?.let { it to NotebookProgram(blocks, ::lineOf, editor.buffer::lineLength) }
                }
                val found = withContext(Dispatchers.Default) {
                    programs.flatMap { (intelligence, program) ->
                        val said = if (intelligence is AsyncDiagnostics) intelligence.diagnostics(program.text) else intelligence.diagnose(program.text)
                        said.mapNotNull { mark ->
                            val start = program.placeOf(mark.start) ?: return@mapNotNull null
                            mark.copy(start = start, end = program.placeOf(mark.end)?.takeIf { it.line == start.line } ?: Place(start.line, start.column + 1))
                        }
                    }
                }
                if (editor.revision != revision) return@collectLatest
                problems = anchoredMarks(found)
                marks.problems = problems
            }
        }
    }

    /** What the problem at [place] says, or null where there is none. */
    fun problemAt(place: Place): CodeMark? = problems.on(place.line, place.line).firstOrNull { it.start <= place && place <= it.end && it.message != null }

    private companion object {
        const val CHECKED_AFTER_MS = 200L
    }
}

/**
 * [blocks] of one language as the one program they run as, and where each place of it is in the document: a block in a
 * list or a quote stands in from the line's start by what that puts before it ([lineLength] tells how much).
 */
internal class NotebookProgram(blocks: List<Notebook.Fence>, lineOf: (Int) -> Int, private val lineLength: (Int) -> Int) {
    private val lines = ArrayList<String>()
    private val documentLines = ArrayList<Int>()

    init {
        for (block in blocks) {
            val first = lineOf(block.start) + 1
            block.code.removeSuffix("\n").split('\n').forEachIndexed { index, line ->
                lines += line
                documentLines += first + index
            }
        }
    }

    val text: String = lines.joinToString("\n", postfix = "\n")

    private fun inset(line: Int): Int = (lineLength(documentLines[line]) - lines[line].length).coerceAtLeast(0)

    fun placeOf(place: Place): Place? = if (place.line in lines.indices) Place(documentLines[place.line], place.column + inset(place.line)) else null

    fun offsetOf(place: Place): Int? {
        val line = documentLines.indexOf(place.line)
        if (line < 0) return null
        var offset = 0
        for (i in 0 until line) offset += lines[i].length + 1
        return offset + (place.column - inset(line)).coerceIn(0, lines[line].length)
    }
}

/** What a problem in a block says, under the line the pointer rests on. */
@Composable
internal fun NotebookProblemTip(message: String, at: Place, layout: CodeLayoutInfo) {
    var shown by remember(message, at) { mutableStateOf(false) }
    LaunchedEffect(message, at) {
        delay(TIP_AFTER_MS)
        shown = true
    }
    if (!shown) return
    val under = layout.caretRect(at)
    Layout({ toolkit.ui.TipText(message, wrap = true) }) { measurables, constraints ->
        val margin = 3 * density.toInt().coerceAtLeast(1)
        val tip = measurables.single().measure(Constraints(maxWidth = (constraints.maxWidth - 2 * margin).coerceAtLeast(0)))
        val below = under.bottom.toInt()
        layout(constraints.maxWidth, constraints.maxHeight) {
            tip.place(under.left.toInt().coerceIn(margin, maxOf(margin, constraints.maxWidth - tip.width - margin)), if (below + tip.height <= constraints.maxHeight) below else maxOf(0, under.top.toInt() - tip.height))
        }
    }
}

/** How long the pointer rests on a problem before what it says shows, as in a code view. */
private const val TIP_AFTER_MS = 300L
