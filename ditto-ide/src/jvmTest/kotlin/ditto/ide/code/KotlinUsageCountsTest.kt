package ditto.ide.code

import kotlinx.coroutines.runBlocking
import ditto.ide.code.kotlin.KotlinColouring
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

/**
 * The usages counted above each declaration, as IntelliJ's code vision counts them: across the module's files, a
 * class's through its constructor calls, a member's own (not its overrides'), none for what is local; each the number
 * Find Usages of that declaration alone lists.
 */
class KotlinUsageCountsTest {
    private val shapes = """
        package game

        /** A shape. */
        abstract class Shape {
            abstract fun area(): Double
        }

        @Suppress("unused")
        class Square(val side: Double) : Shape() {
            override fun area(): Double = side * side
            fun twice(): Double {
                fun inner() = 2.0
                val local = area()
                return local * inner()
            }
        }

        val unit = Square(1.0)

        object Registry {
            val all = listOf(unit)
        }
    """.trimIndent() + "\n"

    private val use = """
        package game

        fun total(shapes: List<Shape>): Double = shapes.sumOf { it.area() }

        fun squares(): Double = Square(2.0).area() + Square(3.0).twice() + unit.area() + Registry.all.size
    """.trimIndent() + "\n"

    /**
     * The counts of [file], asked again while a count gives way to a colouring ([KotlinColouring.usageCounts] gives null):
     * another test's editor, colouring beside this one, stops a count as any editor's colouring does, and code vision
     * counts again once that colouring has run.
     */
    private fun counted(file: Path, text: String, sources: Path): List<ditto.ide.code.kotlin.KotlinUsages.Counted> = runBlocking {
        var counted: List<ditto.ide.code.kotlin.KotlinUsages.Counted>? = null
        while (counted == null) counted = KotlinColouring.usageCounts(file, text, sources, emptyMap())
        counted
    }

    /** Each counted declaration of Shapes.kt, as "name@line: count". */
    private fun counts(sources: Path): List<String> =
        counted(sources.resolve("Shapes.kt"), shapes, sources).map { declaration ->
            val name = Regex("""\w+""").find(shapes, declaration.name)!!.value
            "$name@${shapes.substring(0, declaration.start).count { it == '\n' }}:${shapes.substring(declaration.start).substringBefore(' ').substringBefore('\n')}: ${declaration.count}"
        }

    private fun <T> module(block: (Path) -> T): T {
        val sources = Files.createTempDirectory("ditto-counts")
        try {
            sources.resolve("Shapes.kt").toFile().writeText(shapes)
            sources.resolve("Use.kt").toFile().writeText(use)
            return block(sources)
        } finally {
            sources.toFile().deleteRecursively()
        }
    }

    @Test
    fun eachDeclarationsUsagesAcrossTheModule() = module { sources ->
        assertEquals(
            listOf(
                // Its documentation above it, the row stands where its keywords begin.
                "Shape@3:abstract: 2",
                // Called through Shape in Use.kt.
                "area@4:abstract: 1",
                // Where its annotation begins; its constructor calls count.
                "Square@7:@Suppress(\"unused\"): 3",
                // Its own calls: Square(2.0).area(), unit.area(), area() in twice.
                "area@9:override: 3",
                "twice@10:fun: 1",
                "unit@17:val: 2",
                "Registry@19:object: 1",
                "all@20:val: 1",
            ),
            counts(sources),
        )
    }

    @Test
    fun aCountIsWhatFindUsagesOfTheDeclarationAloneLists() = module { sources ->
        val file = sources.resolve("Shapes.kt")
        val counted = counted(file, shapes, sources)
        for (declaration in counted) {
            val uses = runBlocking { KotlinColouring.uses(file, shapes, declaration.name, sources, emptyMap(), exact = true, conventions = true) }!!
            val listed = uses.byFile.entries.sumOf { (path, ranges) -> ranges.count { it.first !in uses.declared[path].orEmpty() } }
            assertEquals(declaration.count, listed, "${uses.name} at ${declaration.name}")
        }
    }

    private val vec = """
        package game

        class Vec(val x: Int) {
            operator fun plus(other: Vec): Vec = Vec(x + other.x)
            operator fun unaryMinus(): Vec = Vec(-x)
            operator fun get(i: Int): Int = x + i
            operator fun set(i: Int, value: Int) {}
            operator fun invoke(): Int = x
            operator fun contains(i: Int): Boolean = i == x
            operator fun compareTo(other: Vec): Int = x - other.x
            operator fun component1(): Int = x
            operator fun iterator(): Steps = Steps(x)
            operator fun getValue(owner: Any?, property: kotlin.reflect.KProperty<*>): Int = x
            infix fun dot(other: Vec): Int = x * other.x
        }

        class Steps(var left: Int) {
            operator fun hasNext(): Boolean = left > 0
            operator fun next(): Int = left--
        }
    """.trimIndent() + "\n"

    private val vecUse = """
        package game

        fun all(a: Vec, b: Vec): Int {
            val c = a + b + a.plus(b)
            val d = -c
            d[0] = d[1]
            val (first) = a
            var sum = a() + first
            if (2 in a && a < b) sum++
            for (step in a) sum += step
            val held by a
            return sum + held + (a dot b)
        }
    """.trimIndent() + "\n"

    @Test
    fun operatorsCountWhereTheirConventionsUseThem() {
        val sources = Files.createTempDirectory("ditto-counts")
        try {
            sources.resolve("Vec.kt").toFile().writeText(vec)
            sources.resolve("All.kt").toFile().writeText(vecUse)
            val file = sources.resolve("Vec.kt")
            val counted = counted(file, vec, sources)
            val byName = counted.associate { Regex("""\w+""").find(vec, it.name)!!.value to it.count }
            // Vec by its type and its constructor calls; a + b twice and a.plus(b) once; each other operator once, by its sign, brackets, call, `in`, `<`,
            // destructuring, loop or `by`; the loop's iterator's own operators too, and an infix call by its name.
            assertEquals(
                mapOf(
                    "Vec" to 9, "plus" to 3, "unaryMinus" to 1, "get" to 1, "set" to 1, "invoke" to 1, "contains" to 1,
                    "compareTo" to 1, "component1" to 1, "iterator" to 1, "getValue" to 1, "dot" to 1, "Steps" to 2,
                    "hasNext" to 1, "next" to 1,
                ),
                byName,
            )
            // Each as Find Usages lists it.
            for (declaration in counted) {
                val uses = runBlocking { KotlinColouring.uses(file, vec, declaration.name, sources, emptyMap(), exact = true, conventions = true) }!!
                val listed = uses.byFile.entries.sumOf { (path, ranges) -> ranges.count { it.first !in uses.declared[path].orEmpty() } }
                assertEquals(declaration.count, listed, "${uses.name} at ${declaration.name}")
            }
        } finally {
            sources.toFile().deleteRecursively()
        }
    }

    @Test
    fun aFileWithNothingToCountGivesNoCounts() = module { sources ->
        val text = "package game\n\nfun main() {\n    val x = 1\n}\n"
        val counted = counted(sources.resolve("Main.kt"), text, sources)
        assertEquals(listOf("main" to 0), counted.map { Regex("""\w+""").find(text, it.name)!!.value to it.count })
    }
}
