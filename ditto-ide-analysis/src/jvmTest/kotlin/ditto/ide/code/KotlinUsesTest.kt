package ditto.ide.code

import kotlinx.coroutines.runBlocking
import ditto.ide.code.kotlin.KotlinColouring
import java.nio.file.Files
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** A declaration's uses across the game's sources, which rename changes together. */
class KotlinUsesTest {
    private val bag = """
        package game

        class Bag(val items: List<String>) {
            fun count(): Int = items.size
            fun copy(): Bag = Bag(items)
        }
    """.trimIndent() + "\n"

    private val use = """
        package game

        fun use(bag: Bag): Int {
            val total = bag.items.size + bag.count()
            return total + total
        }
    """.trimIndent() + "\n"

    /** Where each use of the name at [at] (a text of Use.kt) lies, as "File.kt:text@offset". */
    private fun uses(at: String, bag: String = this.bag, use: String = this.use, past: Int = 0): List<String>? = runBlocking {
        val sources = Files.createTempDirectory("ditto-uses")
        try {
            sources.resolve("Bag.kt").toFile().writeText(bag)
            val file = sources.resolve("Use.kt")
            file.toFile().writeText(use)
            val found = KotlinColouring.uses(file, use, use.indexOf(at) + past, sources, emptyMap()) ?: return@runBlocking null
            found.byFile.entries.sortedBy { it.key.fileName.toString() }.flatMap { (path, ranges) ->
                val text = if (path.fileName.toString() == "Bag.kt") bag else use
                ranges.map { "${path.fileName}:${text.substring(it.first, it.last + 1)}@${it.first}" }
            }
        } finally {
            sources.toFile().deleteRecursively()
        }
    }

    @Test
    fun aConstructorPropertysUsesAcrossFiles() {
        assertEquals(
            listOf("Bag.kt:items@${bag.indexOf("items")}", "Bag.kt:items@${bag.indexOf("items.size")}", "Bag.kt:items@${bag.indexOf("items)\n")}", "Use.kt:items@${use.indexOf("items")}"),
            uses("items"),
        )
    }

    @Test
    fun aClassUsesIncludeItsConstructorCalls() {
        val inBag = Regex("""\bBag\b""").findAll(bag).map { "Bag.kt:Bag@${it.range.first}" }.toList()
        assertEquals(inBag + "Use.kt:Bag@${use.indexOf("Bag")}", uses("Bag)"))
    }

    @Test
    fun aLocalsUsesInItsFile() {
        val total = Regex("""\btotal\b""").findAll(use).map { "Use.kt:total@${it.range.first}" }.toList()
        assertEquals(3, total.size)
        assertEquals(total, uses("total"))
        assertEquals(total, uses("total +", past = "total".length), "the caret just after the name is on it")
        assertNull(uses("total +", past = "total ".length), "on the sign it is on no name of the module's")
        assertNull(uses("size"), "a library's declaration is not the module's to rename")
    }

    @Test
    fun aMembersUsesIncludeItsOverridesAndWhatItOverrides() {
        val shapes = """
            package game

            abstract class Shape {
                abstract fun area(): Double
            }

            open class Square(val side: Double) : Shape() {
                override fun area(): Double = side * side
            }

            class Tile : Square(1.0) {
                override fun area(): Double = super.area() / 2
            }
        """.trimIndent() + "\n"
        val sum = """
            package game

            fun sum(shapes: List<Shape>, square: Square): Double = shapes.sumOf { it.area() } + square.area()
        """.trimIndent() + "\n"
        val inShapes = Regex("""\barea\b""").findAll(shapes).map { "Bag.kt:area@${it.range.first}" }.toList()
        val inSum = Regex("""\barea\b""").findAll(sum).map { "Use.kt:area@${it.range.first}" }.toList()
        assertEquals(4, inShapes.size)
        // From a call of the base's, and from a call of an override's.
        assertEquals(inShapes + inSum, uses("area() }", shapes, sum))
        assertEquals(inShapes + inSum, uses("area()\n", shapes, sum), "from a subclass's call")
    }

    @Test
    fun aParametersUsesIncludeItsNamedArguments() {
        val make = """
            package game

            fun make(size: Int, name: String = "bag"): String = name.repeat(size)
        """.trimIndent() + "\n"
        val call = """
            package game

            fun call(): String = make(size = 2) + make(name = "box", size = 3)
        """.trimIndent() + "\n"
        val inMake = Regex("""\bsize\b""").findAll(make).map { "Bag.kt:size@${it.range.first}" }.toList()
        val inCall = Regex("""\bsize\b""").findAll(call).map { "Use.kt:size@${it.range.first}" }.toList()
        assertEquals(2, inMake.size)
        assertEquals(2, inCall.size)
        assertEquals(inMake + inCall, uses("size = 2", make, call))
    }

    @Test
    fun theDeclarationsOwnNameIsToldFromItsUses() = runBlocking {
        val sources = Files.createTempDirectory("ditto-uses")
        try {
            val bagFile = sources.resolve("Bag.kt")
            bagFile.toFile().writeText(bag)
            val file = sources.resolve("Use.kt")
            file.toFile().writeText(use)
            val found = KotlinColouring.uses(file, use, use.indexOf("count()"), sources, emptyMap())!!
            assertEquals(mapOf(bagFile.toAbsolutePath().normalize() to setOf(bag.indexOf("count()"))), found.declared.mapKeys { it.key.toAbsolutePath().normalize() })
            assertEquals(listOf(use.indexOf("count()")), found.byFile.entries.single { it.key.fileName.toString() == "Use.kt" }.value.map { it.first })
        } finally {
            sources.toFile().deleteRecursively()
        }
    }
}
