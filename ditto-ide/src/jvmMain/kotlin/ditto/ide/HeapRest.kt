package ditto.ide

import com.sun.management.HotSpotDiagnosticMXBean
import java.lang.management.ManagementFactory
import kotlin.concurrent.thread

/**
 * Gives the heap back to the system soon after the work that filled it is done: a Kotlin analysis and its usage counts
 * leave more than a gigabyte of garbage. Java's periodic collection alone (`-XX:G1PeriodicGCInterval`, JEP 346) takes a
 * step of it at each interval, which came to 50 s of a program left alone, and then goes on collecting every few seconds
 * for as long as the program idles. Here the steps, a few milliseconds each, are taken one after another once no
 * collection was needed for [QUIET_MILLIS], down to a heap as small as the Java options have it (`-XX:MaxHeapFreeRatio`),
 * and then none until there was work again.
 *
 * Only where the program's Java options ask for the periodic collection: the JVM of a host that embeds the editor is its own.
 */
internal object HeapRest {
    private const val INTERVAL = "G1PeriodicGCInterval"

    /** How long no collection was needed before the heap is given back, in milliseconds: also how often that is looked at. */
    private const val QUIET_MILLIS = 2_000L

    /** Between the steps as the heap is given back, in milliseconds. */
    private const val STEP_MILLIS = 200L

    /** The longest the heap is given back for at a time, in milliseconds. */
    private const val REST_MILLIS = 15_000L

    /** How much smaller a cycle leaves the heap for another to be worth its time, in percent. */
    private const val WORTH = 5

    private val options by lazy { ManagementFactory.getPlatformMXBean(HotSpotDiagnosticMXBean::class.java) }
    private val collectors = ManagementFactory.getGarbageCollectorMXBeans()

    /** Collections until now, of every kind. */
    private fun collections(): Long = collectors.sumOf { it.collectionCount }

    /** Whole marking cycles until now, each two pauses (Remark, which makes the heap smaller where it may be, and Cleanup). */
    private fun cycles(): Long = collectors.filter { it.name == "G1 Concurrent GC" }.sumOf { it.collectionCount } / 2

    private fun committed(): Long = Runtime.getRuntime().totalMemory()

    private fun option(name: String): String? = runCatching { options.getVMOption(name).takeIf { it.isWriteable }?.value }.getOrNull()

    private val started by lazy {
        val interval = option(INTERVAL)?.toLongOrNull() ?: 0
        if (interval > 0) thread(name = "ditto heap rest", isDaemon = true) { follow() }
    }

    /** Begins, once a process. */
    fun start() = started

    private fun follow() {
        // The program's own periodic collection is left to this thread from here on.
        options.setVMOption(INTERVAL, "0")
        var seen = -1L
        var rested = false
        while (true) {
            Thread.sleep(QUIET_MILLIS)
            val now = collections()
            if (now != seen) { seen = now; rested = false; continue }
            if (rested) continue
            giveBack()
            seen = collections()
            rested = true
        }
    }

    /** Marks and collects, a step after another, until a whole cycle leaves the heap about as large as the one before. */
    private fun giveBack() {
        try {
            options.setVMOption(INTERVAL, STEP_MILLIS.toString())
            val end = System.nanoTime() + REST_MILLIS * 1_000_000
            var cycle = cycles()
            var before = Long.MAX_VALUE
            while (System.nanoTime() < end) {
                Thread.sleep(STEP_MILLIS)
                val now = cycles()
                if (now == cycle) continue
                cycle = now
                val size = committed()
                if (size > before / 100 * (100 - WORTH)) break
                before = size
            }
        } finally {
            options.setVMOption(INTERVAL, "0")
        }
    }
}
