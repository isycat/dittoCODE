package ditto.ide.module

import ditto.ide.code.kotlin.JvmKotlinAnalyses
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import kotlinx.coroutines.runBlocking
import ditto.ide.IntroduceVariableChoices
import ditto.ide.KotlinIntroduceVariableUi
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
 * Introduce variable (Ctrl+Alt+V) in Kotlin: the expressions round the caret listed, then the occurrences,
 * each previewed; the variable introduced as one undo step, its name then typed in place at every use.
 */
@OptIn(androidx.compose.ui.InternalComposeUiApi::class)
class KotlinIntroduceVariableUiTest {
    private val scratch = Files.createTempDirectory("ditto-introduce-variable")
    private val host = DirectoryHost(scratch)
    private val documents = host.code.documents

    @AfterTest
    fun cleanUp() {
        IntroduceVariableChoices.declareWithVar = false
        IntroduceVariableChoices.specifyType = false
        host.close()
        scratch.toFile().deleteRecursively()
    }

    private fun said() = host.documents.log.entries.joinToString("\n") { "${it.message}\n${it.detail.orEmpty()}" }.ifEmpty { "nothing was said" }

    private fun key(key: Key) = KeyEvent(key, KeyEventType.KeyDown)

    private fun alt(key: Key) = KeyEvent(key, KeyEventType.KeyDown, isAltPressed = true)

    private fun shiftKey(key: Key) = KeyEvent(key, KeyEventType.KeyDown, isShiftPressed = true)

    @Test
    fun theCaretsExpressionIsChosenThenEveryOccurrenceReplacedAsOneStepNamedInPlace() = runBlocking {
        val src = scratch.resolve("src").also { it.createDirectories() }
        val file = src.resolve("Area.kt")
        val before = "package game\n\nfun area(width: Int): Int {\n    val a = width * 2 + 1\n    return width * 2\n}\n"
        file.writeText(before)
        val document = assertNotNull(documents.openFile(file.filePath))
        val editor = document.editor
        val ui = KotlinIntroduceVariableUi(JvmKotlinAnalyses(), editor, document, documents, this)
        editor.selectOne(Place(3, editor.buffer.line(3).indexOf("* 2")))
        ui.start()?.join()
        // The caret's expressions, innermost first, as IntelliJ lists them.
        val expressions = assertNotNull(ui.choice, "no list opened: ${said()}")
        assertEquals("Expressions", expressions.title)
        assertEquals(listOf("width * 2", "width * 2 + 1"), expressions.items)
        ui.pick(0)
        val occurrences = assertNotNull(ui.choice, "no occurrences listed: ${said()}")
        assertEquals(listOf("Replace this occurrence only", "Replace all 2 occurrences"), occurrences.items)
        assertEquals(1, occurrences.chosen, "every occurrence is offered first")
        assertTrue(ui.key(key(Key.Enter)))
        awaitThat("the variable introduced") { ui.naming != null }
        assertEquals("package game\n\nfun area(width: Int): Int {\n    val i = width * 2\n    val a = i + 1\n    return i\n}\n", document.text, said())
        assertEquals("Introduce variable i", editor.undo.nextUndo?.name)
        // Typed in place, the name changes at every use at once; Enter keeps it, as no name suggested was chosen.
        assertEquals(3, editor.selections.size)
        CodeActions.type(editor, "twice")
        assertTrue(ui.key(key(Key.Enter)))
        assertNull(ui.naming)
        assertEquals("package game\n\nfun area(width: Int): Int {\n    val twice = width * 2\n    val a = twice + 1\n    return twice\n}\n", document.text)
        editor.undo.undo()
        editor.undo.undo()
        assertEquals(before, document.text, "the name typed, then the variable, undo")
    }

    @Test
    fun aSelectionIsIntroducedAtOnceAndANameSuggestedCanBeTaken() = runBlocking {
        val src = scratch.resolve("src").also { it.createDirectories() }
        val file = src.resolve("Greet.kt")
        file.writeText("package game\n\nfun greet(name: String) = println(name.length)\n")
        val document = assertNotNull(documents.openFile(file.filePath))
        val editor = document.editor
        val ui = KotlinIntroduceVariableUi(JvmKotlinAnalyses(), editor, document, documents, this)
        val line = editor.buffer.line(2)
        editor.selectOne(Place(2, line.indexOf("name.length")), Place(2, line.indexOf("name.length") + "name.length".length))
        ui.start()?.join()
        awaitThat("the variable introduced") { ui.naming != null }
        assertNull(ui.choice, "one expression, one place, one occurrence: nothing to choose")
        // The expression-bodied function is given a block, its type written as the body returned it.
        assertEquals("package game\n\nfun greet(name: String) {\n    val message = name.length\n    println(message)\n}\n", document.text, said())
        val naming = assertNotNull(ui.naming)
        assertEquals("message", naming.suggestions.first())
        assertTrue("length" in naming.suggestions, naming.suggestions.toString())
        repeat(naming.suggestions.indexOf("length") + 1) { assertTrue(ui.key(key(Key.DirectionDown))) }
        assertTrue(ui.key(key(Key.Enter)))
        assertEquals("package game\n\nfun greet(name: String) {\n    val length = name.length\n    println(length)\n}\n", document.text)
    }

