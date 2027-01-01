package ditto.ide.code.kotlin

import ditto.ide.Inspection
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** What Inspect and the pointer at rest say of Kotlin: types written and inferred, of own and library code. */
class KotlinInspectionTest {
    private val sources: Path = Files.createTempDirectory("ditto-inspection")
    private val document = 7_301L

    @AfterEach
    fun cleanUp() {
        runBlocking { KotlinColouring.forget(document) }
        sources.toFile().deleteRecursively()
    }

    /** At `|` in [text], or of what stands between two of them. */
    private fun at(text: String, asked: Boolean = true): Inspection? = runBlocking {
        val file = sources.resolve("Use.kt")
        val plain = text.replace("|", "")
        Files.writeString(file, plain)
        val start = text.indexOf('|')
        val end = text.lastIndexOf('|').let { if (it == start) start else it - 1 }
        if (!asked) KotlinColouring.colour(document, file, plain, sources, emptyMap())
        KotlinColouring.inspect(document, file, plain, start, end, asked, sources, emptyMap())
    }

    private fun typeAt(line: String): String? = at("package game\n\n$line\n")?.type

    @Test
    fun aDeclarationSaysItsTypeWrittenOrInferred() {
        assertEquals(Inspection("List<Int>", "val numbers", "game · Use.kt", "The numbers."), at("package game\n\n/** The numbers. */\nval |numbers = listOf(1, 2)\n"))
        assertEquals("Long", typeAt("val wide|: Long = 1"))
        assertEquals("Map<String, Int?>", typeAt("fun |lengths(of: List<String>) = of.associateWith { it.length as Int? }"))
        assertEquals("Int", typeAt("fun f() { for (|i in 0..3) println(i) }"))
        assertEquals("String", typeAt("fun f() { val (|a, b) = \"x\" to 1 }"))
        assertEquals("(Int) -> String", typeAt("fun f(|make: (Int) -> String) = make(1)"))
        assertEquals("Int", typeAt("|fun two() = 2"), "on its keyword")
    }

    @Test
    fun aLambdasParametersSayTheirTypes() {
        assertEquals(Inspection("Pair<Int, String>"), at("package game\n\nval x = listOf(1 to \"a\").map { |it.first }\n"))
        assertEquals("Int", typeAt("val x = listOf(1).map { |n -> n * 2 }"))
        assertEquals("Int", typeAt("val x = listOf(1).map { n -> |n * 2 }"))
        assertEquals("StringBuilder", typeAt("val x = buildString { |this.append(1) }")?.substringAfterLast('.'))
    }

    @Test
    fun aUseSaysItsTypeThere() {
        assertEquals("String", typeAt("fun f(a: Any) = if (a is String) |a else null"), "smart-cast")
        assertEquals("Int?", typeAt("fun f(a: String?) = a?.|length"))
        assertEquals("List<String>", typeAt("val x = listOf(1).|map { it.toString() }"), "its type arguments put in")
        assertEquals("Int", typeAt("class Box<T>(val held: T)\nval x = Box(1).|held"))
        assertEquals("Box<Int>", typeAt("class Box<T>(val held: T)\nval x = |Box(1)"))
        assertEquals("(Int) -> String", typeAt("fun f(make: (Int) -> String) = |make(1)"))
    }

    @Test
    fun anExpressionSaysItsTypeWhereItIsAskedFor() {
        assertEquals("Double", typeAt("val x = 1 |+ 2.0"))
        assertEquals("Double", typeAt("val x = |1 + 2.0|"))
        assertEquals("Int", typeAt("val x = |1| + 2.0"))
        assertEquals("String", typeAt("val x = \"some| text\""))
        assertEquals("Pair<Int, String>", typeAt("val x = |(1 to \"a\")"))
        assertEquals("Int", typeAt("val x = |when (1) { 1 -> 2; else -> 3 }"))
        assertNull(at("package game\n\nval x = \"some| text\"\n", asked = false), "not by resting on it")
        assertEquals("Int", at("package game\n\nval |x = 1\n", asked = false)?.type)
    }

    @Test
    fun aLibrarysDeclarationIsSaidWhole() {
        val said = assertNotNull(at("package game\n\nval x = |listOf(1)\n"))
        assertEquals("List<Int>", said.type)
        assertEquals(true, said.declaration?.contains("listOf"), said.toString())
        assertEquals(true, said.place?.startsWith("kotlin.collections"), said.toString())
        assertEquals(true, at("package game\n\nval x: |List<Int> = TODO()\n")?.declaration?.contains("interface List"))
    }

    @Test
    fun aTypesNameSaysItsDeclarationAlone() {
        assertEquals(Inspection(null, "class Box<T>(val held: T)", "game · Use.kt"), at("package game\n\nclass Box<T>(val held: T)\nval x: |Box<Int>? = null\n"))
        assertEquals("class |Box<T>(val held: T)".replace("|", ""), at("package game\n\nclass |Box<T>(val held: T)\n")?.declaration)
    }

    @Test
    fun nothingIsSaidOfWhatHasNoTypeOrIsUnresolved() {
        assertNull(at("package game\n\nfun f() {\n    |\n}\n"))
        assertNull(at("package game\n\n// a |comment\nval x = 1\n"))
        assertNull(at("package game\n\nval x = |nowhere\n")?.type)
    }
}
