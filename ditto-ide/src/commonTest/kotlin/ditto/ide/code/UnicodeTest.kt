package ditto.ide.code

import ditto.ide.schema.SameMap
import ditto.ide.schema.SameSet
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What is read of characters and objects, the same in every program. */
class UnicodeTest {
    @Test
    fun aCharacterIsWhatUnicodeSaysItIs() {
        assertTrue(Unicode.isMark(0x301) && Unicode.isMark(0x5B0) && !Unicode.isMark('a'.code))
        assertTrue(Unicode.isSpaceOrControl(' '.code) && Unicode.isSpaceOrControl(0x3000) && !Unicode.isSpaceOrControl(0xA0) && !Unicode.isSpaceOrControl(0x1F600))
        assertTrue(Unicode.isFormat(0x200D) && Unicode.isFormat(0xE0061) && !Unicode.isFormat('-'.code))
        assertEquals(listOf("LATIN", "HEBREW", "HAN", null), listOf('a'.code, 0x5D0, 0x4E00, '1'.code).map(Unicode::script))
        assertEquals("\u00E9", Unicode.nfc("e\u0301"))
        assertEquals("a1_\$\u00E9", "a1_\$\u00E9 -.(+".filter(::isIdentifierPart))
    }

    @Test
    fun onlyTextThatRunsRightToLeftHasLevels() {
        assertNull(Unicode.bidiLevels(""))
        assertNull(Unicode.bidiLevels("val größe = 1 // 尺寸"))
        assertEquals(listOf(0, 0, 1, 1, 0, 0), Unicode.bidiLevels("a \u05D0\u05D1 b")?.map { it.toInt() })
    }

    @Test
    fun anObjectIsItselfOnlyWhateverItEquals() {
        val (one, other) = listOf("a").toMutableList() to listOf("a").toMutableList()
        val map = SameMap<List<String>, Int>()
        map[one] = 1
        assertEquals(listOf(1, null), listOf(map[one], map[other]))
        one += "b"
        assertEquals(1, map[one], "it changed, and is the same")
        val set = SameSet<List<String>>()
        assertTrue(set.add(one) && !set.add(one) && set.add(other))
        set.clear()
        assertFalse(one in set)
    }
}
