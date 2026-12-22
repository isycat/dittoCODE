package ditto.ide.code

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class LinesTextTest {
    private val lines = listOf("first", "", "third line", "x", "")
    private val text = lines.joinToString("\n")
    private val read = LinesText(lines, text.length)

    @Test
    fun readsAsTheJoinedTextInOrderAndByJumps() {
        assertEquals(text.length, read.length)
        assertEquals(text, CharArray(read.length) { read[it] }.concatToString())
        val random = Random(4)
        repeat(500) { val i = random.nextInt(text.length); assertEquals(text[i], read[i], "at $i") }
        assertEquals(text, read.toString())
        assertEquals(text.substring(3, 12), read.subSequence(3, 12).toString())
    }

    @Test
    fun linesStartWhereTheJoinedTextsDo() {
        assertContentEquals(intArrayOf(0, 6, 7, 18, 20), lineStarts(read))
        assertContentEquals(lineStarts(text), lineStarts(read))
        assertEquals(2, read.lineOf(10))
        assertEquals(1, read.lineOf(6))
    }

    @Test
    fun noCharPastTheEnd() {
        assertFailsWith<IndexOutOfBoundsException> { read[text.length] }
        assertFailsWith<IndexOutOfBoundsException> { read[-1] }
    }

    @Test
    fun aReadOnceItsJobIsCancelledStops() {
        val many = List(10_000) { "line $it" }
        val job = kotlinx.coroutines.Job()
        val read = LinesText(many, many.sumOf { it.length + 1 } - 1, job)
        for (i in 0 until read.length) read[i]
        job.cancel()
        assertFailsWith<kotlinx.coroutines.CancellationException> { for (i in 0 until read.length) read[i] }
    }
}
