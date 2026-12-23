package ditto.ide.code

import ditto.ide.bundledForTests
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A page has no system fonts: code is drawn there in a monospaced font the IDE carries, never in whatever is left. */
class CodeFontInBrowserTest {
    @Test
    fun codeIsMonospacedWhereTheSystemHasNoCodeFont() {
        bundledForTests(*listOf("Regular", "It", "Bold", "BoldIt").map { "fonts/SourceCodePro-$it.ttf" }.toTypedArray())
        // The default theme's font and VS Code's own default: neither is on a page.
        for (families in listOf(DEFAULT_FONT.families, listOf("Consolas", "Courier New", "monospace"))) {
            CodeFaces(families, 14f, ligatures = false, lineSpacing = 1.2f, lineHeightPixels = null).use { faces ->
                assertEquals("Source Code Pro", faces.family, "the family for $families")
                for ((bold, italic) in listOf(false to false, true to false, false to true, true to true)) {
                    val narrow = faces.shape("iiii", bold, italic).use { it.width }
                    val wide = faces.shape("MMMM", bold, italic).use { it.width }
                    assertTrue(narrow > 0f, "iiii has a width")
                    assertEquals(wide, narrow, "iiii and MMMM, bold $bold, italic $italic")
                    assertEquals(4 * faces.cell, narrow, 0.01f, "four cells")
                }
            }
        }
    }
}
