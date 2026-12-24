package ditto.ide.module

import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.v2.runComposeUiTest
import ditto.ide.code.Place
import toolkit.ui.EditorTheme
import java.nio.file.Files
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Introduce variable in a Kotlin tab as it is seen: its row in the right-click menu with its keys, and the list it opens under the caret. */
@OptIn(ExperimentalTestApi::class)
class IntroduceVariableScreenTest {
    private val scratch = Files.createTempDirectory("ditto-introduce-screen")
    init {
        scratch.resolve("Area.kt").writeText("package game\n\nfun area(width: Int): Int {\n    val a = width * 2 + 1\n    return width * 2\n}\n")
        scratch.resolve("Room.kt").writeText("package game\n\n/**\n * The floor a room of [width] by twice as deep covers,\n * with a border of one all round.\n */\nfun floor(width: Int): Int {\n    val a = width * 2 + 1\n    return width * 2\n}\n")
    }
    private val host = DirectoryHost(scratch)

    @AfterTest
    fun cleanUp() {
        host.close()
        scratch.toFile().deleteRecursively()
    }

    private fun shot(test: androidx.compose.ui.test.ComposeUiTest, name: String) = System.getenv("DITTO_IDE_TEST_SHOTS")?.let { directory ->
        java.io.File(directory).mkdirs()
        javax.imageio.ImageIO.write(test.onAllNodes(isRoot()).onLast().captureToImage().toAwtImage(), "png", java.io.File(directory, "$name.png"))
    }

    @Test
    fun theMenuOffersItWithItsKeys() = runComposeUiTest {
        val tab = host.opened("Area.kt")
        val editor = tab.document.editor
        setContent { EditorTheme { tab.Content(Modifier) } }
        waitForIdle()
        onAllNodes(isRoot()).onLast().performMouseInput { rightClick(Offset(172f, 108f)) }
        waitForIdle()
        assertTrue(onAllNodesWithText("Introduce variable…").fetchSemanticsNodes().isNotEmpty(), "Introduce Variable is in the menu")
        assertTrue(onAllNodesWithText(ditto.ide.code.keysHere("Ctrl+Alt+V")).fetchSemanticsNodes().isNotEmpty(), "with its keys, as the keymap has them")
        shot(this, "introduce-variable-menu")
    }

    @Test
    fun itListsTheCaretsExpressionsUnderTheCaret() = runComposeUiTest {
        val tab = host.opened("Area.kt")
        val editor = tab.document.editor
        setContent { EditorTheme { tab.Content(Modifier) } }
        waitForIdle()
        editor.selectOne(Place(3, editor.buffer.line(3).indexOf("* 2")))
        waitForIdle()
        assertNotNull(tab.document.commands.introduceVariable).invoke()
        waitUntil(timeoutMillis = 60_000) { onAllNodesWithText("width * 2 + 1").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(onAllNodesWithText("Expressions").fetchSemanticsNodes().isNotEmpty())
        shot(this, "introduce-variable-expressions")
    }

    @Test
    fun whileTheNameIsTypedItsChoicesShowUnderIt() = runComposeUiTest {
        val tab = host.opened("Room.kt")
        val editor = tab.document.editor
        setContent { EditorTheme { tab.Content(Modifier) } }
        waitForIdle()
        val line = editor.buffer.line(7)
        editor.selectOne(Place(7, line.indexOf("width * 2 + 1")), Place(7, line.indexOf("width * 2 + 1") + "width * 2 + 1".length))
        waitForIdle()
        assertNotNull(tab.document.commands.introduceVariable).invoke()
        waitUntil(timeoutMillis = 60_000) { onAllNodesWithText("Specify type explicitly").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(onAllNodesWithText("Declare with var").fetchSemanticsNodes().isNotEmpty())
        assertTrue(onAllNodesWithText("Alt+T").fetchSemanticsNodes().isNotEmpty())
        shot(this, "introduce-variable-naming")
    }
}
