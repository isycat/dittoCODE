package ditto.ide.code

import ditto.ide.code.languages.KotlinLanguage
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The code fonts dittoCODE carries draw code where they are not installed, each style from its own face. */
class BundledFontsTest {
    @Test
    fun everyCarriedFamilyDrawsWithItsOwnFourFaces() {
        assertEquals(listOf("Source Code Pro", "Monaspace Neon", "Monaspace Argon", "Monaspace Xenon", "Monaspace Radon", "Monaspace Krypton"), BundledFonts.families)
        for (family in BundledFonts.families) {
            CodeFaces(listOf(family), 16f, ligatures = false, lineSpacing = 1.2f, lineHeightPixels = null).use { faces ->
                assertEquals(family, faces.family, "$family is found")
                for ((bold, italic) in listOf(false to false, true to false, false to true, true to true)) {
                    val font = faces.font(bold, italic)
                    val style = font.typeface!!.fontStyle
                    // Its own face: not a regular one made heavier or slanted.
                    assertTrue(!font.isEmboldened && font.skewX == 0f, "$family bold=$bold italic=$italic has its own face")
                    assertEquals(bold, style.weight.value >= 600, "$family bold=$bold weight ${style.weight.value}")
                    assertEquals(italic, style.slant != org.jetbrains.skia.FontSlant.UPRIGHT, "$family italic=$italic")
                }
            }
        }
    }

    @Test
    fun theChosenFamilyDrawsCode() {
        for (family in listOf("Source Code Pro", "Monaspace Neon", "Monaspace Krypton")) {
            val editor = CodeEditor("fun main() {\n    val text = \"dittocode\" // ${family}\n}\n", KotlinLanguage)
            CodeScene(editor, JetBrainsSchemes.darcula, width = 700, height = 120, font = CodeFont(listOf(family), 15f, 1.3f)).use { scene ->
                val image = scene.render()
                CodeScene.captures?.let { scene.save(image, it.resolve("font-${family.lowercase().replace(' ', '-')}.png")) }
            }
        }
    }
}
