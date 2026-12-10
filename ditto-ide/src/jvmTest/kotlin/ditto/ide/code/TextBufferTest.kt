package ditto.ide.code

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

/** The code editor's text: lines, places, offsets, changes and the line breaks a file had. */
class TextBufferTest {
    @Test
    fun linesPlacesAndOffsetsAgree() {
        val buffer = TextBuffer("one\ntwo\n\nfour")
        assertEquals(4, buffer.lineCount)
        assertEquals("two", buffer.line(1))
        assertEquals(Place(3, 4), buffer.end)
        assertEquals(13, buffer.length)
        for (offset in 0..buffer.length) assertEquals(offset, buffer.offsetOf(buffer.placeOf(offset)), "offset $offset")
        assertEquals(Place(2, 0), buffer.placeOf(8))
        assertEquals("wo\n\nfo", buffer.text(Place(1, 1), Place(3, 2)))
    }

    @Test
    fun aChangeSaysWhatItTookAndPutAndWhereItEnds() {
        val buffer = TextBuffer("alpha\nbeta\ngamma")
        val seen = ArrayList<TextChange>()
        buffer.listen { seen += it }
        val change = buffer.replace(Place(0, 3), Place(2, 1), "X\nY")
        assertEquals("ha\nbeta\ng", change.removed)
        assertEquals(Place(1, 1), change.newEnd)
        assertEquals("alpX\nYamma", buffer.text)
        assertEquals(listOf(change), seen)
        buffer.apply(change.inverse())
        assertEquals("alpha\nbeta\ngamma", buffer.text)
        assertEquals(2, buffer.revision)
    }

    @Test
    fun placesMoveWithAChange() {
        val change = TextChange(Place(1, 2), "ab", "xyz\nw")
        assertEquals(Place(0, 5), change.map(Place(0, 5)))
        assertEquals(Place(1, 1), change.map(Place(1, 1)))
        assertEquals(Place(1, 2), change.map(Place(1, 3)), "inside what was taken, a place goes to its start")
        assertEquals(Place(2, 1), change.map(Place(1, 3), after = true), "or after what was put, for a caret that typed it")
        assertEquals(Place(2, 4), change.map(Place(1, 7)))
        assertEquals(Place(3, 0), change.map(Place(2, 0)))
        val typed = TextChange(Place(0, 2), "", "q")
        assertEquals(Place(0, 2), typed.map(Place(0, 2)))
        assertEquals(Place(0, 3), typed.map(Place(0, 2), after = true))
    }

    @Test
    fun aFileWrittenWithCrlfIsSavedSo() {
        val buffer = TextBuffer("a\r\nb\r\nc")
        assertEquals("a\nb\nc", buffer.text)
        assertEquals("\r\n", buffer.lineSeparator)
        buffer.replace(Place(1, 1), Place(1, 1), "\r\nd")
        assertEquals("a\r\nb\r\nd\r\nc", buffer.saved)
        assertEquals("\n", TextBuffer("a\nb\r\nc").lineSeparator, "a file breaking most lines with \\n keeps them so")
    }

    @Test
    fun manyLinesComeAndGo() {
        val buffer = TextBuffer((1..1000).joinToString("\n") { "line $it" })
        buffer.replace(Place(10, 0), Place(990, 0), "")
        assertEquals(20, buffer.lineCount)
        assertEquals("line 991", buffer.line(10))
        buffer.replace(Place(5, 0), Place(5, 0), (1..500).joinToString("") { "new $it\n" })
        assertEquals(520, buffer.lineCount)
        assertEquals("new 1", buffer.line(5))
        assertEquals("line 6", buffer.line(505))
        assertEquals(buffer.text.length, buffer.length)
    }

    @Test
    fun itsLengthIsKeptThroughEveryChange() {
        val buffer = TextBuffer("a\nbb\nccc")
        val random = java.util.Random(40)
        repeat(500) {
            val a = buffer.placeOf(random.nextInt(buffer.length + 1))
            val b = buffer.placeOf(random.nextInt(buffer.length + 1))
            val put = listOf("", "x", "\n", "yz\nw", "\n\n").random(kotlin.random.Random(random.nextLong()))
            if (random.nextBoolean()) buffer.replace(a, b, put) else buffer.apply(buffer.replace(a, b, put).inverse())
            assertEquals(buffer.text.length, buffer.length)
        }
        buffer.reset("one\r\ntwo")
        assertEquals(7, buffer.length)
    }