    @Test
    fun whileTheNameIsTypedItCanBeAVarAndItsTypeWrittenOutWithTheImportItNeeds() = runBlocking {
        val src = scratch.resolve("src").also { it.createDirectories() }
        val file = src.resolve("Id.kt")
        file.writeText("package game\n\nfun id() {\n    println(java.util.UUID.randomUUID())\n}\n")
        val document = assertNotNull(documents.openFile(file.filePath))
        val editor = document.editor
        val ui = KotlinIntroduceVariableUi(JvmKotlinAnalyses(), editor, document, documents, this)
        val line = editor.buffer.line(3)
        val call = "java.util.UUID.randomUUID()"
        editor.selectOne(Place(3, line.indexOf(call)), Place(3, line.indexOf(call) + call.length))
        ui.start()?.join()
        awaitThat("the type worked out") { ui.naming?.typeWritten != null }
        val name = assertNotNull(ui.naming).suggestions.first()
        assertEquals("package game\n\nfun id() {\n    val $name = java.util.UUID.randomUUID()\n    println($name)\n}\n", document.text, said())
        assertEquals(false, ui.naming?.isVar)
        assertTrue(ui.key(alt(Key.V)))
        assertTrue(ui.key(alt(Key.T)))
        assertEquals("package game\n\nimport java.util.UUID\n\nfun id() {\n    var $name: UUID = java.util.UUID.randomUUID()\n    println($name)\n}\n", document.text)
        // The name is still typed at every use, the type and the import where they were put.
        CodeActions.type(editor, "made")
        assertEquals("package game\n\nimport java.util.UUID\n\nfun id() {\n    var made: UUID = java.util.UUID.randomUUID()\n    println(made)\n}\n", document.text)
        assertTrue(ui.key(alt(Key.T)))
        assertEquals("package game\n\nfun id() {\n    var made = java.util.UUID.randomUUID()\n    println(made)\n}\n", document.text)
        assertTrue(ui.key(alt(Key.T)))
        assertTrue(ui.key(key(Key.Enter)))
        assertNull(ui.naming)
        assertEquals("package game\n\nimport java.util.UUID\n\nfun id() {\n    var made: UUID = java.util.UUID.randomUUID()\n    println(made)\n}\n", document.text)
        // The choices are kept for the next variable, as IntelliJ keeps them.
        assertTrue(IntroduceVariableChoices.declareWithVar)
        assertTrue(IntroduceVariableChoices.specifyType)
    }

    @Test
    fun aDestructuringDeclarationsNamesAreTypedOneAfterAnother() = runBlocking {
        val src = scratch.resolve("src").also { it.createDirectories() }
        val file = src.resolve("Point.kt")
        file.writeText("package game\n\ndata class Point(val x: Int, val y: Int)\n\nfun main(point: Point) {\n    point\n}\n")
        val document = assertNotNull(documents.openFile(file.filePath))
        val editor = document.editor
        val ui = KotlinIntroduceVariableUi(JvmKotlinAnalyses(), editor, document, documents, this)
        val line = editor.buffer.line(5)
        editor.selectOne(Place(5, line.indexOf("point")), Place(5, line.indexOf("point") + "point".length))
        ui.start()?.join()
        val kind = assertNotNull(ui.choice, "no list opened: ${said()}")
        assertEquals(listOf("A single variable", "A destructuring declaration (x, y)"), kind.items)
        ui.pick(1)
        awaitThat("the declaration made") { ui.naming != null }
        assertEquals("package game\n\ndata class Point(val x: Int, val y: Int)\n\nfun main(point: Point) {\n    val (x, y) = point\n}\n", document.text, said())
        assertEquals(2, assertNotNull(ui.naming).parts)
        assertEquals(null, ui.naming?.isVar, "IntelliJ's template for the names has no choices")
        CodeActions.type(editor, "across")
        assertTrue(ui.key(key(Key.Tab)))
        assertEquals(1, ui.naming?.part)
        CodeActions.type(editor, "down")
        assertTrue(ui.key(shiftKey(Key.Tab)))
        assertEquals(0, ui.naming?.part)
        assertEquals("across", editor.buffer.text(editor.primary.start, editor.primary.end), "the name is selected whole, to be typed over")
        CodeActions.type(editor, "left")
        assertTrue(ui.key(key(Key.Tab)))
        assertTrue(ui.key(key(Key.Enter)))
        assertNull(ui.naming)
        assertEquals("package game\n\ndata class Point(val x: Int, val y: Int)\n\nfun main(point: Point) {\n    val (left, down) = point\n}\n", document.text)
    }

    @Test
    fun whatCannotBeIntroducedSaysWhy() = runBlocking {
        val src = scratch.resolve("src").also { it.createDirectories() }
        val file = src.resolve("Unit.kt")
        val before = "package game\n\nfun tick() {\n    println(1)\n}\n"
        file.writeText(before)
        val document = assertNotNull(documents.openFile(file.filePath))
        val editor = document.editor
        val ui = KotlinIntroduceVariableUi(JvmKotlinAnalyses(), editor, document, documents, this)
        val line = editor.buffer.line(3)
        editor.selectOne(Place(3, line.indexOf("println")), Place(3, line.length))
        ui.start()?.join()
        assertNull(ui.choice)
        assertNull(ui.naming)
        assertEquals(before, document.text)
        assertEquals("Cannot introduce a variable: cannot introduce expression of unit type", host.documents.told(null)?.text)
    }
}
