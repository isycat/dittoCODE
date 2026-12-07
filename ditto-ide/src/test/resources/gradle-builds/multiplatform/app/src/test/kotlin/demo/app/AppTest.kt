package demo.app

import kotlin.test.Test
import kotlin.test.assertEquals

class AppTest {
    @Test fun runs() {
        assertEquals("FIXTURE", fixturePerson().upper().take(7))
        assertEquals(2, demo.lib.guarded())
        internalOfApp()
    }
}
