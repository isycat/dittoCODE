package ditto.ide.textmate

import androidx.compose.runtime.snapshots.Snapshot
import kotlin.concurrent.thread
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class SharedCountTest {
    @Test
    fun aCountFirstAddedToOnAnotherThreadWhileTheInterfaceComposesReadsThere() {
        val count = SharedCount()
        // A composition reads in a snapshot taken when it began.
        val composing = Snapshot.takeMutableSnapshot()
        try {
            thread { count.add() }.join()
            assertEquals(1, composing.enter { count.value })
        } finally {
            composing.dispose()
        }
    }

    @Test
    fun whatReadTheCountIsToldOnceItIsAddedToOnAnotherThread() {
        val count = SharedCount()
        // What the composition reads, as Compose's recomposer records it to know what to compose again.
        val read = ArrayList<Any>()
        val composing = Snapshot.takeMutableSnapshot(readObserver = { read += it })
        try {
            assertEquals(0, composing.enter { count.value })
            // Changes applied that touch what it read: the observer hears every snapshot applied in the process,
            // other tests' and the global snapshot's among them, so only those touching it are its.
            val watched = read.toList()
            var changed = 0
            val watching = Snapshot.registerApplyObserver { applied, _ -> if (applied.any { a -> watched.any { it === a } }) changed++ }
            try {
                thread { count.add(); count.add() }.join()
                assertEquals(2, changed, "each add tells what read it")
                assertEquals(0, composing.enter { count.value }, "a composition under way keeps what it began with")
                assertEquals(2, Snapshot.takeSnapshot().run { try { enter { count.value } } finally { dispose() } })
            } finally {
                watching.dispose()
            }
        } finally {
            composing.dispose()
        }
    }
}
