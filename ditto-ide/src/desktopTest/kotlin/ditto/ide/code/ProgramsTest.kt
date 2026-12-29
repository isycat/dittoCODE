package ditto.ide.code

import ditto.ide.Disk
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTime

class ProgramsTest {
    @Test
    fun aProgramThatTakesTooLongIsEnded() {
        val slow = if (Disk.windows) listOf("ping", "-n", "30", "127.0.0.1") else listOf("sleep", "30")
        val took = measureTime { assertTrue(assertFailsWith<Programs.Failed> { Programs.ran(slow, null, timeoutMillis = 200) }.timedOut) }
        assertTrue(took < 20.seconds, "ended after $took")
    }

    @Test
    fun aProgramThatIsNotThereSaysSo() {
        assertFalse(assertFailsWith<Programs.Failed> { Programs.ran(listOf("ditto-no-such-program"), null) }.timedOut)
        assertEquals(null, Programs.run(listOf("ditto-no-such-program"), null))
    }
}
