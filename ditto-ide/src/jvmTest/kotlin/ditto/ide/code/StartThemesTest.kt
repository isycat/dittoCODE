package ditto.ide.code

import ditto.ide.textmate.TextMateWarmup
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The start makes ready only the languages shown, and a change of theme those shown by then. */
class StartThemesTest {
    private fun editor(name: String, text: String) = CodeEditor(text, Language.forFile(name))

    @Test
    fun aThemeIsReadyInTheLanguagesShownAsItIsChosenAndInOthersOnceTheyShow() {
        CodeThemes.ensureLoaded()
        CodeThemes.settle()
        val was = CodeThemes.currentId
        val open = editor("a.json", "{ \"a\": 1 }\n")
        open.colourFor(CodeThemes.current)
        TextMateWarmup.settle()
        try {
            CodeThemes.choose(CodeThemes.choices().first { it.id == "ditto:dracula" })
            CodeThemes.settle()
            open.colourFor(CodeThemes.current)
            assertFalse(open.standingIn, "the open file goes to the theme coloured")

            // A language not shown before: plain at first, then coloured.
            val later = editor("a.toml", "a = 1 # one\n")
            later.colourFor(CodeThemes.current)
            TextMateWarmup.settle()
            later.colourFor(CodeThemes.current)
            assertFalse(later.standingIn)
            later.close()
        } finally {
            open.close()
            CodeThemes.choose(assertNotNull(CodeThemes.choices().firstOrNull { it.id == was }))
            CodeThemes.settle()
        }
    }

    @Test
    fun aLanguageNamedAheadIsColouredInItsFirstFileUnderEachThemeChosen() {
        CodeThemes.ensureLoaded()
        CodeThemes.settle()
        val was = CodeThemes.currentId
        val named = Language.forFile("a.yaml")
        CodeThemes.readyAhead(listOf(named))
        settleAhead()
        try {
            CodeThemes.choose(CodeThemes.choices().first { it.id == "ditto:one-dark-pro" })
            settleAhead()
            val first = editor("a.yaml", "a: 1 # one\n")
            first.colourFor(CodeThemes.current)
            assertFalse(first.standingIn, "the first file shows coloured at once")
            first.close()
        } finally {
            CodeThemes.choose(assertNotNull(CodeThemes.choices().firstOrNull { it.id == was }))
            settleAhead()
        }
    }

    /** Waits for the languages named ahead too: each is a task that adds the next. */
    private fun settleAhead() = repeat(4) { CodeThemes.settle() }

    @Test
    fun theThemeListIsWholeOnceShown() {
        CodeThemes.ensureLoaded()
        // Asked for while the theme kept is still being read.
        CodeThemes.refresh()
        CodeThemes.settle()
        assertEquals(CodeThemes.choices().map { it.id }, CodeThemes.found.map { it.id })
        assertTrue(CodeThemes.found.isNotEmpty())
    }
}
