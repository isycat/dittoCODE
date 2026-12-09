package ditto.ide

import ditto.ide.code.Place
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.writeText
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** A document is unsaved exactly while its text differs from its file's, however it got there, and finding so costs no pass over a huge text. */
class DirtyTest {
    private val directory = Files.createTempDirectory("ditto-dirty")
    private val documents = CodeDocuments(object : CodeHost {
        override val root: Path get() = directory
        override val sourceDirectory: Path? get() = null
        override val log: CodeLog = object : CodeLog {
            override fun info(message: String) = Unit
            override fun warning(message: String) = Unit
            override fun error(message: String, failure: Throwable?) = Unit
        }
        override fun show(document: CodeDocument) = Unit
        override val projectFind: ProjectFindState = ProjectFindState({ directory }, { emptyMap() }, { null })
    })

    @AfterEach
    fun cleanUp() {
        documents.close()
        directory.toFile().deleteRecursively()
    }

    private fun open(text: String): CodeDocument {
        val file = directory.resolve("data.json").also { it.writeText(text) }
        return assertNotNull(documents.openFile(file))
    }

    @Test
    fun typingAndTakingItBackLeavesItSaved() {
        val document = open((1..200).joinToString("\n") { "\"line\": $it," })
        val editor = document.editor
        assertFalse(document.dirty)
        editor.buffer.replace(Place(100, 3), Place(100, 3), "x")
        assertTrue(document.dirty)
        editor.buffer.replace(Place(100, 3), Place(100, 4), "")
        assertFalse(document.dirty, "the same text again is saved")
        // A change of the same length, the lines around it moved: still unsaved, then saved once put back.
        editor.buffer.replace(Place(10, 0), Place(10, 1), "Q")
        editor.buffer.replace(Place(150, 0), Place(150, 0), "a\nb")
        editor.buffer.replace(Place(150, 0), Place(151, 1), "")
        assertTrue(document.dirty)
        editor.buffer.replace(Place(10, 0), Place(10, 1), "\"")
        assertFalse(document.dirty)
    }

    @Test
    fun changesOfTheSameLengthFarApartAreSeen() {
        val document = open((1..200).joinToString("\n") { "item $it" })
        val buffer = document.editor.buffer
        buffer.replace(Place(5, 0), Place(5, 1), "J")
        assertTrue(document.dirty)
        buffer.replace(Place(5, 0), Place(5, 1), "i")
        assertFalse(document.dirty)
        // Lines taken out above a change, put back below it: same length, different text.
        buffer.replace(Place(20, 0), Place(21, 0), "")
        buffer.replace(Place(180, 0), Place(180, 0), "item 21\n")
        assertEquals(document.saved.length, buffer.length)
        assertTrue(document.dirty)
    }

    @Test
    fun aNewSavedTextIsComparedWhole() {
        val document = open("one\ntwo")
        document.editor.buffer.replace(Place(1, 0), Place(1, 3), "TWO")
        assertTrue(document.dirty)
        document.saved = "one\nTWO"
        assertFalse(document.dirty)
        document.saved = "ONE\nTWO"
        assertTrue(document.dirty)
    }
}
