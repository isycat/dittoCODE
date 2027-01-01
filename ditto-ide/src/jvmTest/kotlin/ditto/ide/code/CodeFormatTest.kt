package ditto.ide.code

import ditto.ide.code.kotlin.KotlinFormat
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/** The edits that make a formatter's text of the editor's, and the caret's place after them. */
class CodeFormatTest {
    @Test
    fun aDiffTooLongToWorkOutReplacesTheLinesBetweenWhole() {
        val before = (0 until 6_000).joinToString("") { "line $it\n" }
        val after = (0 until 6_000).joinToString("") { if (it in 1..5_998) "other $it\n" else "line $it\n" }
        val edits = CodeFormat.edits(before, after)
        assertEquals(1, edits.size, "one edit, from the first line that differs to the last")
        val out = StringBuilder(before)
        for (edit in edits.sortedByDescending { it.start }) out.replace(edit.start, edit.end, edit.text)
        assertEquals(after, out.toString())
    }

    @Test
    fun editsMakeTheFormattedText() {
        val random = Random(7)
        val words = listOf("val", "x", "=", "1", "{", "}", "fun", "f()", "  ", "\n", "\n\n")
        repeat(500) {
            fun text() = (0 until random.nextInt(0, 60)).joinToString("") { words.random(random) }
            val before = text()
            val after = text()
            val edits = CodeFormat.edits(before, after)
            val out = StringBuilder(before)
            for (edit in edits.sortedByDescending { it.start }) out.replace(edit.start, edit.end, edit.text)
            assertEquals(after, out.toString())
        }
    }

    @Test
    fun caretKeepsItsPlaceAmongTheCode() {
        val before = "fun  main( ) {\nval x=1\n}\n"
        val after = KotlinFormat.format(before, null).getOrThrow()
        val edits = CodeFormat.edits(before, after)
        // Before `1` on the second line, and at the start of the unchanged last line.
        assertEquals(after.indexOf("1"), CodeFormat.map(before, edits, after, before.indexOf("1")))
        assertEquals(after.lastIndexOf("}"), CodeFormat.map(before, edits, after, before.lastIndexOf("}")))
    }
}
