package demo.core

import kotlin.test.Test
import kotlin.test.assertEquals

class LockTest {
    @Test fun locks() {
        val lock = Lock()
        assertEquals(2, lock.with { secretOf() })
        assertEquals("X", sample().upper().take(1))
        assertEquals(0, lock.holdCount)
    }
}
