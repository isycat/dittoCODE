package ditto.ide.code

import org.junit.jupiter.api.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Word wrap as VS Code's simple strategy wraps: after spaces and punctuation, a space hanging at a full row's end. */
class WrappingTest {
    private fun rows(text: String, width: Int, indent: Int = 0): List<String> {
        val breaks = WrapRows.wrap(text, width, indent)
        val starts = listOf(0) + breaks.toList()
        return starts.mapIndexed { index, start -> text.substring(start, if (index + 1 < starts.size) starts[index + 1] else text.length) }
    }

    @Test
    fun rowsBreakAfterSpacesAndASpaceMayHangPastTheEnd() {
        assertEquals(listOf("hello world ", "foo"), rows("hello world foo", 11))
        assertEquals(listOf("hello ", "world foo"), rows("hello world foo", 10))
        assertEquals(listOf("one two ", "three four"), rows("one two three four", 10))
    }

    @Test
    fun aWordLongerThanARowBreaksInside() {
        assertEquals(listOf("abcdefghij", "klm"), rows("abcdefghijklm", 10))
    }

    @Test
    fun punctuationBreaksAfterAndOpeningBracketsBefore() {
        assertEquals(listOf("call.this.", "method"), rows("call.this.method", 10))
        assertEquals(listOf("value", "(argument)"), rows("value(argument)", 10))
    }

    @Test
    fun rowsAfterTheFirstKeepTheLinesIndent() {
        // Ten cells, the rows after the first four in: six cells of room.
        assertEquals(listOf("    aa bb ", "cc dd ", "ee"), rows("    aa bb cc dd ee", 10, indent = 4))
    }

    @Test
    fun theRowsOfATextAreCountedAndFoundByRow() {
        val buffer = TextBuffer("short\nhello world foo bar baz qux\nend")
        val rows = WrapRows(buffer, 11)
        assertContentEquals(intArrayOf(12, 24), rows.breaks(1))
        assertEquals(5, rows.total)
        assertEquals(listOf(0, 1, 4), (0..2).map(rows::rowOf))
        assertEquals(listOf(0, 1, 1, 1, 2), (0..4).map(rows::lineAt))
        assertEquals(1, rows.segmentOf(Place(1, 12)))
        assertEquals(0, rows.segmentOf(Place(1, 11)))
    }

    @Test
    fun rowsKeptAsTheTextChangesAreTheRowsOfTheTextAnew() {
        val random = kotlin.random.Random(7)
        val words = listOf("a", "word", "longer words", "x.y.z", "(call)", "\n", "\n\n", "    indented ", "\t")
        val buffer = TextBuffer((1..200).joinToString("") { words.random(random) + " " })
        val kept = WrapRows(buffer, 16)
        repeat(500) {
            // Typing, deleting, joining and splitting lines, anywhere.
            val from = buffer.placeOf(random.nextInt(buffer.length + 1))
            val to = buffer.placeOf((buffer.offsetOf(from) + random.nextInt(0, 30)).coerceAtMost(buffer.length))
            buffer.replace(from, to, if (random.nextBoolean()) words.random(random) else "")
            // Hints come and go on some lines, as a language's do.
            if (random.nextInt(5) == 0) kept.hints = (0 until buffer.lineCount).filter { random.nextInt(8) == 0 }.associateWith { listOf(LineHint(0, "h:")) }
            val anew = WrapRows(buffer, 16)
            anew.hints = kept.hints
            assertEquals(anew.total, kept.total)
            for (line in 0 until buffer.lineCount) {
                assertEquals(anew.rowOf(line), kept.rowOf(line))
                assertContentEquals(anew.breaks(line), kept.breaks(line))
            }
        }
    }

