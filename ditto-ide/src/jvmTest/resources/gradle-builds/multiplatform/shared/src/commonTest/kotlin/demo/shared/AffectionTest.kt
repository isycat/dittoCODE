package demo.shared

import kotlin.test.Test
import kotlin.test.assertEquals

class AffectionTest {
    @Test fun raises() {
        val affection = Affection(1)
        affection.raise(2)
        assertEquals(3, affection.current.value)
        affection.secret()
    }
}
