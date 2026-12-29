package ditto.ide

import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeScene
import ditto.ide.code.Place
import ditto.ide.code.onUi
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import toolkit.appshell.keys.KeyChord
import toolkit.appshell.keys.KeyCodes
import toolkit.appshell.keys.KeyHold
import toolkit.files.FilePath
import toolkit.files.filePath
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.TimeSource
import kotlin.time.Duration.Companion.milliseconds

/** Inspect by its key, a chosen one (Shift+F1) or Alt alone: tapped, it stays until it is put away; held, it goes as the key is let go of. */
class InspectTest {
    private val directory: Path = Files.createTempDirectory("ditto-inspect")
    private val documents = CodeDocuments(object : CodeHost {
        override val root: FilePath get() = directory.filePath
        override val sourceDirectory: FilePath? get() = null
        override val log: CodeLog = object : CodeLog {
            override fun info(message: String) = Unit
            override fun warning(message: String) = Unit
            override fun error(message: String, failure: Throwable?) = Unit
        }
        override fun show(document: CodeDocument) = Unit
        override val projectFind: ProjectFindState = ProjectFindState({ directory.filePath }, { emptyMap() }, { null })
        override val keys = DocumentKeys({ null }) { action, chord -> chord in if (action.id == CodeEditor.INSPECT) listOf(KeyChord(KeyCodes.F1, shift = true)) else action.defaults }
    })
    private val text = "package game\n\n/** The numbers drawn. */\nval numbers = listOf(1, 2)\nval names = numbers.map { it.toString() }\n\n\n\n\n\n\n"

    @AfterEach
    fun cleanUp() {
        documents.close()
        directory.toFile().deleteRecursively()
    }

    private fun shows(test: (CodeScene, CodeDocument, () -> Inspection?) -> Unit) {
        Files.writeString(directory.resolve("Use.kt"), text)
        val document = assertNotNull(documents.openFile(directory.resolve("Use.kt").filePath))
        CodeScene(document.editor, width = 800, height = 400) { CodeDocumentPanel(documents, document) }.use { scene ->
            onUi { document.editor.selectOne(Place(4, 14)) }
            scene.renderUntil("the command") { document.commands.inspect != null }
            test(scene, document) { onUi { document.commands.inspectionShown() } }
        }
    }

    private fun CodeScene.tap() = key(KeyEvent.VK_F1, InputEvent.SHIFT_DOWN_MASK)

    @Test
    fun aTapKeepsItOpenUntilEscAPressTypingOrAnotherTap() = shows { scene, document, shown ->
        scene.tap()
        scene.renderUntil("shown") { document.commands.inspectionShown() != null }
        assertEquals(Inspection("List<Int>", "val numbers", "game · Use.kt", "The numbers drawn."), shown())
        scene.frames(30)
        assertNotNull(shown(), "a tap leaves it")
        scene.save(scene.render(), Path.of("build/inspect/tap.png"))
        scene.key(KeyEvent.VK_ESCAPE)
        assertNull(shown(), "Esc")
        for ((what, away) in listOf<Pair<String, () -> Unit>>(
            // Pressed right of it: hints that come late move it along its line and down.
            "another tap" to { scene.tap() }, "a press" to { scene.click(600f, 300f) }, "a caret key" to { scene.key(KeyEvent.VK_LEFT) }, "typing" to { scene.type("x") },
        )) {
            onUi { document.editor.selectOne(Place(4, 14)) }
            scene.tap()
            scene.renderUntil("shown before $what") { document.commands.inspectionShown() != null }
            away()
            scene.frames(3)
            assertNull(shown(), what)
        }
    }

    @Test
    fun heldItGoesAsTheKeyIsLetGoOf() = shows { scene, document, shown ->
        scene.press(KeyEvent.VK_F1, InputEvent.SHIFT_DOWN_MASK)
        scene.renderUntil("shown while held") { document.commands.inspectionShown() != null }
        repeat(30) {
            scene.press(KeyEvent.VK_F1, InputEvent.SHIFT_DOWN_MASK)
            scene.render().close()
        }
        assertNotNull(shown(), "the key's repeats leave it")
        scene.release(KeyEvent.VK_F1, InputEvent.SHIFT_DOWN_MASK)
        assertNull(shown())
    }

