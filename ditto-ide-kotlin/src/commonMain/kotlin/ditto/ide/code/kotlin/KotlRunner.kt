package ditto.ide.code.kotlin

import com.sunnychung.lib.multiplatform.kotlite.KotliteInterpreter
import com.sunnychung.lib.multiplatform.kotlite.error.EvaluateRuntimeException
import com.sunnychung.lib.multiplatform.kotlite.error.ExecutionLimitException
import com.sunnychung.lib.multiplatform.kotlite.error.LimitKind
import com.sunnychung.lib.multiplatform.kotlite.error.ParseException
import com.sunnychung.lib.multiplatform.kotlite.error.SemanticException
import com.sunnychung.lib.multiplatform.kotlite.model.CancellationToken
import com.sunnychung.lib.multiplatform.kotlite.model.ExecutionEnvironment
import com.sunnychung.lib.multiplatform.kotlite.model.RuntimeValue
import com.sunnychung.lib.multiplatform.kotlite.model.SandboxPolicy
import com.sunnychung.lib.multiplatform.kotlite.model.SourcePosition
import com.sunnychung.lib.multiplatform.kotlite.model.TopLevelObserver
import com.sunnychung.lib.multiplatform.kotlite.model.TrustMode
import com.sunnychung.lib.multiplatform.kotlite.model.UnitValue
import com.sunnychung.lib.multiplatform.kotlite.stdlib.AllStdLibModules
import ditto.ide.BlockError
import ditto.ide.BlockRun
import ditto.ide.CodeRunner
import ditto.ide.RunStop
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized

/**
 * Runs kotl in this process, on every system and in a browser: a document's blocks as one script, top to bottom. kotl
 * reaches nothing outside the script (no files, no network), within a bounded time and memory, so its blocks may run
 * unasked. Its library is read once, at the first run, and shared by every run after.
 */
object KotlRunner : CodeRunner {
    override val contained: Boolean get() = true

    /** The longest a run takes, and the most it holds and prints. */
    private const val SECONDS = 30
    private const val MEMORY_BYTES = 256L shl 20
    private const val OUTPUT_BYTES = 1L shl 20

    private val lock = SynchronizedObject()

    /** Where the running script's output goes: one run at a time ([lock]). */
    private var sink: (String) -> Unit = {}

    private val environment: ExecutionEnvironment by lazy {
        val policy = SandboxPolicy.trusted().narrow {
            trustMode = TrustMode.SANDBOXED
            steps = Long.MAX_VALUE
            hostWorkUnits = Long.MAX_VALUE
            allocationBytes = MEMORY_BYTES
            outputBytes = OUTPUT_BYTES
            timeoutMillis = SECONDS * 1000L
        }
        ExecutionEnvironment.sandboxed(policy) { install(AllStdLibModules { chunk -> sink(chunk) }) }
    }

    override fun run(blocks: List<String>, stop: RunStop, printed: (block: Int, text: String) -> Unit): List<BlockRun> = synchronized(lock) {
        // A block that does not check (a mistyped name) fails alone: those before it run as the script they are.
        var count = blocks.size
        var failed: BlockError? = null
        while (true) {
            val script = Script(blocks.subList(0, count))
            val interpreter = try {
                KotliteInterpreter("notebook.kotl", script.text, environment.forProgram())
            } catch (problem: Throwable) {
                val position = positionOf(problem)
                val block = position?.let { script.blockOf(it.lineNum) } ?: (count - 1)
                failed = BlockError(messageOf(problem), position?.let { it.lineNum - script.firstLine[block] + 1 })
                count = block
                continue
            }
            val ran = script.run(interpreter, stop, printed)
            val checkFailure = failed
            return@synchronized List(blocks.size) { index ->
                when {
                    index < ran.size -> ran[index]
                    index == count && checkFailure != null && ran.size == count && ran.none { it.error != null } -> BlockRun(error = checkFailure)
                    else -> BlockRun(ran = false)
                }
            }
        }
        @Suppress("UNREACHABLE_CODE")
        emptyList()
    }

