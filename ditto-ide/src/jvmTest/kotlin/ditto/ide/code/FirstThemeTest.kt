package ditto.ide.code

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.snapshots.SnapshotStateObserver
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Code opened before the chosen theme or its language is ready: plain until it is, never in another theme's colours. */
class FirstThemeTest {
    private val text = "fun main() = println(\"text\") // a comment\n"

    /** Whether the first line shows in one colour under [theme]. */
    private fun plain(editor: CodeEditor, theme: CodeTheme): Boolean {
        val lexer = editor.highlighter.lexer
        val spans = editor.highlighter.tokens(0)
        return (spans.indices step 3).all { i ->
            val style = (lexer as? StyledLexer)?.style(spans[i + 2]) ?: theme.style(spans[i + 2])
            style.foreground == null || style.foreground == theme.palette.foreground
        }
    }

    @Test
    fun codeIsPlainUntilTheChosenThemeIsReadThenInItsColours() {
        val editor = CodeEditor(text, Language.forFile("Main.kt"))
        editor.colourFor(Themes.AWAITED)
        assertSame(PlainLexer, editor.highlighter.lexer)
        assertTrue(plain(editor, Themes.AWAITED))

        // A theme no language has been made ready under yet.
        val theme = VsCodeThemes.theme(VsCodeThemes.githubDark(), name = "GitHub Dark Default", source = "test")
        editor.colourFor(theme)
        assertTrue(editor.standingIn)
        assertTrue(plain(editor, theme))

        ditto.ide.textmate.TextMateWarmup.settle()
        editor.colourFor(theme)
        assertFalse(editor.standingIn)
        assertFalse(plain(editor, theme))
        editor.close()
    }

    @Test
    fun aViewShowingTheFileIsToldOfALanguageSetOnItSoItAsksForItsColours() {
        val theme = VsCodeThemes.theme(VsCodeThemes.githubDark(), name = "GitHub Dark Default", source = "test")
        val editor = CodeEditor("a: 1 # one\n", Language.PLAIN)
        editor.colourFor(theme)
        var told = false
        val view = SnapshotStateObserver { it() }
        view.start()
        try {
            view.observeReads(Unit, { told = true }) { editor.colourFor(theme) }
            editor.language = Language.forFile("a.yaml")
            assertTrue(editor.standingIn)
            Snapshot.sendApplyNotifications()
            assertTrue(told, "nothing had the view ask again: the text would stay plain")
        } finally {
            view.stop()
            view.clear()
            editor.close()
        }
    }

    @Test
    fun theThemeAwaitedHasDittoDarksSurfaces() = assertEquals(Themes.DITTO_DARK.palette, Themes.AWAITED.palette)
}