    /** What the window's keymap gives Alt alone, as the document declares it. */
    private fun altOf(document: CodeDocument): KeyHold {
        val action = document.keyActions.single { KeyChord.alone(KeyCodes.ALT) in it.defaults }
        assertEquals(CodeEditor.INSPECT, action.id)
        return assertNotNull(action.hold)
    }

    private fun CodeScene.wait(millis: Long) {
        val until = TimeSource.Monotonic.markNow() + millis.milliseconds
        renderUntil("$millis ms") { until.hasPassedNow() }
    }

    @Test
    fun altTappedKeepsItOpenAndHeldPeeks() = shows { scene, document, shown ->
        val alt = altOf(document)
        onUi { alt.pressed(); alt.released() }
        scene.renderUntil("shown by a tap") { document.commands.inspectionShown() != null }
        scene.wait(2 * InspectState.PEEK_MILLIS)
        assertNotNull(shown(), "a tap leaves it")
        onUi { alt.pressed(); alt.released() }
        scene.wait(2 * InspectState.PEEK_MILLIS)
        assertNull(shown(), "another tap")
        onUi { alt.pressed() }
        scene.renderUntil("shown while held") { document.commands.inspectionShown() != null }
        onUi { alt.released() }
        scene.wait(2 * InspectState.PEEK_MILLIS)
        assertNull(shown(), "let go of")
    }

    /** Alt+Enter, Alt+Tab, Alt and a press: what Alt began is cancelled, and nothing shows, scrolls or is said. */
    @Test
    fun altAsPartOfAnotherKeyShowsNothing() = shows { scene, document, shown ->
        val alt = altOf(document)
        onUi { alt.pressed() }
        scene.frames(3)
        assertNull(shown(), "not before it is held")
        onUi { alt.cancelled() }
        scene.wait(3 * InspectState.PEEK_MILLIS)
        assertNull(shown(), "at once")
        onUi { alt.pressed() }
        scene.renderUntil("shown while held") { document.commands.inspectionShown() != null }
        onUi { alt.cancelled() }
        scene.wait(2 * InspectState.PEEK_MILLIS)
        assertNull(shown(), "after a while")
        onUi { document.editor.selectOne(Place(7, 0)); alt.pressed(); alt.cancelled() }
        scene.wait(2 * InspectState.PEEK_MILLIS)
        assertNull(document.editor.hint)
    }

    @Test
    fun whereThereIsNothingItSaysSo() = shows { scene, document, shown ->
        onUi { document.editor.selectOne(Place(7, 0)) }
        scene.tap()
        scene.renderUntil("told") { document.editor.hint != null }
        assertNull(shown())
    }

    /** Longer than the view has room for, it stays off its line, and moves with it. */
    @Test
    fun aLongOneStaysOffItsLineAndScrollsWithIt() {
        val words = (1..60).joinToString("\n") { " * Line $it of what the shape is about, long enough to be wrapped by a popup of this width, as documentation is." }
        Files.writeString(directory.resolve("Long.kt"), "package game\n\n/**\n$words\n */\nclass Shape(val width: Int, val height: Int)\n\nfun make(): Shape? = null\n")
        val document = assertNotNull(documents.openFile(directory.resolve("Long.kt").filePath))
        CodeScene(document.editor, width = 500, height = 260) { CodeDocumentPanel(documents, document) }.use { scene ->
            onUi { document.editor.selectOne(Place(66, 13)) }
            scene.renderUntil("the command") { document.commands.inspect != null }
            scene.tap()
            scene.renderUntil("shown, the caret brought into sight") { document.commands.inspectionShown() != null }
            scene.frames(5)
            scene.save(scene.render(), Path.of("build/inspect/long.png"))
            scene.wheel(2f, 200f, 20f)
            scene.frames(20)
            assertNotNull(document.commands.inspectionShown(), "scrolled with the text")
            assertEquals("class Shape(val width: Int, val height: Int)", document.commands.inspectionShown()?.declaration)
        }
    }
}
