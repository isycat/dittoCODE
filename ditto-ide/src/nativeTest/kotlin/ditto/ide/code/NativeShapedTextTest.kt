package ditto.ide.code

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NativeShapedTextTest {
    private fun faces() = CodeFaces(listOf("Source Code Pro"), 16f, ligatures = false, lineSpacing = 1.2f, lineHeightPixels = null)

    @Test
    fun shapesNonAsciiAndFallbackCharactersWithoutCrash() {
        faces().use { faces ->
            val samples = listOf(
                "hello — world",
                "// 火花 sparks",
                "val arrow = \"→\" // trailing text",
                "bullet • item … end",
                "emoji 🎉 after",
                "val s = \"שלום\"",
                "café résumé naïve",
            )
            for (text in samples) {
                faces.shape(text, bold = false, italic = false).use { shaped ->
                    assertTrue(shaped.width > 0f, "width > 0 for \"$text\"")
                    assertEquals(shaped.width, shaped.coordAt(text.length), 0.1f, "end coord for \"$text\"")
                }
            }
        }
    }

    @Test
    fun nonAsciiCaretCoordinatesAndCutsStayAlignedInUtf16() {
        faces().use { faces ->
            val text = "hello — world 🎉 end"
            val cuts = intArrayOf(6, 7, 14, 16)
            faces.shape(text, bold = false, italic = false, cuts = cuts).use { shaped ->
                assertEquals(cuts.size + 1, shaped.parts?.size)
                assertEquals(0f, shaped.coordAt(0), 0.01f)
                assertEquals(shaped.width, shaped.coordAt(text.length), 0.1f)
                for (i in 1..text.length) {
                    assertTrue(
                        shaped.coordAt(i) >= shaped.coordAt(i - 1) - 0.01f,
                        "monotonic edges at $i: ${shaped.coordAt(i - 1)} -> ${shaped.coordAt(i)}",
                    )
                }
                // After the 3-byte UTF-8 em-dash, 'w' at UTF-16 index 8 must map to a distinct coordinate strictly before end.
                assertTrue(shaped.coordAt(8) > shaped.coordAt(6), "em-dash advances caret")
                assertTrue(shaped.coordAt(text.length - 1) < shaped.width, "last character precedes line end")
                assertEquals(8, shaped.offsetAt(shaped.coordAt(8)))
                assertEquals(text.length, shaped.offsetAt(shaped.width))
            }
        }
    }
}
