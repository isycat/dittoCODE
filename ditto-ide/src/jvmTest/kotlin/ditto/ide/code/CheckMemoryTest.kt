package ditto.ide.code

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CheckMemoryTest {
    private val heap = 2L shl 30

    @Test
    fun checksRunWhereTheirMemoryFitsAQuarterOfTheHeap() {
        assertTrue(CheckMemory.fits(10_000_000, CheckMemory.YAML, heap))
        assertFalse(CheckMemory.fits(100_000_000, CheckMemory.YAML, heap))
        assertTrue(CheckMemory.fits(10_000_000, CheckMemory.TOML, heap))
        assertFalse(CheckMemory.fits(100_000_000, CheckMemory.TOML, heap))
        assertTrue(CheckMemory.fits(100_000_000, CheckMemory.TOML_STREAM, heap))
        assertTrue(CheckMemory.fits(100_000_000, CheckMemory.JSON, heap))
    }
}
