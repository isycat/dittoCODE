package ditto.ide.code

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Code coloured outside an editor, as a match of Find in files or a declaration under the cursor. */
class CodeColoursTest {
    private val sheet = Language.forFile("a.csv")

    /** A line stands on a chosen row or a popup: the page's own ground behind a word would be a dark box there. */
    @Test
    fun noWordStandsOnThePagesGround() {
        val theme = Themes.DITTO_DARK
        val page = theme.palette.background
        CodeColours.of("part,width,height,made", sheet, theme)
        CodeThemes.settle()
        for (each in listOf(Language.forFile("a.kt"), sheet)) {
            val spans = CodeColours.of("part,width,height,made", each, theme).spanStyles
            assertTrue(spans.none { it.item.background == page }, "${each.id}: $spans")
        }
    }

    /** Shown before its language is ready, it is plain, and coloured once it is, with nothing else changed. */
    @Test
    fun colouredOnceItsLanguageIsReady() {
        val language = Language.forFile("a.yaml")
        var shown = AnnotatedString("")
        OffScreenScene(200, 100) { shown = CodeColours.remembered("a: 1 # one", language, Themes.DITTO_DARK) }.use { scene ->
            scene.renderUntil("the line's colours", System::nanoTime, limitSeconds = 20) { shown.spanStyles.any { it.item.color != Color.Unspecified } }
        }
        assertEquals("a: 1 # one", shown.text)
    }
}