    @Test
    fun linesCompareWithATextInPlace() {
        val buffer = TextBuffer("one\ntwo\nthree")
        kotlin.test.assertTrue(buffer.contentEquals("one\ntwo\nthree"))
        kotlin.test.assertFalse(buffer.contentEquals("one\ntwo\nthreE"))
        kotlin.test.assertFalse(buffer.contentEquals("one\ntwo\nthree\n"))
        kotlin.test.assertTrue(buffer.regionMatches(1, 2, "XXXXtwo\nthree", 4))
        kotlin.test.assertFalse(buffer.regionMatches(1, 2, "XXXXtwo three", 4))
        kotlin.test.assertFalse(buffer.regionMatches(0, 1, "one\ntw", 0), "a text that ends first is not the same")
    }

    @Test
    fun aHugeTextChangedAnywhereKeepsItsLinesOffsetsAndSnapshots() = changedAnywhere(64)

    @Test
    fun linesPackedAndUnpackedAsTheyAreReadStayTheSame() = changedAnywhere(1)

    private fun changedAnywhere(unpackedMost: Int) {
        // Enough lines for many blocks; changes within one, across several, and ones that grow or empty them.
        val model = StringBuilder((0 until 9000).joinToString("\n") { "line $it" })
        val buffer = TextBuffer(model.toString())
        buffer.unpackedMost = unpackedMost
        val random = java.util.Random(7)
        val kept = ArrayList<Pair<List<String>, String>>()
        repeat(400) { step ->
            val a = random.nextInt(model.length + 1)
            val b = (a + when (random.nextInt(4)) { 0 -> 0; 1 -> random.nextInt(20); 2 -> random.nextInt(3000); else -> random.nextInt(40000) }).coerceAtMost(model.length)
            val put = when (random.nextInt(5)) {
                0 -> ""
                1 -> "x"
                2 -> "\n"
                3 -> (0 until random.nextInt(3000)).joinToString("\n") { "new $step $it" }
                else -> "a\nb"
            }
            buffer.replace(buffer.placeOf(a), buffer.placeOf(b), put)
            model.replace(a, b, put)
            if (step % 50 == 0) kept += buffer.snapshot() to model.toString()
            if (step % 20 == 0) {
                assertEquals(model.toString(), buffer.text)
                val lines = model.split('\n')
                assertEquals(lines.size, buffer.lineCount)
                var offset = 0
                for ((i, line) in lines.withIndex()) {
                    assertEquals(line.length, buffer.lineLength(i))
                    assertEquals(line, buffer.line(i))
                    assertEquals(offset, buffer.offsetOf(Place(i, 0)), "line $i")
                    assertEquals(Place(i, 0), buffer.placeOf(offset))
                    offset += line.length + 1
                }
            }
            assertEquals(model.length, buffer.length)
        }
        // What each snapshot held is what the text was when it was taken.
        for ((snapshot, text) in kept) assertEquals(text, snapshot.joinToString("\n"))
    }

