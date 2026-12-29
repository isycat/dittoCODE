package ditto.ide

import java.lang.management.ManagementFactory
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.io.path.deleteIfExists
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The heap given back once the work that filled it is done ([HeapRest]), each case in a JVM of its own, with the options it is started with. */
class HeapRestTest {
    private val shipped = arrayOf("-Xmx1g", "-XX:InitialHeapSize=512m", "-XX:MinHeapSize=16m", "-XX:+UseG1GC", "-XX:G1PeriodicGCInterval=5000", "-XX:MinHeapFreeRatio=5", "-XX:MaxHeapFreeRatio=10")

    @Test
    fun theHeapIsGivenBackOnceTheWorkIsDone() = assertEquals("given back, then left alone", run(*shipped))

    /** The collection that stops the program waits for a person's use of it (a model turned) to end. */
    @Test
    fun theProgramIsNotStoppedWhileInUse() =
        assertEquals("not stopped in use\ngiven back, then left alone", run(*shipped, "-Dditto.test.use=true"))

    /** A plugin's model that moves keeps the program in use for as long as it is open: what its load left is given back all the same, and soon. */
    @Test
    fun whatALoadLeftIsGivenBackWhileAModelMoves() = assertEquals("given back while moving", run(*shipped, "-Dditto.test.moving=true"))

    @Test
    fun aHostsOwnJvmIsLeftAsItIs() = assertEquals("not followed", run("-Xmx1g", "-XX:+UseG1GC"))

    private fun run(vararg options: String): String {
        val arguments = Files.createTempFile("heap-rest", ".args")
        val output = Files.createTempFile("heap-rest", ".txt")
        val collections = Files.createTempFile("heap-rest", ".gc")
        try {
            // In a file: the class path is longer than a command line may be on Windows.
            Files.writeString(arguments, "-cp\n\"" + System.getProperty("java.class.path").replace("\\", "\\\\") + "\"\n")
            val java = Path.of(System.getProperty("java.home"), "bin", "java").toString()
            val program = ProcessBuilder(listOf(java) + options + "-Xlog:gc:file=$collections" + "@$arguments" + HeapRestProgram::class.java.name)
                .redirectError(ProcessBuilder.Redirect.DISCARD).redirectOutput(output.toFile()).start()
            assertTrue(program.waitFor(180, TimeUnit.SECONDS).also { if (!it) program.destroyForcibly() }, "the program ended")
            val said = Files.readString(output).trim().replace("\r\n", "\n")
            // Shown with a failure, which on a loaded machine its collections alone explain.
            if ("minute" in said || "stopped " in said || "still " in said) println(Files.readString(collections))
            return said
        } finally {
            arguments.deleteIfExists()
            output.deleteIfExists()
            collections.deleteIfExists()
        }
    }
}

/** Fills most of its heap, lets go of all but a little, and says what became of the heap. */
internal object HeapRestProgram {
    @Volatile
    private var drawn: ByteArray? = null

    @JvmStatic
    fun main(arguments: Array<String>) {
        HeapRest.start()
        if (System.getProperty("ditto.test.moving") != null) return println(moving())
        // Small objects, as an analysis makes, so regions are left partly in use.
        val kept = keptOf(6_000_000, 100)
        val filled = Runtime.getRuntime().totalMemory()
        if (Thread.getAllStackTraces().keys.none { it.name == "ditto heap rest" }) return println("not followed")
        // Used for longer than it takes to rest, drawing as an editor does.
        if (System.getProperty("ditto.test.use") != null) {
            fun stops() = ManagementFactory.getGarbageCollectorMXBeans().single { "Old" in it.name }.collectionCount
            val before = stops()
            // By the clock: a sleep takes twice as long on macOS' machines.
            val until = System.nanoTime() + 18_000_000_000L
            while (System.nanoTime() < until) { Thread.sleep(100); drawn = ByteArray(40_000) }
            println(if (stops() == before) "not stopped in use" else "stopped ${stops() - before} times in use")
        }
        fun collections() = ManagementFactory.getGarbageCollectorMXBeans().sumOf { it.collectionCount }
        // Small, and no longer collected: for longer than the options' own interval.
        var seen = collections()
        var since = System.nanoTime()
        val end = since + 60_000_000_000L
        while (Runtime.getRuntime().totalMemory() > filled / 4 || System.nanoTime() - since < 7_000_000_000L) {
            if (System.nanoTime() > end) return println("after a minute ${Runtime.getRuntime().totalMemory() shr 20} MB of ${filled shr 20}, last collected ${(System.nanoTime() - since) / 1_000_000} ms ago")
            Thread.sleep(100)
            collections().let { if (it != seen) { seen = it; since = System.nanoTime() } }
        }
        check(kept.size == 60_000)
        println("given back, then left alone")
    }

    /**
     * Makes [count] small objects and keeps one in every [step]. In a function of its own, whose end lets go of the rest:
     * one that waits after its loop holds them for as long as it is interpreted, which on a loaded machine is long.
     */
    private fun keptOf(count: Int, step: Int): List<ByteArray> {
        val all = List(count) { ByteArray(80) }
        return all.indices.step(step).mapTo(ArrayList()) { all[it] }
    }

    /** Loads a model, its parts scattered among the load's garbage, then draws it moving, and says what became of the heap. */
    private fun moving(): String {
        val kept = keptOf(3_000_000, 5)
        val memory = ManagementFactory.getMemoryMXBean()
        fun held() = memory.heapMemoryUsage.used shr 20
        val loaded = held()
        val end = System.nanoTime() + 35_000_000_000L
        // About what is kept: 600000 arrays of 96 bytes and their list.
        while (held() > 110) {
            if (System.nanoTime() > end) return "still ${held()} MB of $loaded after 35 s"
            Thread.sleep(16)
            drawn = ByteArray(2_000)
        }
        check(kept.size == 600_000)
        return "given back while moving"
    }
}
