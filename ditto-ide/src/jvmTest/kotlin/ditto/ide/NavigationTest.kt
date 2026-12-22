package ditto.ide

import toolkit.files.FilePath
import toolkit.files.filePath
import ditto.ide.code.CodeActions
import ditto.ide.code.Place
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.writeText
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Back and forward through where jumps left the caret, as IntelliJ IDEA keeps them. */
class NavigationTest {
    private val directory = Files.createTempDirectory("ditto-navigation")
    private var front: CodeDocument? = null
    private val documents = CodeDocuments(object : CodeHost {
        override val root: FilePath get() = directory.filePath
        override val sourceDirectory: FilePath? get() = null
        override val log: CodeLog = object : CodeLog {
            override fun info(message: String) = Unit
            override fun warning(message: String) = Unit
            override fun error(message: String, failure: Throwable?) = Unit
        }
        override fun show(document: CodeDocument) {
            front = document
        }
        override val projectFind: ProjectFindState = ProjectFindState({ directory.filePath }, { emptyMap() }, { null })
    })

    @AfterEach
    fun cleanUp() {
        documents.close()
        directory.toFile().deleteRecursively()
    }

    private fun file(name: String): Path = directory.resolve(name).also { it.writeText((1..60).joinToString("\n") { "line $it" }) }

    private fun caretOf(document: CodeDocument) = document.editor.primary.caret

    @Test
    fun aJumpKeepsWhereItStartedAndBackAndForwardGoThere() {
        val a = assertNotNull(documents.openFile(file("A.kt").filePath))
        a.editor.selectOne(Place(2, 0))
        // Another file to the front: where the caret stood in the first is kept.
        val b = assertNotNull(documents.openFile(file("B.kt").filePath))
        b.editor.selectOne(Place(30, 0))
        // A jump within it, as going to a declaration: where it started is kept.
        documents.navigation.jump { b.editor.selectOne(Place(5, 0)) }
        documents.navigation.back()
        assertSame(b, front)
        assertEquals(Place(30, 0), caretOf(b))
        documents.navigation.back()
        assertSame(a, front)
        assertEquals(Place(2, 0), caretOf(a))
        assertFalse(documents.navigation.back())
        // Forward again, through the same places.
        documents.navigation.forward()
        assertSame(b, front)
        assertEquals(Place(30, 0), caretOf(b))
        documents.navigation.forward()
        assertEquals(Place(5, 0), caretOf(b))
        assertFalse(documents.navigation.forward())
    }

    @Test
    fun placesNearEachOtherAreOneAndANewJumpForgetsWhatLayAhead() {
        val a = assertNotNull(documents.openFile(file("A.kt").filePath))
        a.editor.selectOne(Place(10, 0))
        documents.navigation.jump { a.editor.selectOne(Place(40, 0)) }
        // Back to line 12, three lines from the place kept: one place with it, as IntelliJ's TextEditorState merges them.
        a.editor.selectOne(Place(12, 0))
        documents.navigation.jump { a.editor.selectOne(Place(50, 0)) }
        documents.navigation.back()
        assertEquals(Place(12, 0), caretOf(a))
        assertFalse(documents.navigation.back(), "line 10 gave way to line 12")
        // A jump that moves nowhere keeps nothing, what lay ahead still there; one that moves forgets it.
        documents.navigation.jump { }
        assertTrue(documents.navigation.forward())
        assertEquals(Place(50, 0), caretOf(a))
        assertTrue(documents.navigation.back())
        documents.navigation.jump { a.editor.selectOne(Place(30, 0)) }
        assertFalse(documents.navigation.forward())
        assertTrue(documents.navigation.back())
    }

    @Test
    fun placesInAClosedFileArePassedOverAndNeverOpenIt() {
        val a = assertNotNull(documents.openFile(file("A.kt").filePath))
        a.editor.selectOne(Place(2, 0))
        val b = assertNotNull(documents.openFile(file("B.kt").filePath))
        b.editor.selectOne(Place(5, 0))
        documents.navigation.jump { b.editor.selectOne(Place(40, 0)) }
        val c = assertNotNull(documents.openFile(file("C.kt").filePath))
        b.close()
        // Past both places in the closed B, to where A was left; forward past them again, to C.
        assertTrue(documents.navigation.back())
        assertSame(a, front)
        assertEquals(Place(2, 0), caretOf(a))
        assertFalse(documents.navigation.back())
        assertTrue(documents.navigation.forward())
        assertSame(c, front)
        assertFalse(documents.navigation.forward())
        assertEquals(listOf(a, c), documents.documents.toList(), "nothing opened")
    }

    @Test
    fun aFileEditedInTwoPlacesAndClosedStaysClosed() {
        val a = assertNotNull(documents.openFile(file("A.kt").filePath))
        a.editor.selectOne(Place(2, 0))
        CodeActions.type(a.editor, "x")
        documents.navigation.jump { a.editor.selectOne(Place(40, 0)) }
        CodeActions.type(a.editor, "y")
        a.close()
        front = null
        assertFalse(documents.navigation.back())
        assertFalse(documents.navigation.forward())
        assertEquals(null, front)
        assertTrue(documents.documents.isEmpty())
    }
}