    @Test
    fun aChangeMadeAheadIsTakenAsBlocksAndEditsAfterwardLeaveItAlone() {
        val text = (0 until 5_000).joinToString("\n") { "row $it,a,b" }
        val after = text.replace(",a,", ",A,")
        for ((from, to) in listOf(Place.START to null, Place(3, 2) to Place(4_990, 5))) {
            val buffer = TextBuffer(text)
            val end = to ?: buffer.end
            val removed = buffer.text(from, end)
            val change = TextChange(from, removed, after.substring(buffer.offsetOf(from), after.length - (text.length - buffer.offsetOf(end))))
            change.prepare()
            val expected = text.substring(0, buffer.offsetOf(from)) + change.inserted + text.substring(buffer.offsetOf(end))
            buffer.apply(change)
            assertEquals(expected, buffer.text)
            assertEquals(expected.length, buffer.length)
            assertEquals(expected.count { it == '\n' } + 1, buffer.lineCount)
            val kept = buffer.snapshot()
            // An edit inside what the change put in copies its block: undoing and redoing still give the change's text.
            buffer.replace(Place(2_000, 0), Place(2_000, 0), "x\ny")
            buffer.replace(Place(2_001, 0), Place(2_001, 1), "")
            assertEquals(expected.lines(), kept)
            buffer.replace(Place(2_000, 0), Place(2_001, 0), "")
            assertEquals(expected, buffer.text)
            buffer.apply(change.inverse())
            assertEquals(text, buffer.text)
            assertEquals(text.length, buffer.length)
            buffer.apply(change)
            assertEquals(expected, buffer.text)
            for (offset in listOf(0, 17, expected.length / 2, expected.length)) assertEquals(offset, buffer.offsetOf(buffer.placeOf(offset)))
        }
    }

    @Test
    fun snapshotsReadOnAnotherThreadWhileTheBufferPacksAndUnpacksItsBlocks() {
        val text = (0 until 20_000).joinToString("\n") { "line $it" }
        val buffer = TextBuffer(text)
        buffer.unpackedMost = 1
        buffer.replace(Place(5, 0), Place(5, 0), "x")
        val expected = buffer.text.split('\n')
        val snapshot = buffer.snapshot()
        val reader = java.util.concurrent.Executors.newSingleThreadExecutor()
        try {
            val read = reader.submit<Boolean> { (0 until 20).all { snapshot == expected } }
            val random = java.util.Random(3)
            while (!read.isDone) buffer.line(random.nextInt(buffer.lineCount))
            kotlin.test.assertTrue(read.get())
        } finally {
            reader.shutdown()
        }
    }

    @Test
    fun aSnapshotComparesWithTheLinesAsTheyChange() {
        val text = (0 until 10_000).joinToString("\n") { "line $it" }
        val buffer = TextBuffer(text)
        buffer.unpackedMost = 2
        val saved = buffer.snapshot()
        kotlin.test.assertTrue(buffer.contentEquals(saved))
        buffer.replace(Place(5_000, 2), Place(5_000, 3), "N")
        kotlin.test.assertFalse(buffer.contentEquals(saved))
        kotlin.test.assertTrue(buffer.linesMatch(0, 4_999, saved))
        kotlin.test.assertTrue(buffer.linesMatch(5_001, 9_999, saved))
        buffer.replace(Place(5_000, 2), Place(5_000, 3), "n")
        kotlin.test.assertTrue(buffer.contentEquals(saved), "the same text again, in a block of its own")
        buffer.replace(Place(100, 0), Place(100, 0), "x\n")
        kotlin.test.assertFalse(buffer.contentEquals(saved))
        buffer.replace(Place(100, 0), Place(101, 0), "")
        kotlin.test.assertTrue(buffer.contentEquals(saved), "lines that came and went, the blocks no longer at the same lines")
    }

    @Test
    fun indentsAreFoundGoingUpPastBlankLines() {
        val lines = (0 until 5_000).map { i -> when { i % 97 == 0 -> "x" ; i % 13 == 0 -> "   " ; else -> " ".repeat(i % 7) + "\t".repeat(i % 2) + "v" } }
        val buffer = TextBuffer(lines.joinToString("\n"))
        buffer.unpackedMost = 1
        fun indent(i: Int) = lines[i].indexOfFirst { it != ' ' && it != '\t' }
        for (i in lines.indices) assertEquals(indent(i), buffer.indentOf(i), "line $i")
        val random = java.util.Random(9)
        repeat(2_000) {
            val line = random.nextInt(lines.size + 1)
            val below = random.nextInt(9)
            val expected = (line - 1 downTo 0).firstOrNull { indent(it) in 0 until below } ?: -1
            assertEquals(expected, buffer.lessIndented(line, below), "before $line below $below")
            val limit = random.nextInt(1, 300)
            assertEquals(expected.takeIf { it >= line - limit } ?: -1, buffer.lessIndented(line, below, limit), "before $line below $below within $limit")
        }
    }
}
