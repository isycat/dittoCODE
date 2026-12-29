package ditto.ide.module

import ditto.ide.code.kotlin.JvmKotlinAnalyses
import ditto.ide.code.kotlin.KotlinFollow
import ditto.ide.code.kotlin.KotlinAction
import ditto.ide.IntentionsUi
import ditto.ide.KotlinIntentionSource
import kotlinx.coroutines.runBlocking
import ditto.ide.code.Place
import ditto.ide.code.awaitThat
import java.nio.file.Files
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import toolkit.files.filePath

/** Alt+Enter in Kotlin: the actions for the caret listed, one applied as a single undo step named after it. */
class KotlinIntentionsUiTest {
    private val scratch = Files.createTempDirectory("ditto-kotlin-intentions")
    private val host = DirectoryHost(scratch)
    private val documents = host.code.documents

    @AfterTest
    fun cleanUp() {
        host.close()
        scratch.toFile().deleteRecursively()
    }

    /** What was said, where a list or an action did not come: a failed analysis, or none to offer. */
    private fun said() = host.documents.log.entries.joinToString("\n") { "${it.message}\n${it.detail.orEmpty()}" }.ifEmpty { "nothing was said" }

    /** The list for the caret, waiting for its analysis however long that takes. */
    private suspend fun shown(ui: IntentionsUi<KotlinAction>): IntentionsUi.Open<KotlinAction> {
        ui.show()?.join()
        return assertNotNull(ui.open, "no list opened: ${said()}")
    }

    @Test
    fun anArgumentIsNamedAndTheStepUndoes() = runBlocking {
        val src = scratch.resolve("src").also { it.createDirectories() }
        val use = src.resolve("Use.kt")
        val before = "package game\n\nfun area(width: Int, height: Int) = width * height\n\nval a = area(2, 3)\n"
        use.writeText(before)
        val document = assertNotNull(documents.openFile(use.filePath))
        val editor = document.editor
        val ui = IntentionsUi(editor, document, documents, this, KotlinIntentionSource(JvmKotlinAnalyses(), editor, document, documents, KotlinFollow.newDocument()))
        editor.selectOne(Place(4, editor.buffer.line(4).indexOf("2")))
        val open = shown(ui)
        val texts = open.actions.map { it.text }
        assertTrue("Add 'width =' to argument" in texts && "Add names to call arguments" in texts, texts.toString())
        ui.apply(open.actions.first { it.text == "Add 'width =' to argument" })?.join()
        assertEquals("package game\n\nfun area(width: Int, height: Int) = width * height\n\nval a = area(width = 2, 3)\n", document.text, said())
        assertEquals("Add 'width =' to argument", editor.undo.nextUndo?.name)
        editor.undo.undo()
        assertEquals(before, document.text)
    }

    @Test
    fun changeVisibilityAsksWhichAndMakesTheDeclarationThat() = runBlocking {
        val src = scratch.resolve("src").also { it.createDirectories() }
        val use = src.resolve("Shapes.kt")
        val before = "package game\n\nclass Shapes {\n    fun area() = 1\n}\n"
        use.writeText(before)
        val document = assertNotNull(documents.openFile(use.filePath))
        val editor = document.editor
        val ui = IntentionsUi(editor, document, documents, this, KotlinIntentionSource(JvmKotlinAnalyses(), editor, document, documents, KotlinFollow.newDocument()))
        editor.selectOne(Place(3, editor.buffer.line(3).indexOf("fun")))
        val listed = shown(ui).actions.first { it.text == "Change visibility…" }
        // Chosen, it lists its choices under IntelliJ's title, the text as it was: nothing is worked out for that.
        assertNull(ui.apply(listed))
        val choices = assertNotNull(ui.open)
        assertEquals("Change Visibility", choices.title)
        assertEquals(listOf("private", "protected", "internal"), choices.actions.map { it.text })
        assertEquals(before, document.text)
        ui.apply(choices.actions.first { it.text == "private" })?.join()
        assertEquals("package game\n\nclass Shapes {\n    private fun area() = 1\n}\n", document.text, said())
        assertEquals("private", editor.undo.nextUndo?.name)
    }

    @OptIn(androidx.compose.ui.InternalComposeUiApi::class)
    private fun altEnter() = androidx.compose.ui.input.key.KeyEvent(androidx.compose.ui.input.key.Key.Enter, androidx.compose.ui.input.key.KeyEventType.KeyDown, isAltPressed = true)

    @Test
    fun altEnterAgainLeavesTheListAndNothingOpensWhileBusy(): Unit = runBlocking {
        val src = scratch.resolve("src").also { it.createDirectories() }
        val use = src.resolve("Use.kt")
        val before = "package game\n\nfun area(width: Int, height: Int) = width * height\n\nval a = area(2, 3)\n"
        use.writeText(before)
        val document = assertNotNull(documents.openFile(use.filePath))
        val editor = document.editor
        var busy = true
        val ui = IntentionsUi(editor, document, documents, this, KotlinIntentionSource(JvmKotlinAnalyses(), editor, document, documents, KotlinFollow.newDocument())) { busy }
        editor.selectOne(Place(4, editor.buffer.line(4).indexOf("2")))
        // Another list holding the keys, the key is not taken, and nothing is asked for that could open one later.
        assertTrue(!ui.key(altEnter()), "another list holds the keys")
        assertEquals(null, ui.open)
        busy = false
        assertTrue(ui.key(altEnter()))
        awaitThat("the list opening") { ui.open != null }
        // Held, the key stays with the list and applies nothing: Enter with Alt neither applies nor asks again.
        assertTrue(ui.key(altEnter()), "held, the key stays with the list")
        assertEquals(before, document.text, "and applies nothing")
        assertNotNull(ui.open)
    }
}
