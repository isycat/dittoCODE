package ditto.ide

import kotlinx.atomicfu.atomic
import toolkit.files.FilePath

/**
 * Runs a language's code a block at a time, the blocks of one document together as one program (a notebook's cells):
 * what a block declares, the blocks after it use. A language module gives one for the languages it can run
 * ([LanguageModule.runner]); a plugin's module may.
 */
interface CodeRunner {
    /**
     * Whether its code can do nothing outside the program (no files, no network, bounded time and memory): only then is a
     * document's code run without the person asking, as it opens.
     */
    val contained: Boolean

    /**
     * What completes and checks the code of one document in [directory] (null where it has none yet), a block given as the
     * end of the program its blocks above and it make; null where nothing does. Closed with the document where it is an
     * [AutoCloseable].
     */
    fun intelligence(directory: FilePath?): CodeIntelligence? = null

    /**
     * Runs [blocks] in order as one program and says what each did, one [BlockRun] for each of [blocks]. A block that
     * fails ends the run: those after it did not run ([BlockRun.ran] false). Called off the interface's thread, one run
     * at a time; [stop] ends it as soon as may be. Code that reaches files finds them from [directory], its document's,
     * null where it has none yet.
     */
    fun run(blocks: List<String>, stop: RunStop, directory: FilePath? = null): List<BlockRun>
}

/** Ends a run from any thread ([stop]); the runner hears it at once ([onStop]), also where it was stopped before it began. */
class RunStop {
    private val stopped = atomic(false)
    private val heard = atomic<(() -> Unit)?>(null)

    val isStopped: Boolean get() = stopped.value

    fun stop() {
        stopped.value = true
        heard.value?.invoke()
    }

    /** Has [action] run when the run is stopped, at once where it already is; it may run twice. */
    fun onStop(action: () -> Unit) {
        heard.value = action
        if (stopped.value) action()
    }
}

/**
 * What one block of a run did: what it printed ([output]), what its last statement gave where that is a value
 * ([value]), the [pictures] it drew, and why it failed where it did ([error]); [ran] false where the run ended before it.
 * The last block to run has the [variables] the program held as it ended, in the order they were declared.
 */
class BlockRun(
    val output: String = "", val value: BlockValue? = null, val error: BlockError? = null, val ran: Boolean = true,
    val pictures: List<BlockPicture> = emptyList(), val variables: List<BlockVariable> = emptyList(),
)

/** A variable of the blocks' program: its [name], its [type] as the language names it, and what it holds, on one line and cut where it is long. */
class BlockVariable(val name: String, val type: String, val value: String)

/** A picture a block drew (a chart), as a file of [mimeType] holds it. */
class BlockPicture(val mimeType: String, val bytes: ByteArray)

/** What a block's last statement gave, by how it is shown. */
sealed interface BlockValue {
    /** Anything there is no better way to show: its text. */
    class Text(val text: String) : BlockValue

    /** A list of things with the same properties: a name for each of [columns], a text for each in [rows], [more] rows left out. */
    class Table(val columns: List<String>, val rows: List<List<String>>, val more: Int = 0) : BlockValue

    /** Markdown, shown as it reads. */
    class Markdown(val text: String) : BlockValue
}

/** Why a block failed: [message], at [line] of the block's code (from 1) where that is known. */
class BlockError(val message: String, val line: Int? = null)
