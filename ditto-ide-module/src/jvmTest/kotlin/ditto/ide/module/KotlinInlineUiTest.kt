package ditto.ide.module

import ditto.ide.code.kotlin.JvmKotlinAnalyses
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import kotlinx.coroutines.runBlocking
import ditto.ide.KotlinInlineUi
import ditto.ide.code.Place
import ditto.ide.code.awaitThat
import java.nio.file.Files
import kotlin.io.path.createDirectories
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import toolkit.files.filePath

/**
 * Inline (Ctrl+Alt+N) in Kotlin: IntelliJ's choices listed, each marking what it changes; the declaration's
 * code put in place of its uses in every file of the module, open or not, as one undo step; a local variable used
 * once inlined at once.
 */
@OptIn(androidx.compose.ui.InternalComposeUiApi::class)
class KotlinInlineUiTest {
    private val scratch = Files.createTempDirectory("ditto-inline")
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
    fun aFunctionIsInlinedInEveryFileAsOneStep() = runBlocking {
        val src = scratch.resolve("src").also { it.createDirectories() }
        val here = src.resolve("Score.kt")
        val there = src.resolve("Board.kt")
        val hereBefore = "package game\n\nfun double(x: Int) = x * 2\n\nfun score(hits: Int) = double(hits) + 1\n"
        val thereBefore = "package game\n\nfun board(lives: Int) {\n    println(double(lives))\n}\n"
        here.writeText(hereBefore)
        there.writeText(thereBefore)
        val document = assertNotNull(documents.openFile(here.filePath))
        val editor = document.editor
        val ui = KotlinInlineUi(JvmKotlinAnalyses(), editor, document, documents, this)
        // The caret on the use: inline all and remove it, all and keep it, or this use only.
        editor.selectOne(Place(4, editor.buffer.line(4).indexOf("double") + 2))
        ui.start()?.join()
        val choice = assertNotNull(ui.choice, said())
        assertEquals(listOf("Inline all and remove the function", "Inline all and keep the function", "Inline this only and keep the function"), choice.items)
        assertEquals("Inline Function", choice.title)
        assertTrue(ui.key(key(Key.Enter)))
        awaitThat("the function inlined") { !ui.active && document.text != hereBefore }
        assertEquals("package game\n\nfun score(hits: Int) = hits * 2 + 1\n", document.text, said())
        assertEquals("package game\n\nfun board(lives: Int) {\n    println(lives * 2)\n}\n", there.readText())
        assertEquals("Inline Function", editor.undo.nextUndo?.name)
        // One step: undone here, the file not open is as it was too.
        editor.undo.undo()
        assertEquals(hereBefore, document.text)
        assertEquals(thereBefore, there.readText(), said())
    }

    @Test
    fun aVariableUsedOnceIsInlinedAtOnce() = runBlocking {
        val src = scratch.resolve("src").also { it.createDirectories() }
        val file = src.resolve("Speed.kt")
        val before = "package game\n\nfun speed(distance: Float, time: Float): Float {\n    val rate = distance / time\n    return rate * 2f\n}\n"
        file.writeText(before)
        val document = assertNotNull(documents.openFile(file.filePath))
        val editor = document.editor
        val ui = KotlinInlineUi(JvmKotlinAnalyses(), editor, document, documents, this)
        editor.selectOne(Place(3, 9))
        ui.start()?.join()
        awaitThat("the variable inlined") { !ui.active && document.text != before }
        assertNull(ui.choice)
        assertEquals("package game\n\nfun speed(distance: Float, time: Float): Float {\n    return distance / time * 2f\n}\n", document.text, said())
        editor.undo.undo()
        assertEquals(before, document.text)
    }
}
