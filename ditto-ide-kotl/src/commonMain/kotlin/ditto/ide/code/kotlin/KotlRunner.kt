package ditto.ide.code.kotlin

import com.sunnychung.lib.multiplatform.kotlite.Interpreter
import com.sunnychung.lib.multiplatform.kotlite.KotliteInterpreter
import com.sunnychung.lib.multiplatform.kotlite.error.EvaluateRuntimeException
import com.sunnychung.lib.multiplatform.kotlite.error.ExecutionLimitException
import com.sunnychung.lib.multiplatform.kotlite.error.LimitKind
import com.sunnychung.lib.multiplatform.kotlite.error.ParseException
import com.sunnychung.lib.multiplatform.kotlite.error.SemanticException
import com.sunnychung.lib.multiplatform.kotlite.model.ASTNode
import com.sunnychung.lib.multiplatform.kotlite.model.CancellationToken
import com.sunnychung.lib.multiplatform.kotlite.model.ExecutionEnvironment
import com.sunnychung.lib.multiplatform.kotlite.model.RuntimeValue
import com.sunnychung.lib.multiplatform.kotlite.model.SandboxPolicy
import com.sunnychung.lib.multiplatform.kotlite.model.ScriptNode
import com.sunnychung.lib.multiplatform.kotlite.model.SourcePosition
import com.sunnychung.lib.multiplatform.kotlite.model.UnitValue
import com.sunnychung.lib.multiplatform.kotlite.stdlib.AllStdLibModules
import ditto.ide.BlockError
import ditto.ide.BlockRun
import ditto.ide.BlockValue
import ditto.ide.BlockVariable
import ditto.ide.CodeIntelligence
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
    private val INTELLIGENCE: CodeIntelligence by lazy { KotlIntelligence("notebook.kotl", listOf(KotlBlocks)) }
    override fun intelligence(directory: toolkit.files.FilePath?): CodeIntelligence = INTELLIGENCE

    /** The longest a run takes, and the most it holds and prints. */
    private const val SECONDS = 30
    private const val MEMORY_BYTES = 256L shl 20
    private const val OUTPUT_BYTES = 1L shl 20

    private val lock = SynchronizedObject()

    /** Where the running script's output goes: one run at a time ([lock]). */
    private var sink: (String) -> Unit = {}

    private val environment: ExecutionEnvironment by lazy {
        // kotl's sandbox with these bounds in place of its own, which end a loop at a million steps and a run at 5 s. They
        // can't be had by widening the sandbox, or by narrowing to it: that takes its own bounds again. So this narrows the
        // policy without bounds to all that the sandbox denies, and to these.
        val sandbox = SandboxPolicy.defaults()
        val policy = SandboxPolicy.trusted().narrow {
            callDepth = sandbox.callDepth
            evaluatorDepth = sandbox.evaluatorDepth
            frontendLimits = sandbox.frontendLimits
            allowUnsafeRegex = false
            allowAmbientRandom = false
            allowUninterruptibleBindings = false
            sanitizeHostExceptions = true
            allocationBytes = MEMORY_BYTES
            outputBytes = OUTPUT_BYTES
            timeoutMillis = SECONDS * 1000L
        }
        ExecutionEnvironment.trusted(policy) {
            install(AllStdLibModules { chunk -> sink(chunk) })
            install(KotlBlocks)
        }
    }

    override fun run(blocks: List<String>, stop: RunStop, directory: toolkit.files.FilePath?): List<BlockRun> = synchronized(lock) {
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
            val ran = script.run(interpreter, stop)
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

        /** Runs it a statement at a time and says what each block did, up to the one that failed: what follows that did not run. */
        fun run(interpreter: Interpreter, stop: RunStop): List<BlockRun> {
            if (blocks.isEmpty()) return emptyList()
            val outputs = Array(blocks.size) { StringBuilder() }
            val values = arrayOfNulls<BlockValue>(blocks.size)
            var block = 0
            var line = 1
            val token = CancellationToken()
            stop.onStop { token.cancel() }
            sink = { chunk -> outputs[block].append(chunk) }
            var variables = emptyList<BlockVariable>()
            val error = try {
                interpreter.withInvocation(token) {
                    val globals = interpreter.symbolTable()
                    val done = ArrayList<ASTNode>()
                    try {
                        for (statement in (interpreter.rootNode as ScriptNode).nodes) {
                            line = statement.position.lineNum
                            block = blockOf(line)
                            done += statement
                            values[block] = (with(interpreter) { statement.eval() } as? RuntimeValue)?.let { valueOf(it, interpreter) }
                        }
                    } finally {
                        // What a variable's own `toString` prints is no block's.
                        sink = {}
                        variables = KotlVariables.of(done, globals)
                    }
                }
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
                BlockRun(outputs[index].toString(), if (error != null && index == block) null else values[index], if (index == block) error else null, variables = if (index == last) variables else emptyList())
            }
        }
    }

    /** What [value] shows as; null where it is none. A property or a `toString` of the script's that fails leaves it out. */
    private fun valueOf(value: RuntimeValue, interpreter: Interpreter): BlockValue? = when (value) {
        is UnitValue -> null
        else -> KotlBlocks.markdownOf(value)?.let(BlockValue::Markdown)
            ?: runCatching { KotlTables.of(value, interpreter) }.getOrNull()
            ?: runCatching { BlockValue.Text(value.convertToString()) }.getOrNull()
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
