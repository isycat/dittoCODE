package ditto.ide

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.runBlocking
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeFont
import ditto.ide.code.load
import ditto.ide.code.CodeScene
import ditto.ide.code.CodeView
import ditto.ide.code.FindQuery
import ditto.ide.code.JetBrainsSchemes
import ditto.ide.code.Language
import ditto.ide.code.Place
import ditto.ide.textmate.TextMateWarmup
import ditto.ide.code.VsCodeThemes
import java.nio.file.Path
import org.junit.jupiter.api.Test
import kotlin.test.assertTrue

/** The find panel drawn over the code with its matches, under a JetBrains scheme and a VS Code theme. */
class EditorFindPanelTest {
    private val themes = Path.of(System.getProperty("user.dir")).resolve("src/jvmTest/resources/themes")

    @Test
    fun theMatchesShowInEachThemesOwnColours() {
        val text = Path.of(System.getProperty("user.dir")).resolve("src/jvmTest/resources/conformance/CodeActions.kt").toFile().readText().replace("\r\n", "\n")
        val cases = listOf(
            "isycat" to JetBrainsSchemes.load(themes.resolve("isycat.icls"), CodeFont(listOf("Source Code Pro"), 13f, 1.2f)),
            "one-dark-pro" to VsCodeThemes.theme(VsCodeThemes.oneDarkPro()),
        )
        for ((name, theme) in cases) {
            val editor = CodeEditor(text, Language.forFile("x.kt"))
            val find = FindState(editor)
            CodeScene(editor, theme, width = 1100, height = 520, content = { focus ->
                Box(Modifier.fillMaxSize()) {
                    CodeView(editor, theme, Modifier.fillMaxSize(), focusRequester = focus)
                    EditorFindPanel(find, editor) { focus.requestFocus() }
                }
            }).use { scene ->
                editor.selectOne(Place(18, 0))
                editor.scrollY = 14f * 16f
                find.open(replace = true)
                find.change(FindQuery("selection"))
                var image = scene.render()
                runBlocking { find.search(newQuery = true) }
                TextMateWarmup.settle()
                repeat(40) { if (editor.standingIn || !editor.highlighter.caughtUp) image = scene.render() }
                image = scene.render()
                assertTrue(find.found.size > 10, "matches of 'selection': ${find.found.size}")
                assertTrue(find.current >= 0)
                CodeScene.captures?.let { scene.save(image, it.resolve("find-panel-$name.png")) }
            }
        }
    }

    /** With nothing typed the panel ends at its field: no count, and no steps between matches standing alone. */
    @OptIn(ExperimentalTestApi::class)
    @Test
    fun theCountAndItsStepsShowOnceSomethingIsSearchedFor() = runComposeUiTest {
        val editor = CodeEditor("one two one", Language.forFile("x.txt"))
        val find = FindState(editor).also { it.open(replace = false) }
        setContent { Box(Modifier.size(900.dp, 400.dp)) { EditorFindPanel(find, editor) {} } }
        val steps = listOf("Previous occurrence", "Next occurrence")
        for (step in steps) onNodeWithContentDescription(step).assertDoesNotExist()
        find.change(FindQuery("one"))
        waitForIdle()
        for (step in steps) onNodeWithContentDescription(step).assertExists()
        // Nothing found is still an answer.
        find.change(FindQuery("three"))
        waitForIdle()
        for (step in steps) onNodeWithContentDescription(step).assertExists()
        find.change(FindQuery(""))
        waitForIdle()
        for (step in steps) onNodeWithContentDescription(step).assertDoesNotExist()
    }
}
