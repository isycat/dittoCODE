package ditto.ide.code

import kotlin.test.Test
import kotlin.test.assertEquals

/** Characters the code font lacks are drawn by other fonts, and only they: what stands around them keeps its own. */
class FallbackFontsTest {
    @Test
    fun aLineWithOtherFontsIsAsWideAsItsPiecesAlone() {
        CodeFaces(listOf("Source Code Pro"), 16f, ligatures = false, lineSpacing = 1.2f, lineHeightPixels = null).use { faces ->
            fun width(text: String) = faces.shape(text, bold = false, italic = false).use { it.width }
            val pieces = listOf("\u00e9 \u00fc ", "\u6f22\u5b57", " and ", "\ud83d\ude00", ".")
            faces.shape(pieces.joinToString(""), bold = false, italic = false).use { line ->
                var column = 0
                var x = 0f
                for (piece in pieces) {
                    assertEquals(x, line.coordAt(column), 0.1f, "where \"$piece\" begins")
                    column += piece.length
                    x += width(piece)
                }
                assertEquals(x, line.width, 0.1f, "the whole line")
            }
        }
    }
}
