package ditto.ide.gradle

import ditto.ide.GradleAsks
import ditto.ide.GradleRunner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.atomic.AtomicLong

/** One run of Gradle asked of another Java: [root]'s model read, or its [tasks] run where any are named. */
private class GradleAsk(val root: String, val tasks: List<String>, val edited: Boolean) {
    fun toBytes(): ByteArray = bytes { text(root); strings(tasks); writeBoolean(edited) }

    companion object {
        fun of(bytes: ByteArray): GradleAsk = DataInputStream(bytes.inputStream()).run { GradleAsk(text(), strings(), readBoolean()) }
    }
}

private fun bytes(write: DataOutputStream.() -> Unit): ByteArray = ByteArrayOutputStream().also { DataOutputStream(it).apply(write).flush() }.toByteArray()

private fun DataOutputStream.strings(strings: List<String>) {
    writeInt(strings.size)
    strings.forEach(::text)
}

private fun DataInputStream.strings(): List<String> = List(readInt()) { text() }

// As bytes of any length: writeUTF takes 64 KB at most, and what Gradle printed can be longer.
private fun DataOutputStream.text(text: String) = text.encodeToByteArray().let { writeInt(it.size); write(it) }

private fun DataInputStream.text(): String = readNBytes(readInt()).decodeToString()

private const val MODEL = 0
private const val RAN = 1
private const val FAILED = 2

/** [GradleRuns] where this is no Java: each run is given to whoever serves the program ([asks]), which has a Java run it ([JvmGradleRunner]). */
internal object AskedGradle : GradleRuns {
    private val asked = Channel<GradleAsks.Ask>(Channel.UNLIMITED)
    private val waiting = ConcurrentHashMap<Long, CompletableFuture<ByteArray>>()
    private val ids = AtomicLong()

    // When each build was last read, by System.nanoTime: its daemon waits for another read from then on.
    private val readEnded = ConcurrentHashMap<Path, Long>()

    val asks: GradleAsks = object : GradleAsks {
        override suspend fun next() = asked.receive()

        override suspend fun answered(id: Long, answer: ByteArray, failure: String?) {
            val run = waiting.remove(id) ?: return
            if (failure != null) run.completeExceptionally(GradleRunFailure(failure)) else run.complete(answer)
        }
    }

    private fun run(root: Path, tasks: List<String>, wanted: () -> Boolean): GradleModel? {
        check(wanted()) { "The build is no longer open" }
        val id = ids.incrementAndGet()
        val answer = CompletableFuture<ByteArray>().also { waiting[id] = it }
        asked.trySend(GradleAsks.Ask(id, GradleAsk(root.toString(), tasks, GradleSync.edited).toBytes()))
        // That Java stops a run that takes too long, and the program says where it could not be asked.
        val bytes = try {
            answer.get()
        } catch (failure: ExecutionException) {
            throw failure.cause ?: failure
        }
        return DataInputStream(bytes.inputStream()).run {
            when (readInt()) {
                MODEL -> checkNotNull(GradleModel.read(this)) { "The program's Java wrote the build's model in another format" }
                RAN -> null
                else -> throw GradleRunFailure(text(), scripts = List(readInt()) { GradleModel.Script(text(), strings(), strings()) })
            }
        }
    }

    override fun read(root: Path, wanted: () -> Boolean): GradleModel = try {
        checkNotNull(run(root, emptyList(), wanted))
    } finally {
        readEnded[root] = System.nanoTime()
    }

    override fun make(root: Path, tasks: List<String>, wanted: () -> Boolean) {
        run(root, tasks, wanted)
    }

    override fun waits(root: Path): Boolean = readEnded[root]?.let { System.nanoTime() - it < GradleSync.idleMillis(root) * 1_000_000 } == true

    override fun edited() {
        GradleSync.edited = true
    }

    // That Java's own to do ([GradleBuilds]' checks there).
    override fun freeIdle() = Unit

    // They end with that Java, which ends with the program.
    override fun stopDaemons() = Unit
}

/** [GradleRunner] on the JVM, for a program whose analysis is a library beside it: Gradle run by its Tooling API ([GradleTooling]). */
internal class JvmGradleRunner : GradleRunner {
    override suspend fun run(ask: ByteArray): ByteArray = withContext(Dispatchers.IO) {
        val asked = GradleAsk.of(ask)
        // Follows no build here, and frees what the runs hold once they are over.
        GradleBuilds.follow()
        if (asked.edited) GradleTooling.edited()
        val root = Path.of(asked.root)
        try {
            if (asked.tasks.isEmpty()) GradleTooling.read(root) { true }.let { model -> bytes { writeInt(MODEL); model.write(this) } }
            else GradleTooling.make(root, asked.tasks) { true }.let { bytes { writeInt(RAN) } }
        } catch (failure: Exception) {
            bytes {
                writeInt(FAILED)
                text(failure.message ?: failure.toString())
                val scripts = (failure as? GradleRunFailure)?.scripts.orEmpty()
                writeInt(scripts.size)
                for (script in scripts) { text(script.file); strings(script.classpath); strings(script.imports) }
            }
        }
    }
}
