package ditto.ide.python

import ditto.ide.BlockError
import ditto.ide.BlockPicture
import ditto.ide.BlockRun
import ditto.ide.BlockValue
import ditto.ide.BlockVariable
import ditto.ide.CodeIntelligence
import ditto.ide.CodeRunner
import ditto.ide.Disk
import ditto.ide.RunStop
import ditto.ide.code.Programs
import ditto.ide.code.findProgram
import ditto.ide.ioDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import toolkit.files.FilePath
import toolkit.shell.ChildProcess
import kotlin.io.encoding.Base64

/**
 * Runs Python's blocks with the machine's own Python, in their document's directory, as a terminal there would: the
 * environment of that directory or one above it (`.venv`, `venv`), else the `PATH`'s. A new Python for each run, which
 * ends with it ([PYTHON_DRIVER]). It can do all a program can, so it runs only as the person asks.
 */
internal object PythonRunner : CodeRunner {
    override val contained: Boolean get() = false

    /** How much a run may print: 16 MB. */
    private const val OUTPUT_BYTES = 16 shl 20

    /** How long it has to end by itself once stopped. */
    private const val ENDS_WITHIN_MS = 2_000L

    override fun run(blocks: List<String>, stop: RunStop, directory: FilePath?): List<BlockRun> {
        if (blocks.isEmpty()) return emptyList()
        var old: String? = null
        for (command in commands(directory)) {
            val ran = Run(blocks, stop, directory)
            ran.with(command)
            if (ran.began) return ran.done
            if (stop.isStopped) return listOf(BlockRun(error = BlockError("Stopped")))
            if (ran.old != null) old = ran.old
        }
        val why = if (old != null) "Python $old is too old: it takes 3.8 or newer" else "Python was not found. Install it from python.org, or put it on the PATH"
        return listOf(BlockRun(error = BlockError(why)))
    }

    /** The environments (`.venv`, `venv`) a file in [directory] has: its own, then those above it. */
    internal fun environments(directory: FilePath?): List<FilePath> =
        generateSequence(directory) { it.parent }.flatMap { at -> listOf(".venv", "venv").map(at::resolve) }
            .filter { Disk.isFile(it.resolve("pyvenv.cfg")) }.toList()

    /** The program [name] of [environment], by path; null where it has none. */
    internal fun programIn(environment: FilePath, name: String): String? =
        (if (Disk.windows) environment.resolve("Scripts").resolve("$name.exe") else environment.resolve("bin").resolve(name))
            .takeIf(Disk::isFile)?.let(Programs::systemPath)

    override fun intelligence(directory: FilePath?): CodeIntelligence? = directory?.let(::PythonBlocks)

    /** What may start Python for a document in [directory], first the one to take. */
    internal fun commands(directory: FilePath?): List<List<String>> {
        val found = environments(directory).mapNotNull { programIn(it, "python") }.mapTo(ArrayList()) { listOf(it) }
        // On Windows `python3` is mostly the Store's stand-in, and `py` the launcher python.org installs.
        for (name in if (Disk.windows) listOf("python", "py", "python3") else listOf("python3", "python")) findProgram(name)?.let { found += listOf(it) }
        return found
    }

    /** One run of [blocks] with one Python. */
    private class Run(val blocks: List<String>, val stop: RunStop, val directory: FilePath?) {
        /** Whether that was a Python that runs them. */
        var began = false
            private set

        /** Its version, where it is one too old to. */
        var old: String? = null
            private set
        val done = ArrayList<BlockRun>()

        /** Whether its Python ended, and is let go of. */
        @kotlin.concurrent.Volatile
        private var over = false

