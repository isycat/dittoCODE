package ditto.ide.module

import ditto.ide.code.kotlin.JvmKotlinAnalyses
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import kotlinx.coroutines.runBlocking
import ditto.ide.KotlinExtractFunctionUi
import ditto.ide.code.CodeActions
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

/**
 * Extract function (Ctrl+Alt+M) in Kotlin: the expressions round the caret listed, then where the function
 * goes, each previewed; what it would break listed first; the function made as one undo step, its name then typed in
 * place in the declaration and the call.
 */
@OptIn(androidx.compose.ui.InternalComposeUiApi::class)
class KotlinExtractFunctionUiTest {
    private val scratch = Files.createTempDirectory("ditto-extract-function")
    private val host = DirectoryHost(scratch)
    private val documents = host.code.documents

    @AfterTest
    fun cleanUp() {
        host.close()
        scratch.toFile().deleteRecursively()
    }

    private fun said() = host.documents.log.entries.joinToString("\n") { "${it.message}\n${it.detail.orEmpty()}" }.ifEmpty { "nothing was said" }

    private fun key(key: Key) = KeyEvent(key, KeyEventType.KeyDown)

    @Test
    fun statementsAreExtractedAsOneStepAndTheNameTypedInPlace() = runBlocking {
        val src = scratch.resolve("src").also { it.createDirectories() }
        val file = src.resolve("Score.kt")
        val before = "package game\n\nfun score(hits: Int, misses: Int): Int {\n    val total = hits + misses\n    println(total)\n    return hits * 2\n}\n"
        file.writeText(before)
        val document = assertNotNull(documents.openFile(file.filePath))
        val editor = document.editor
        val ui = KotlinExtractFunctionUi(JvmKotlinAnalyses(), editor, document, documents, this)
        editor.selectOne(Place(3, 4), Place(4, editor.buffer.line(4).length))
        ui.start()?.join()
        awaitThat("the function made") { ui.naming != null }
        assertNull(ui.choice, "statements of a top-level function: one place, nothing to choose")
        assertEquals(
            "package game\n\nfun score(hits: Int, misses: Int): Int {\n    extracted(hits, misses)\n    return hits * 2\n}\n\n" +
                "private fun extracted(hits: Int, misses: Int) {\n    val total = hits + misses\n    println(total)\n}\n",
            document.text, said(),
        )
        assertEquals("Extract function extracted", editor.undo.nextUndo?.name)
        // Typed in place, the name changes in the declaration and the call at once; Enter keeps it.
        assertEquals(2, editor.selections.size)
        CodeActions.type(editor, "report")
        assertTrue(ui.key(key(Key.Enter)))
        assertNull(ui.naming)
        assertEquals(
            "package game\n\nfun score(hits: Int, misses: Int): Int {\n    report(hits, misses)\n    return hits * 2\n}\n\n" +
                "private fun report(hits: Int, misses: Int) {\n    val total = hits + misses\n    println(total)\n}\n",
            document.text,
        )
        editor.undo.undo()
        editor.undo.undo()
        assertEquals(before, document.text, "the name typed, then the function, undo")
    }

    @Test
    fun theCaretsExpressionIsChosenThenWhereTheFunctionGoes() = runBlocking {
        val src = scratch.resolve("src").also { it.createDirectories() }
        val file = src.resolve("Room.kt")
        file.writeText("package game\n\nclass Room(val width: Int) {\n    fun floor(): Int = width * 2 + 1\n}\n")
        val document = assertNotNull(documents.openFile(file.filePath))
        val editor = document.editor
        val ui = KotlinExtractFunctionUi(JvmKotlinAnalyses(), editor, document, documents, this)
        editor.selectOne(Place(3, editor.buffer.line(3).indexOf("* 2")))
        ui.start()?.join()
        val expressions = assertNotNull(ui.choice, "no list opened: ${said()}")
        assertEquals("Expressions", expressions.title)
        assertEquals(listOf("width * 2", "width * 2 + 1"), expressions.items)
        ui.pick(0)
        // A top-level class's member can go in the class or the file, as IntelliJ offers.
        val targets = assertNotNull(ui.choice, "no places listed: ${said()}")
        assertEquals("Extract into", targets.title)
        assertEquals(listOf("class Room", "file Room.kt"), targets.items)
        assertTrue(ui.key(key(Key.DirectionDown)))
        assertTrue(ui.key(key(Key.Enter)))
        awaitThat("the function made") { ui.naming != null }
        assertEquals(
            "package game\n\nclass Room(val width: Int) {\n    fun floor(): Int = i() + 1\n}\n\nprivate fun Room.i(): Int = width * 2\n",
            document.text, said(),
        )
        assertTrue("i" in assertNotNull(ui.naming).suggestions)
        assertTrue(ui.key(key(Key.Escape)))
        assertNull(ui.naming)
    }

    @Test
    fun whatItWouldBreakIsListedBeforeAnythingChanges() = runBlocking {
        val src = scratch.resolve("src").also { it.createDirectories() }
        val file = src.resolve("Door.kt")
        val before = "package game\n\nclass Door {\n    private var open = false\n        private set\n\n    fun shut() {\n        open = false\n    }\n}\n"
        file.writeText(before)
        val document = assertNotNull(documents.openFile(file.filePath))
        val editor = document.editor
        val ui = KotlinExtractFunctionUi(JvmKotlinAnalyses(), editor, document, documents, this)
        val line = editor.buffer.line(7)
        editor.selectOne(Place(7, line.indexOf("open")), Place(7, line.length))
        ui.start()?.join()
        // Into the file the private property cannot be read, as IntelliJ's conflicts say.
        val targets = assertNotNull(ui.choice, "no places listed: ${said()}")
        ui.pick(1)
        awaitThat("the problems listed") { ui.choice != null }
        val problems = assertNotNull(ui.choice)
        assertEquals("Problems found", problems.title)
        assertEquals(listOf("Extract anyway", "Cancel"), problems.items)
        assertEquals(1, problems.chosen, "cancelling is offered first")
        assertTrue(ui.key(key(Key.Enter)))
        assertNull(ui.choice)
        assertEquals(before, document.text, "nothing changed: ${targets.items}")
    }
}
