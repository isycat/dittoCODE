package ditto.ide

import toolkit.files.FilePath
import toolkit.files.filePath
import ditto.ide.code.CodeScene
import ditto.ide.code.Place
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Kotlin's in-place rename, by its keys: Shift+F6, the new name typed at every use here, Enter renaming it in the module's other files too. */
class KotlinRenameTest {
    private val dir = Files.createTempDirectory("kotlin-rename")
    private val documents = CodeDocuments(object : CodeHost {
        override val root: FilePath get() = dir.filePath
        override val sourceDirectory: FilePath? get() = dir.filePath
        override val log: CodeLog = object : CodeLog {
            override fun info(message: String) = Unit
            override fun warning(message: String) = Unit
            override fun error(message: String, failure: Throwable?) = Unit
        }
        override fun show(document: CodeDocument) = Unit
        override val projectFind: ProjectFindState = ProjectFindState({ dir.filePath }, { emptyMap() }, { null })
    })

    @AfterEach
    fun cleanUp() {
        documents.close()
        dir.toFile().deleteRecursively()
    }

    @Test
    fun shiftF6RenamesHereAsTypedAndEnterInTheOtherFilesAsOneStep() {
        Files.writeString(dir.resolve("A.kt"), "class Point(val x: Int)\n\nfun make() = Point(1)\n")
        Files.writeString(dir.resolve("B.kt"), "fun show(p: Point) = p.x\n")
        val document = assertNotNull(documents.openFile(dir.resolve("A.kt").filePath))
        val editor = document.editor
        CodeScene(editor, width = 900, height = 400) { CodeDocumentPanel(documents, document) }.use { scene ->
            ditto.ide.code.onUi { editor.selectOne(Place(0, 8)) }
            scene.key(java.awt.event.KeyEvent.VK_F6, java.awt.event.InputEvent.SHIFT_DOWN_MASK)
            scene.renderAsWorkComes("both uses here selected") { editor.selections.size == 2 }
            scene.type("Spot")
            // Typed at every use here at once, the other file not yet.
            assertEquals("class Spot(val x: Int)", editor.buffer.line(0))
            assertEquals("fun make() = Spot(1)", editor.buffer.line(2))
            assertEquals("fun show(p: Point) = p.x\n", Files.readString(dir.resolve("B.kt")))
            scene.key(java.awt.event.KeyEvent.VK_ENTER)
            scene.renderAsWorkComes("the other file renamed") { Files.readString(dir.resolve("B.kt")).contains("Spot") }
        }
        assertEquals("fun show(p: Spot) = p.x\n", Files.readString(dir.resolve("B.kt")))
        // One step here and on disk: undone from here, both are as they were.
        ditto.ide.code.onUi { editor.undo.undo() }
        assertEquals("class Point(val x: Int)", editor.buffer.line(0))
        assertEquals("fun make() = Point(1)", editor.buffer.line(2))
        assertTrue(Files.readString(dir.resolve("B.kt")).contains("Point"))
    }
}
