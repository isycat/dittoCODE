package ditto.ide

import ditto.ide.code.kotlin.KotlinColouring
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import toolkit.files.filePath
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Go to Implementation in Kotlin, as IntelliJ's: an interface's classes and a member's overrides across the module's files. */
class GoToImplementationTest {
    private val sources: Path = Files.createTempDirectory("ditto-implementations")
    private val shape = "package game\n\ninterface Shape {\n    fun area(): Double\n}\n\nabstract class Rounded : Shape\n"
    private val shapes = "package game\n\nclass Square(val side: Double) : Shape {\n    override fun area(): Double = side * side\n}\n\n" +
        "class Circle(val r: Double) : Rounded() {\n    override fun area(): Double = 3.14 * r * r\n}\n\nclass Alone\n"

    init {
        sources.resolve("Shape.kt").toFile().writeText(shape)
        sources.resolve("Shapes.kt").toFile().writeText(shapes)
    }

    @AfterEach
    fun cleanUp() {
        sources.toFile().deleteRecursively()
    }

    private fun listed(at: String, past: Int = 0): List<String>? = runBlocking {
        ditto.ide.code.kotlin.JvmKotlinAnalyses().implementations(sources.resolve("Shape.kt").toString(), shape, shape.indexOf(at) + past, sources.toString(), emptyList())?.listed()?.let { found ->
            val state = FindUsagesState({ sources.filePath }, { null })
            assertTrue(state.showImplementations(found))
            assertTrue(state.implementations)
            state.hits.map { "${it.file.name} ${it.line + 1}: ${it.lineText.trim()}" }
        }
    }

    @Test
    fun anInterfaceListsTheClassesThatImplementItHoweverFarDown() {
        assertEquals(
            listOf("Shape.kt 7: abstract class Rounded : Shape", "Shapes.kt 3: class Square(val side: Double) : Shape {", "Shapes.kt 7: class Circle(val r: Double) : Rounded() {"),
            listed("Shape {"),
        )
    }

    @Test
    fun anAbstractMemberListsItsOverrides() {
        assertEquals(
            listOf("Shapes.kt 4: override fun area(): Double = side * side", "Shapes.kt 8: override fun area(): Double = 3.14 * r * r"),
            listed("area"),
        )
        assertEquals(listed("area"), listed("area", past = "area".length), "the caret just after the name is on it")
    }

    @Test
    fun oneImplementationOpensAtOnceAndNoneListsNothing() {
        val opened = ArrayList<String>()
        val state = FindUsagesState({ sources.filePath }, { opened += it.name; null })
        val one = runBlocking { ditto.ide.code.kotlin.JvmKotlinAnalyses().implementations(sources.resolve("Shapes.kt").toString(), shapes, shapes.indexOf("Rounded()"), sources.toString(), emptyList()) }
        assertTrue(state.showImplementations(one!!.listed()))
        assertFalse(state.visible, "one alone is opened, not listed")
        assertEquals(listOf("Shapes.kt"), opened)
        assertNull(runBlocking { ditto.ide.code.kotlin.JvmKotlinAnalyses().implementations(sources.resolve("Shapes.kt").toString(), shapes, shapes.indexOf("Alone"), sources.toString(), emptyList()) })
    }
}
