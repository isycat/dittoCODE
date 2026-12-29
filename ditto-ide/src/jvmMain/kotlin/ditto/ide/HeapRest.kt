package ditto.ide

import com.sun.management.HotSpotDiagnosticMXBean
import java.lang.management.ManagementFactory
import kotlin.concurrent.thread

/**
 * Gives the heap back to the system soon after the work that filled it is done: a Kotlin analysis and its usage counts
 * leave more than a gigabyte of garbage.
 *
 * While the program is in use, Java's periodic collection gives it back in steps (`-XX:G1PeriodicGCInterval`, JEP 346):
 * each stops everything for a few milliseconds, and G1 takes one only where no other collection ran for the interval.
 * A plugin's editor whose model moves keeps the program in use for as long as it is open, so the steps are left on
 * throughout. It takes some twelve of them to get through a load's garbage, a minute at the options' five seconds: after
 * work they come each [WORKED_INTERVAL] instead.
 *
 * The steps go on for as long as the program idles and free only part of it. So once it is still, the whole heap is
 * collected once, which leaves it as small as the Java options have it (`-XX:MaxHeapFreeRatio`), and then no step is
 * taken until there was work. That one collection stops everything for up to some tenths of a second, which a person
 * turning a model would see: it waits for [QUIET_MILLIS] without use.
 *
 * Only where the program's Java options ask for the periodic collection: the JVM of a host that embeds the editor is its own.
 */
object HeapRest {
    private const val INTERVAL = "G1PeriodicGCInterval"

    /** How long the program is still before the whole heap is collected, in milliseconds: short pauses in typing pass without it. */
    private const val QUIET_MILLIS = 10_000L

    /** How often that is looked at, in milliseconds. */
    private const val LOOK_MILLIS = 1_000L

    /** What is made between two looks where the program is in use, in bytes: left alone it makes some 10 KB, drawing makes hundreds. */
    private const val USE_BYTES = 64 * 1024L

    /** How often the steps come after work, in milliseconds, and for how long after it. */
    private const val WORKED_INTERVAL = 1_000L
    private const val WORKED_MILLIS = 60_000L

    /** When work that fills the heap last began. */
    @Volatile
    private var worked = 0L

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

    /** Said as work that fills the heap begins (an analysis, a build's read, a plugin's editor opened); the first begins this. */
    fun start() {
        worked = System.nanoTime()
        started
    }

    /** Java's own collection in steps, each [interval] milliseconds; 0 for none. */
    private fun steps(interval: Long) = options.setVMOption(INTERVAL, interval.toString())

    private fun follow(interval: Long) {
        var seen = collections()
        var made = threads?.totalThreadAllocatedBytes ?: 0
        var used = System.nanoTime()
        var rested = false
        var stepping = interval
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
            }
            if (!rested && now - used >= QUIET_MILLIS * 1_000_000) {
                steps(0)
                stepping = 0
                System.gc()
                seen = collections()
                rested = true
            } else if (!rested) {
                val wanted = if (now - worked < WORKED_MILLIS * 1_000_000) minOf(WORKED_INTERVAL, interval) else interval
                if (wanted != stepping) {
                    steps(wanted)
                    stepping = wanted
                }
            }
        }
    }
}