    /** [blocks] as one script, each on lines of its own, and which block each line is of. */
    private class Script(private val blocks: List<String>) {
        val firstLine = IntArray(blocks.size)
        val text: String

        init {
            val all = StringBuilder()
            var line = 1
            for ((index, block) in blocks.withIndex()) {
                firstLine[index] = line
                all.append(block)
                if (!block.endsWith('\n')) all.append('\n')
                line += block.count { it == '\n' } + if (block.endsWith('\n')) 0 else 1
            }
            text = all.toString()
        }

        fun blockOf(line: Int): Int {
            var block = 0
            while (block + 1 < blocks.size && firstLine[block + 1] <= line) block++
            return block
        }

        /** Runs it and says what each block did, up to the one that failed: what follows that did not run. */
        fun run(interpreter: com.sunnychung.lib.multiplatform.kotlite.Interpreter, stop: RunStop, printed: (block: Int, text: String) -> Unit): List<BlockRun> {
            if (blocks.isEmpty()) return emptyList()
            val outputs = Array(blocks.size) { StringBuilder() }
            val values = arrayOfNulls<String>(blocks.size)
            var block = 0
            var line = 1
            interpreter.topLevelObserver = object : TopLevelObserver {
                override fun before(position: SourcePosition) {
                    line = position.lineNum
                    block = blockOf(line)
                }

                override fun after(position: SourcePosition, value: RuntimeValue) {
                    values[blockOf(position.lineNum)] = if (value is UnitValue) null else runCatching { value.convertToString() }.getOrNull()
                }
            }
            val token = CancellationToken()
            stop.onStop { token.cancel() }
            sink = { chunk ->
                outputs[block].append(chunk)
                printed(block, chunk)
            }
            val error = try {
                interpreter.eval(token)
                null
            } catch (problem: Throwable) {
                val at = (problem as? ExecutionLimitException)?.position?.lineNum?.takeIf { blockOf(it) == block } ?: line
                BlockError(messageOf(problem), at - firstLine[block] + 1)
            } finally {
                sink = {}
            }
            val last = if (error == null) blocks.lastIndex else block
            return List(last + 1) { index ->
                // A block that failed gave nothing: what an earlier statement of it gave is not its value.
                BlockRun(outputs[index].toString(), if (error != null && index == block) null else values[index], if (index == block) error else null)
            }
        }
    }

    private fun positionOf(problem: Throwable): SourcePosition? = when (problem) {
        is SemanticException -> problem.position
        is ParseException -> problem.position
        is ExecutionLimitException -> problem.position
        else -> null
    }

    /** What went wrong, as the person reads it: kotl's own words, without the place it adds (the block shows the line). */
    private fun messageOf(problem: Throwable): String = when (problem) {
        is ExecutionLimitException -> when (problem.kind) {
            LimitKind.CANCELLED -> "Stopped"
            LimitKind.TIMEOUT -> "Stopped after $SECONDS seconds"
            LimitKind.ALLOCATION_BYTES -> "Stopped: it holds more than ${MEMORY_BYTES shr 20} MB"
            LimitKind.OUTPUT_BYTES -> "Stopped: it printed more than ${OUTPUT_BYTES shr 20} MB"
            else -> problem.message ?: "Stopped"
        }
        is SemanticException -> problem.detail
        is ParseException -> problem.detail
        is EvaluateRuntimeException -> problem.error.message ?: problem.message ?: "Failed"
        else -> problem.message?.takeIf { it.isNotBlank() } ?: (problem::class.simpleName ?: "Failed")
    }.replace(PLACE, "").trim()

    /** The place kotl ends a message with, as ` at [notebook.kotl:3:9]`. */
    private val PLACE = Regex("""\s+at \[[^\]]*:\d+:\d+]$""")
}
