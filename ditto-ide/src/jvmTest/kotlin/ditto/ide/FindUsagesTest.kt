package ditto.ide

import kotlinx.coroutines.runBlocking
import ditto.ide.code.CodeEditor
import ditto.ide.code.Language
import ditto.ide.code.Place
import ditto.ide.code.Selection
import ditto.ide.code.kotlin.KotlinColouring
import java.nio.file.Files
import java.nio.file.Path
import toolkit.files.FilePath
import toolkit.files.filePath
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Find Usages lists a name's uses across the module's files, each with its line, its declaration left out, and opens one. */
class FindUsagesTest {
    private val sources: Path = Files.createTempDirectory("ditto-usages")
    private val bag = "package game\n\nclass Bag(val items: List<String>) {\n    fun count(): Int = items.size\n    fun copy(): Bag = Bag(items)\n}\n"
    private val use = "package game\n\nfun use(bag: Bag): Int {\n    val total = bag.items.size\n    return total\n}\n"

    init {
        sources.resolve("Bag.kt").toFile().writeText(bag)
        sources.resolve("Use.kt").toFile().writeText(use)
    }

    @AfterEach
    fun cleanUp() {
        sources.toFile().deleteRecursively()
    }

    private fun usesOf(at: String): Usages = runBlocking {
        assertNotNull(ditto.ide.code.kotlin.JvmKotlinAnalyses().uses(sources.resolve("Use.kt").toString(), use, use.indexOf(at), sources.toString(), emptyList(), exact = false, conventions = false)).listed()
    }

    @Test
    fun aPropertysUsesAcrossTwoFilesAreListedWithTheirLinesAndNotItsDeclaration() {
        val uses = usesOf("items")
        val state = FindUsagesState({ sources.filePath }, { null })
        assertTrue(state.show(uses))
        assertEquals("items", state.name)
        assertEquals(
            listOf("Bag.kt 4: fun count(): Int = items.size", "Bag.kt 5: fun copy(): Bag = Bag(items)", "Use.kt 4: val total = bag.items.size"),
            state.hits.map { "${it.file.name} ${it.line + 1}: ${it.lineText.trim()}" },
            "the declaration in Bag's constructor is not a usage",
        )
        for (hit in state.hits) assertEquals("items", hit.lineText.substring(hit.column, hit.column + hit.end - hit.start))
        // Unsaved text is what the uses are listed from.
        val edited = "package game\n\n\nclass Bag(val items: List<String>) {\n    fun count(): Int = items.size\n    fun copy(): Bag = Bag(items)\n}\n"
        val shifted = FindUsagesState.hits(Usages("items", mapOf(sources.resolve("Bag.kt").filePath to listOf(edited.indexOf("items.size").let { it until it + 5 })))) { edited }
        assertEquals(4, shifted.single().line)
    }

    @Test
    fun aFileWithWindowsLineBreaksListsItsUsesOnTheirLines() {
        sources.resolve("Bag.kt").toFile().writeText(bag.replace("\n", "\r\n"))
        val state = FindUsagesState({ sources.filePath }, { null })
        assertTrue(state.show(usesOf("items")))
        assertEquals(
            listOf("Bag.kt 4:    fun count(): Int = items.size", "Bag.kt 5:    fun copy(): Bag = Bag(items)", "Use.kt 4:    val total = bag.items.size"),
            state.hits.map { "${it.file.name} ${it.line + 1}:${it.lineText}" },
        )
        for (hit in state.hits) assertEquals("items", hit.lineText.substring(hit.column, hit.column + hit.end - hit.start))
    }

    @Test
    fun aNameWithOnlyItsDeclarationShowsNothing() {
        val lonely = "package game\n\nfun lonely(): Int = 1\n"
        sources.resolve("Lonely.kt").toFile().writeText(lonely)
        val uses = runBlocking { assertNotNull(ditto.ide.code.kotlin.JvmKotlinAnalyses().uses(sources.resolve("Lonely.kt").toString(), lonely, lonely.indexOf("lonely"), sources.toString(), emptyList(), exact = false, conventions = false)).listed() }
        val state = FindUsagesState({ sources.filePath }, { null })
        assertFalse(state.show(uses))
        assertFalse(state.visible)
    }

    @Test
    fun goingToAUseOpensItsFileWithTheNameSelected() {
        val opened = CodeEditor(bag, Language.forFile("Bag.kt"))
        var asked: FilePath? = null
        val state = FindUsagesState({ sources.filePath }, { file -> asked = file; opened })
        state.show(usesOf("items"))
        state.go(state.hits[1])
        assertEquals("Bag.kt", asked?.name)
        assertFalse(state.visible, "it closes as it goes")
        val line = bag.lines()[4]
        assertEquals(Selection(Place(4, line.indexOf("items")), Place(4, line.indexOf("items") + 5)), opened.primary.copy(goal = -1))
    }
}
