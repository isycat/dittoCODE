package ditto.ide.code

import kotlin.concurrent.thread
import org.junit.jupiter.api.Test

/**
 * A file whose tab is first composed as the kept theme is read gets its colours (CODE-33). It meets the fault only in a
 * process where nothing has composed in the theme before: run alone. [SharedStateTest] covers the cause anywhere.
 */
class ColoursAtFirstCompositionTest {
    @Test
    fun aFileFirstComposedAsTheThemeIsReadIsColoured() {
        val editor = onUi { CodeEditor("a: 1 # one\n", Language.forFile("a.yaml")) }
        // The themes are there before the window composes, as a program that asks for them at its start has them.
        CodeThemes.settle()
        var first = true
        OffScreenScene(400, 200) {
            if (first) {
                first = false
                thread {
                    CodeThemes.ensureLoaded()
                    CodeThemes.settle()
                }.join()
            }
            CodeView(editor, CodeThemes.current)
        }.use { scene ->
            scene.renderUntil("the file's colours", System::nanoTime, limitSeconds = 10) { onUi { !editor.standingIn && editor.highlighter.lexer is StyledLexer } }
        }
        onUi { editor.close() }
    }
}
