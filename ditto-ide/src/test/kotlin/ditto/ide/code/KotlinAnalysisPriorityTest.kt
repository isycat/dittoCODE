package ditto.ide.code

import ditto.ide.code.kotlin.analysisThreads
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

/**
 * The Kotlin analysis' thread runs at normal priority, never below: a safepoint or handshake waits for every Java
 * thread, and the analysis' thread at the lowest priority, passed over while the machine was busy as it started, held
 * the interface for 2.5 s as a code view opened. Made from a thread above normal, so a priority taken from whoever
 * started the thread does not pass for one set.
 */
class KotlinAnalysisPriorityTest {
    @Test
    fun analysisThreadRunsAtNormalPriority() {
        val made = CompletableFuture<Thread>()
        Thread { made.complete(analysisThreads.newThread {}) }.apply {
            priority = Thread.MAX_PRIORITY
            start()
            join()
        }
        assertEquals(Thread.NORM_PRIORITY, made.get(10, TimeUnit.SECONDS).priority)
    }
}
