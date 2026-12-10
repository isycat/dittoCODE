package ditto.ide.code

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Hints in a line (parameter names before arguments, IDE-07): in no column of the text, which stands further across after each. */
class LineHintsTest {
    private fun faces() = CodeFaces(listOf("Source Code Pro"), 16f, ligatures = false, lineSpacing = 1.2f, lineHeightPixels = null)
    private val plain = TokenStyle.PLAIN
    private val text = "launch(4.5, true)"
    private val tokens = IntArray(0)

    private fun lay(faces: CodeFaces, hints: List<LineHint>) = LaidLine.lay(text, tokens, faces, { plain }, plain, hints)

    @Test fun aLineWithoutHintsIsLaidOutAsBefore() {
        faces().use { faces ->
            lay(faces, emptyList()).use { laid ->
                assertTrue(laid.runs.none { it.hint })
                for (k in 0..text.length) assertEquals(laid.x(k), lay(faces, emptyList()).use { it.x(k) }, 0.001f)
            }
        }
    }

    @Test fun textAfterAHintIsFurtherAcrossByItsWidthAndTheHintTakesNoColumn() {
        faces().use { faces ->
            val hints = listOf(LineHint(7, "speed:"), LineHint(12, "on:"))
            lay(faces, emptyList()).use { bare ->
                lay(faces, hints).use { laid ->
                    val first = laid.runs.first { it.hint }
                    val second = laid.runs.last { it.hint }
                    // Before the first argument nothing moves; after it, by the first hint; after the second, by both.
                    for (k in 0..6) assertEquals(bare.x(k), laid.x(k), 0.001f, "column $k")
                    val one = first.width + faces.cell * LaidLine.HINT_GAP
                    val two = one + second.width + faces.cell * LaidLine.HINT_GAP
                    for (k in 7..11) assertEquals(bare.x(k) + one, laid.x(k), 0.001f, "column $k")
                    for (k in 12..text.length) assertEquals(bare.x(k) + two, laid.x(k), 0.001f, "column $k")
                    // The text is the same, every column of it still there.
                    assertEquals(text, laid.text)
                    assertEquals(text.length, laid.runs.filter { !it.hint }.sumOf { it.end - it.start })
                }
            }
        }
    }

    @Test fun aClickPutsTheCaretOnTheSameColumnsWithHintsAsWithout() {
        faces().use { faces ->
            lay(faces, listOf(LineHint(7, "speed:"), LineHint(12, "on:"))).use { laid ->
                for (k in 0..text.length) assertEquals(k, laid.column(laid.x(k) + 0.2f), "a click at column $k")
                // On a hint, before the argument it names.
                val hint = laid.runs.first { it.hint }
                assertEquals(7, laid.column(hint.x + hint.width / 2))
            }
        }
    }

    @Test fun layoutsAreKeptByTheirHintsAndALineWithoutHintsIsShapedOnce() {
        faces().use { faces ->
            LineLayouts().use { layouts ->
                val a = layouts.get(text, tokens) { lay(faces, emptyList()) }
                assertSame(a, layouts.get(text, tokens) { lay(faces, emptyList()) })
                assertEquals(1L, layouts.shaped)
                val hints = listOf(LineHint(7, "speed:"))
                val b = layouts.get(text, tokens, hints) { lay(faces, hints) }
                assertNotSame(a, b)
                assertSame(b, layouts.get(text, tokens, listOf(LineHint(7, "speed:"))) { lay(faces, hints) })
                assertEquals(2L, layouts.shaped)
            }
        }
    }
}

/** Hints take room in wrapped rows, as the text does. */
class WrappedHintsTest {
    @Test fun aHintMovesTheBreakEarlierByItsCells() {
        val text = "launch(1f, true, \"on\")"
        val bare = WrapRows.wrap(text, 14, 0)
        val hinted = WrapRows.wrap(text, 14, 0, listOf(LineHint(7, "speed:")))
        assertTrue(bare.isNotEmpty() && hinted.isNotEmpty())
        assertTrue(hinted[0] < bare[0], "the first row breaks at ${hinted[0]}, earlier than at ${bare[0]} without the hint")
    }

    @Test fun aLineThatFitsOnlyWithoutItsHintsWraps() {
        val text = "f(1, 2)"
        assertEquals(0, WrapRows.wrap(text, 10, 0).size)
        assertTrue(WrapRows.wrap(text, 10, 0, listOf(LineHint(2, "alpha:"), LineHint(5, "beta:"))).isNotEmpty())
    }

    @Test fun rowsWrapAgainWhereHintsChangeAndSaySo() {
        val buffer = TextBuffer("f(1, 2)\nshort")
        val rows = WrapRows(buffer, 10)
        assertEquals(2, rows.total)
        val before = rows.version
        rows.hints = mapOf(0 to listOf(LineHint(2, "alpha:"), LineHint(5, "beta:")))
        assertTrue(rows.version > before)
        assertTrue(rows.total > 2, "the hinted line takes more rows: ${rows.total}")
        rows.hints = emptyMap()
        assertEquals(2, rows.total)
    }
}
