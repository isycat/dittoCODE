package ditto.ide

import com.sun.management.HotSpotDiagnosticMXBean
import java.lang.management.ManagementFactory
import kotlin.concurrent.thread

/**
 * Gives the heap back to the system soon after the work that filled it is done: a Kotlin analysis and its usage counts
 * leave more than a gigabyte of garbage. Java's periodic collection (`-XX:G1PeriodicGCInterval`, JEP 346) takes a step of
 * it at each interval, which came to 50 s of a program left alone, frees only the regions with nothing in use, and goes on
 * for as long as the program idles. Here the whole heap is collected once, when no collection was needed for
 * [QUIET_MILLIS], which leaves it as small as the Java options have it (`-XX:MaxHeapFreeRatio`), and then not again until
 * there was work.
 *
 * Only where the program's Java options ask for the periodic collection: the JVM of a host that embeds the editor is its own.
 */
internal object HeapRest {
    private const val INTERVAL = "G1PeriodicGCInterval"

    /** How long no collection was needed before the heap is given back, in milliseconds: short pauses in typing pass without one. */
    private const val QUIET_MILLIS = 10_000L

    /** How often that is looked at, in milliseconds. */
    private const val LOOK_MILLIS = 1_000L

    private val options by lazy { ManagementFactory.getPlatformMXBean(HotSpotDiagnosticMXBean::class.java) }
    private val collectors = ManagementFactory.getGarbageCollectorMXBeans()

    /** Collections until now, of every kind. */
    private fun collections(): Long = collectors.sumOf { it.collectionCount }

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
        var seen = collections()
        var since = System.nanoTime()
        var rested = false
        while (true) {
            Thread.sleep(LOOK_MILLIS)
            val now = collections()
            if (now != seen) {
                seen = now
                since = System.nanoTime()
                rested = false
            } else if (!rested && System.nanoTime() - since >= QUIET_MILLIS * 1_000_000) {
                System.gc()
                seen = collections()
                rested = true
            }
        }
    }
}
