package ditto.ide.code

import androidx.compose.runtime.snapshots.Snapshot
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class SharedStateTest {
    /** Set from another thread in the first composition ever to read it, before it reads it ([before]) or after. */
    private fun shownOnceSet(before: Boolean): List<Int> {
        val state = SharedState(0)
        val shown = Collections.synchronizedList(ArrayList<Int>())
        var first = true
        OffScreenScene(100, 100) {
            val sets = first
            first = false
            if (sets && before) thread { state.value = 1 }.join()
            shown += state.value
            if (sets && !before) thread { state.value = 1 }.join()
        }.use { scene -> scene.renderUntil("the value set meanwhile", System::nanoTime, limitSeconds = 10) { shown.last() == 1 } }
        return shown.toList().distinct()
    }

    @Test
    fun aValueSetInTheFirstCompositionThatReadsItIsShown() {
        assertEquals(listOf(1), shownOnceSet(before = true))
        assertEquals(listOf(0, 1), shownOnceSet(before = false))
    }

    @Test
    fun aCompositionUnderWayReadsAValueSetSinceItBegan() {
        val state = SharedState(0)
        val composing = Snapshot.takeMutableSnapshot()
        try {
            thread { state.value = 1 }.join()
            assertEquals(1, composing.enter { state.value })
        } finally {
            composing.dispose()
        }
    }

    @Test
    fun aStateMadeWhileACompositionIsUnderWayReadsThere() {
        val composing = Snapshot.takeMutableSnapshot()
        try {
            var made: SharedState<Int>? = null
            thread { made = SharedState(0).also { it.value = 1 } }.join()
            assertEquals(1, composing.enter { made!!.value })
        } finally {
            composing.dispose()
        }
    }

    @Test
    fun aCompositionShowsTheLastOfManyChangesFromManyThreads() {
        val state = SharedState(0)
        val shown = Collections.synchronizedList(ArrayList<Int>())
        OffScreenScene(100, 100) { shown += state.value }.use { scene ->
            val threads = Executors.newFixedThreadPool(4)
            repeat(4) { threads.execute { repeat(1_000) { state.update { it + 1 } } } }
            threads.shutdown()
            scene.renderUntil("every change", System::nanoTime, limitSeconds = 10) { shown.last() == 4_000 }
            threads.awaitTermination(10, TimeUnit.SECONDS)
        }
    }
}