    @Test
    fun rowsAskedForWhileAChangeIsToldAndChangesMadeThenAreTheRowsOfTheTextAnew() {
        val random = kotlin.random.Random(11)
        val words = listOf("a", "word", "longer words", "x.y.z", "\n", "\n\n", "    indented ")
        val buffer = TextBuffer((1..200).joinToString("") { words.random(random) + " " })
        lateinit var kept: WrapRows
        // Told before the rows are: asks for them, and answers a typed "!" with a line of its own, as an editor's rules may.
        buffer.listen { change ->
            kept.total
            if (change.inserted == "!") buffer.replace(change.newEnd, change.newEnd, "\nmore words here")
        }
        kept = WrapRows(buffer, 16)
        repeat(300) {
            val from = buffer.placeOf(random.nextInt(buffer.length + 1))
            val to = buffer.placeOf((buffer.offsetOf(from) + random.nextInt(0, 30)).coerceAtMost(buffer.length))
            buffer.replace(from, to, if (random.nextInt(4) == 0) "!" else words.random(random))
            val anew = WrapRows(buffer, 16)
            assertEquals(anew.total, kept.total)
            for (line in 0 until buffer.lineCount) assertContentEquals(anew.breaks(line), kept.breaks(line))
            anew.close()
        }
    }

    @Test
    fun aLongLineWrapsOnAThreadOfItsOwnItsRowsCutByLengthUntilThen() {
        val long = "{\"speed\":4.5,\"name\":\"a value\"} ".repeat(1_000)
        val buffer = TextBuffer("[\n$long\n]")
        val told = java.util.concurrent.atomic.AtomicInteger()
        val wrapped = java.util.concurrent.CountDownLatch(1)
        val rows = WrapRows(buffer, 100) {
            told.incrementAndGet()
            wrapped.countDown()
        }
        // Read while the wrapping thread is held: once it is let go it may wrap the line before this thread reads on,
        // and the rows read then would already be the wrapped ones.
        val before = holdingLongLines(LongLines.wrapper) {
            // Until it is wrapped, its rows hold a row's characters each, and the lines round it stand as they wrap.
            assertContentEquals(IntArray((long.length - 1) / 100) { (it + 1) * 100 }, rows.breaks(1))
            assertEquals(1 + 310 + 1, rows.total)
            assertEquals(0, told.get())
            rows.version
        }
        // The wrapping thread says when it has wrapped the line.
        assertTrue(wrapped.await(60, java.util.concurrent.TimeUnit.SECONDS), "the long line wrapped")
        assertEquals(1, told.get())
        assertContentEquals(WrapRows.wrap(long, 100, 0), rows.breaks(1))
        assertTrue(rows.version > before, "what was built from the rows builds again")
        assertEquals(rows.rowOf(1) + rows.breaks(1).size + 1, rows.rowOf(2))
    }

    @Test
    fun aLongLineChangedWhileItWrapsWrapsAsItNowStands() {
        val long = "word ".repeat(4_000)
        val buffer = TextBuffer(long)
        val told = java.util.concurrent.atomic.AtomicInteger()
        val rows = WrapRows(buffer, 64) { told.incrementAndGet() }
        holdingLongLines(LongLines.wrapper) {
            rows.breaks(0)
            buffer.replace(Place(0, 0), Place(0, 0), "  indented ")
            rows.breaks(0)
        }
        waitFor("the long line wrapped", 60, step = {}) { told.get() >= 1 && rows.breaks(0).contentEquals(WrapRows.wrap(buffer.line(0), 64, 2)) }
        assertEquals(1 + WrapRows.wrap(buffer.line(0), 64, 2).size, rows.total)
    }

    @Test
    fun aKeyInAWrappedLongLineKeepsItsRowsBeforeTheKeyAndMovesThoseAfterUntilItWrapsAgain() {
        val long = "word ".repeat(4_000)
        val buffer = TextBuffer(long)
        val told = java.util.concurrent.atomic.AtomicInteger()
        val rows = WrapRows(buffer, 64) { told.incrementAndGet() }
        rows.breaks(0)
        waitFor("the long line wrapped", 60, step = {}) { told.get() == 1 && rows.breaks(0).contentEquals(WrapRows.wrap(long, 64, 0)) }
        val before = rows.breaks(0).copyOf()
        holdingLongLines(LongLines.wrapper) {
            buffer.replace(Place(0, 10_000), Place(0, 10_000), "x")
            // The rows do not jump at the key: those before it stand, those after it move one along.
            assertContentEquals(IntArray(before.size) { if (before[it] <= 10_000) before[it] else before[it] + 1 }, rows.breaks(0))
        }
        waitFor("wrapped again", 60, step = {}) { told.get() == 2 }
        assertContentEquals(WrapRows.wrap(buffer.line(0), 64, 0), rows.breaks(0))
        rows.close()
    }
}
