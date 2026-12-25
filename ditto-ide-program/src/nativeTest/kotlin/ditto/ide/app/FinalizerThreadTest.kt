package ditto.ide.app

import kotlin.test.Test
import kotlin.test.assertTrue

class FinalizerThreadTest {
    /** Were the object still held from the stack, the collection would have nothing to finalize and start no thread. */
    @Test
    fun theCollectionFindsAnObjectToFinalize() {
        assertTrue(finalizeOne())
    }
}
