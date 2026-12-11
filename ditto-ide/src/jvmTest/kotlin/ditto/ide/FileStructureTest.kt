package ditto.ide

import ditto.ide.code.CodeScene
import ditto.ide.code.Place
import ditto.ide.code.kotlin.KotlinStructure
import ditto.ide.markdown.MarkdownOutline
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import toolkit.files.FilePath
import toolkit.files.filePath
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** File Structure, as IntelliJ's popup: the file's declarations as a tree, filtered as typed, Enter going to one. */
class FileStructureTest {
    private val directory: Path = Files.createTempDirectory("ditto-structure")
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

    private val shapes = "package game\n\nclass Square(val side: Double) {\n    fun area(): Double {\n        fun inner() = 1\n        return side * side\n    }\n\n" +
        "    companion object {\n        const val UNIT = 1.0\n    }\n}\n\nfun List<Square>.total(scale: Double, vararg extra: Int): Double = 0.0\n\nval origin: Int = 0\ntypealias Squares = List<Square>\n"

    private fun lines(nodes: List<StructureNode>, depth: Int = 0): List<String> =
        nodes.flatMap { listOf("  ".repeat(depth) + "${it.mark} ${it.name}${it.detail.orEmpty()} @${it.at.line}:${it.at.column}") + lines(it.children, depth + 1) }

    @Test
    fun aKotlinFileIsATreeOfItsDeclarationsWithTheirTypes() {
        assertEquals(
            listOf(
                "C Square @2:6", "  p side: Double @2:17", "  f area(): Double @3:8", "  O Companion @8:14", "    p UNIT @9:18",
                "f List<Square>.total(Double, Int): Double @13:17", "p origin: Int @15:4", "T Squares = List<Square> @16:10",
            ),
            lines(KotlinStructure.of("Shapes.kt", shapes)),
        )
    }

    @Test
    fun markdownHeadingsNestByLevelAndNoneInAFence() {
        val text = "# Title\n\nIntro\n\n## First\n\n```\n# not a heading\n```\n\n### Deeper ###\n\nSecond\n------\n\n- item\n---\n"
        assertEquals(listOf("1 Title @0:2", "  2 First @4:3", "    3 Deeper @10:4", "  2 Second @12:0"), lines(MarkdownOutline.of(text)))
        // A heading runs to the line before the next of its level or higher.
        val title = MarkdownOutline.of(text).single()
        assertEquals(Place(4, 0), title.children[0].start)
        assertEquals(11, title.children[0].end.line)
    }

    @Test
    fun theDeclarationAtTheCaretIsChosenTypingFiltersAndEnterGoesThere() {
        Files.writeString(directory.resolve("Shapes.kt"), shapes)
        val document = assertNotNull(documents.openFile(directory.resolve("Shapes.kt").filePath))
        val structure = documents.structure
        CodeScene(document.editor, width = 900, height = 500) { CodeDocumentPanel(documents, document) }.use { scene ->
            ditto.ide.code.onUi {
                document.editor.selectOne(Place(5, 10))
                assertNotNull(document.commands.fileStructure)()
            }
            scene.renderUntil("the tree, area chosen") { structure.rows.isNotEmpty() && structure.rows[structure.chosen].node.name == "area" }
            assertEquals(listOf("Square", "side", "area", "Companion", "UNIT", "List<Square>.total", "origin", "Squares"), structure.rows.map { it.node.name })
            scene.save(scene.render(), Path.of("build/file-structure/kotlin.png"))
            repeat(3) { scene.render().close() }
            for (c in "tot") {
                scene.type(c.toString())
                scene.render().close()
            }
            scene.renderUntil("filtered to total") { structure.rows.map { it.node.name } == listOf("List<Square>.total") }
            scene.save(scene.render(), Path.of("build/file-structure/kotlin-filtered.png"))
            scene.key(java.awt.event.KeyEvent.VK_ENTER)
            scene.renderUntil("closed") { !structure.visible }
            assertEquals(Place(13, 17), document.editor.primary.caret)
        }
    }

    @Test
    fun aMarkdownFileShowsItsHeadingsAndEscapeCloses() {
        Files.writeString(directory.resolve("README.md"), "# Title\n\n## Install\n\nText\n\n## Use\n")
        val document = assertNotNull(documents.openFile(directory.resolve("README.md").filePath))
        val structure = documents.structure
        CodeScene(document.editor, width = 900, height = 500) { CodeDocumentPanel(documents, document) }.use { scene ->
            ditto.ide.code.onUi { assertNotNull(document.commands.fileStructure)() }
            scene.renderUntil("the headings") { structure.rows.size == 3 }
            assertEquals(listOf("Title" to 0, "Install" to 1, "Use" to 1), structure.rows.map { it.node.name to it.depth })
            scene.key(java.awt.event.KeyEvent.VK_ESCAPE)
            scene.renderUntil("closed") { !structure.visible }
        }
    }
}
