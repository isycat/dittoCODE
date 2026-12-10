package demo.core

import kotlin.test.Test
import kotlin.test.assertEquals

class LockTest {
    @Test fun locks() {
        val lock = Lock()
        assertEquals(2, lock.with { secretOf() })
        assertEquals("X", sample().upper().take(1))
        assertEquals(0, lock.holdCount)
        assertEquals(2, demo.lib.guarded(lock))
        assertEquals(1, coreSecret(demo.shared.Affection(1)))
    }
}
