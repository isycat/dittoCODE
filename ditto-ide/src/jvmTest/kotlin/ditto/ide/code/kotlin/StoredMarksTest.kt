package ditto.ide.code.kotlin

import ditto.ide.code.HighlightKey
import org.junit.jupiter.api.Test
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Kept marks name their keys by what they are, so a process that made its keys in another order reads them right. */
class StoredMarksTest {
    @Test
    fun marksWrittenByAnotherProcessNameThisProcessesKeys() {
        val plain = HighlightKey.of("STORED_MARKS_TEST_PLAIN", HighlightKey.of("STORED_MARKS_TEST_FALLBACK"))
        val layered = HighlightKey.layered(plain, HighlightKey.of("STORED_MARKS_TEST_OVER"))
        val stacked = HighlightKey.stacked(layered, plain)
        // The writing process gave these keys ids past any this one has made, as a start that opened other languages
        // first does (the 12-03 installs: id 152 read in a process with 106 keys).
        val written = mapOf(HighlightKey.count + 152 to plain, HighlightKey.count + 153 to layered, HighlightKey.count + 154 to stacked)
        val ids = written.keys.toList()
        val directory = Files.createTempDirectory("stored-marks")
        try {
            val file = directory.resolve("marks")
            val key = ByteArray(32) { it.toByte() }
            val lines = KotlinLines(listOf(intArrayOf(0, 4, ids[0], 5, 9, ids[1]), null, intArrayOf(2, 3, ids[2])))
            StoredMarks.write(file, key, KotlinStored(lines, listOf(KotlinHint(7, ": Int")), listOf(KotlinUsageCount(0, 4, 12))), written::getValue)
            val stored = assertNotNull(StoredMarks.read(file, key))
            assertEquals(listOf(7 to ": Int"), stored.hints.map { it.offset to it.text })
            assertEquals(listOf(Triple(0, 4, 12)), stored.counts?.map { Triple(it.start, it.name, it.count) })
            val read = stored.lines.lines
            assertEquals(3, read.size)
            assertEquals(null, read[1])
            val first = assertNotNull(read[0])
            assertEquals(listOf(0, 4, 5, 9), listOf(first[0], first[1], first[3], first[4]))
            assertTrue(HighlightKey.byId(first[2]) === plain, "plain key")
            assertTrue(HighlightKey.byId(first[5]) === layered, "layered key")
            assertTrue(HighlightKey.byId(assertNotNull(read[2])[2]) === stacked, "stacked key")
            assertEquals(null, StoredMarks.read(file, ByteArray(32)), "another text")
        } finally {
            directory.toFile().deleteRecursively()
        }
    }
}
