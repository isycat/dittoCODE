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
        val composing = Snapshot.takeMutableSnapshot()
        try {
            assertEquals(0, composing.enter { count.value })
            var changed = 0
            val watching = Snapshot.registerApplyObserver { _, _ -> changed++ }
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