        fun with(command: List<String>) {
            // No double quote or line break in the arguments, which Windows' programs each read their own way: the driver
            // comes on the input, all of it read through `heard`, so nothing written waits in another reader.
            val process = ChildProcess.start(
                command + listOf("-c", "import os,json;heard=os.fdopen(os.dup(0),'rb');exec(json.loads(heard.readline()))"), directory, mapOf("MPLBACKEND" to "agg"),
            ) ?: return
            val watch = CoroutineScope(ioDispatcher)
            try {
                // Only written to its own errors before it is Python that runs; read so it never waits on them.
                watch.launch { drain(process) }
                val program = buildJsonObject {
                    put("most", OUTPUT_BYTES)
                    putJsonArray("blocks") { blocks.forEach { add(JsonPrimitive(it)) } }
                }
                process.write((ascii(JsonPrimitive(PYTHON_DRIVER)) + "\n" + ascii(program) + "\n").encodeToByteArray())
                stop.onStop {
                    watch.launch {
                        if (over) return@launch
                        process.write("stop\n".encodeToByteArray())
                        delay(ENDS_WITHIN_MS)
                        if (!over && process.exitCode == null) process.end()
                    }
                }
                val lines = Lines(process)
                while (true) hear(lines.next() ?: break)
                process.closeInput()
                val exit = process.waitFor()
                if (began && done.size < blocks.size && done.lastOrNull()?.error == null) {
                    done += BlockRun(error = BlockError(if (stop.isStopped) "Stopped" else "Python ended before the block did (exit code $exit)"))
                }
            } finally {
                over = true
                if (process.exitCode == null) process.end()
                watch.cancel()
                process.close()
            }
        }

        private fun hear(line: String) {
            val said = runCatching { Json.parseToJsonElement(line).jsonObject }.getOrNull() ?: return
            if ("python" in said) began = true
            said["old"]?.let { old = it.jsonPrimitive.content }
            if ("block" !in said) return
            val error = said.of("error")?.let { BlockError(it["message"]!!.jsonPrimitive.content, it["line"]?.jsonPrimitive?.intOrNull) }
            val pictures = (said["pictures"] as? JsonArray).orEmpty().map { it.jsonObject }
                .map { BlockPicture(it["type"]!!.jsonPrimitive.content, Base64.Mime.decode(it["data"]!!.jsonPrimitive.content)) }
            val variables = (said["variables"] as? JsonArray).orEmpty().map { it.jsonObject }
                .map { BlockVariable(it["name"]!!.jsonPrimitive.content, it["type"]!!.jsonPrimitive.content, it["value"]!!.jsonPrimitive.content) }
            done += BlockRun(said["output"]!!.jsonPrimitive.content, said.of("value")?.let(::valueOf), error, pictures = pictures, variables = variables)
        }

        private fun valueOf(value: JsonObject): BlockValue? {
            value["text"]?.let { return BlockValue.Text(it.jsonPrimitive.content) }
            value["markdown"]?.let { return BlockValue.Markdown(it.jsonPrimitive.content) }
            val table = value.of("table") ?: return null
            fun texts(of: JsonElement) = of.jsonArray.map { it.jsonPrimitive.contentOrNull.orEmpty() }
            return BlockValue.Table(texts(table["columns"]!!), table["rows"]!!.jsonArray.map(::texts), table["more"]!!.jsonPrimitive.int)
        }

        private fun JsonObject.of(name: String): JsonObject? = this[name] as? JsonObject
    }

    private fun drain(process: ChildProcess) {
        val buffer = ByteArray(1 shl 12)
        while (process.readErrors(buffer) >= 0) Unit
    }

    /** [json] in ASCII alone, whatever its program takes its input to be. */
    private fun ascii(json: JsonElement): String = buildString {
        for (c in json.toString()) if (c.code < 0x80) append(c) else append("\\u").append(c.code.toString(16).padStart(4, '0'))
    }

    /** What [process] writes, a line at a time. */
    private class Lines(private val process: ChildProcess) {
        private val buffer = ByteArray(1 shl 16)
        private var at = 0
        private var end = 0

        fun next(): String? {
            val line = StringBuilder()
            while (true) {
                if (at == end) {
                    end = process.read(buffer)
                    at = 0
                    if (end < 0) {
                        end = 0
                        return line.toString().ifEmpty { null }
                    }
                }
                // Its JSON is ASCII: a byte is a character.
                while (at < end) {
                    val c = buffer[at++].toInt()
                    if (c == '\n'.code) return line.toString()
                    line.append(c.toChar())
                }
            }
        }
    }
}
