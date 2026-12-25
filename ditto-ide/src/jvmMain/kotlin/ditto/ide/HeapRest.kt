package ditto.ide

import com.sun.management.HotSpotDiagnosticMXBean
import java.lang.management.ManagementFactory
import kotlin.concurrent.thread

/**
 * Gives the heap back to the system soon after the work that filled it is done: a Kotlin analysis and its usage counts
 * leave more than a gigabyte of garbage. Java's periodic collection (`-XX:G1PeriodicGCInterval`, JEP 346) takes a step of
 * it at each interval, which came to 50 s of a program left alone, frees only the regions with nothing in use, and goes on
 * for as long as the program idles. Here the whole heap is collected once, when no collection was needed for
 * [QUIET_MILLIS] and the program was still as long, which leaves it as small as the Java options have it
 * (`-XX:MaxHeapFreeRatio`), and then not again until there was work.
 *
 * That one collection stops everything for up to some tenths of a second, which a person turning a model in a plugin's
 * editor sees. While the program is in use, Java's own steps, of a few milliseconds, give back what they can instead.
 *
 * Only where the program's Java options ask for the periodic collection: the JVM of a host that embeds the editor is its own.
 */
object HeapRest {
    private const val INTERVAL = "G1PeriodicGCInterval"

    /** How long no collection was needed before the heap is given back, in milliseconds: short pauses in typing pass without one. */
    private const val QUIET_MILLIS = 10_000L

    /** How often that is looked at, in milliseconds. */
    private const val LOOK_MILLIS = 1_000L

    /** What is made between two looks where the program is in use, in bytes: left alone it makes some 10 KB, drawing makes hundreds. */
    private const val USE_BYTES = 64 * 1024L

    private val options by lazy { ManagementFactory.getPlatformMXBean(HotSpotDiagnosticMXBean::class.java) }
    private val threads = ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean
    private val collectors = ManagementFactory.getGarbageCollectorMXBeans()

    /** Collections until now, of every kind. */
    private fun collections(): Long = collectors.sumOf { it.collectionCount }

    private fun option(name: String): String? = runCatching { options.getVMOption(name).takeIf { it.isWriteable }?.value }.getOrNull()

    private val started by lazy {
        val interval = option(INTERVAL)?.toLongOrNull() ?: 0
        if (interval > 0) thread(name = "ditto heap rest", isDaemon = true) { follow(interval) }
    }

    /** Begins, once a process: with the first work that fills the heap (an analysis, a build's read, a plugin's editor opened). */
    fun start() = started

    /** Java's own collection in steps, each [interval] milliseconds; 0 for none. */
    private fun steps(interval: Long) = options.setVMOption(INTERVAL, interval.toString())

    private fun follow(interval: Long) {
        // The program's own periodic collection is left to this thread from here on.
        steps(0)
        var seen = collections()
        var made = threads?.totalThreadAllocatedBytes ?: 0
        var collected = System.nanoTime()
        var used = collected
        var rested = false
        var stepping = false
        while (true) {
            Thread.sleep(LOOK_MILLIS)
            val now = System.nanoTime()
            val allocated = threads?.totalThreadAllocatedBytes ?: 0
            if (allocated - made > USE_BYTES) used = now
            made = allocated
            val count = collections()
            if (count != seen) {
                seen = count
                rested = false
                // Its steps are no work of the program's.
                if (!stepping) collected = now
            }
            if (rested || now - collected < QUIET_MILLIS * 1_000_000) continue
            if (now - used >= QUIET_MILLIS * 1_000_000) {
                if (stepping) steps(0)
                stepping = false
                System.gc()
                seen = collections()
                rested = true
            } else if (!stepping) {
                stepping = true
                steps(interval)
            }
        }
    }
}
