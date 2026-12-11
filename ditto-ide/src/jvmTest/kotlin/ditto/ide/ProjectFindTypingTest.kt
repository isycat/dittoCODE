package ditto.ide

import ditto.ide.code.CodeScene
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import toolkit.files.FilePath
import toolkit.files.filePath
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** Find in Files' field as it is typed in: each letter after the one before, the query selected only as it opens. */
class ProjectFindTypingTest {
    private val directory: Path = Files.createTempDirectory("ditto-find-typing")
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
    })

    @AfterEach
    fun cleanUp() {
        documents.close()
        directory.toFile().deleteRecursively()
    }

    @Test
    fun lettersTypedOneAfterAnotherAddUp() {
        Files.writeString(directory.resolve("Main.kt"), "fun main() {\n    println(\"needle\")\n}\n")
        val document = assertNotNull(documents.openFile(directory.resolve("Main.kt").filePath))
        val find = documents.projectFind
        CodeScene(document.editor, width = 900, height = 700) { CodeDocumentPanel(documents, document) }.use { scene ->
            ditto.ide.code.onUi { assertNotNull(document.commands.findInFiles)() }
            scene.renderUntil("opened") { find.visible }
            repeat(3) { scene.render().close() }
            // A frame drawn after each key, as a person types.
            for (c in "needle") {
                scene.type(c.toString())
                repeat(3) { scene.render().close() }
            }
            assertEquals("needle", find.query.text)
            scene.renderUntil("found") { find.result.hits.size == 1 }
        }
    }
}
