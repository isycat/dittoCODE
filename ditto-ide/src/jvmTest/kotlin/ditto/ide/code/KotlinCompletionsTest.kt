package ditto.ide.code

import ditto.ide.code.kotlin.KotlinOffer
import kotlinx.coroutines.runBlocking
import ditto.ide.code.kotlin.KotlinColouring
import ditto.ide.code.kotlin.KotlinCompletions
import java.nio.file.Files
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Kotlin completion from the compiler's analysis: what is offered where, in what order, and how long it takes. */
class KotlinCompletionsTest {
    private val declared = """
        package game

        class Bag(val items: List<String>) {
            private val secret = 1
            fun count(): Int = items.size
            fun add(item: String, times: Int) {}
            fun each(action: (String) -> Unit) = items.forEach(action)
        }

        object Shelf {
            val width = 3
            fun stock(): Int = width
        }
    """.trimIndent() + "\n"

    /** The offers at the end of [before], in a file of the module with [declared], completed as the editor asks. */
    private fun offers(before: String, after: String = "\n}\n", more: String? = null, head: String = ""): List<KotlinOffer> = runBlocking {
        val sources = Files.createTempDirectory("ditto-completion")
        try {
            sources.resolve("Bag.kt").toFile().writeText(declared)
            more?.let { sources.resolve("More.kt").toFile().writeText(it) }
            val text = "package game\n\n$head\n\nfun use(bag: Bag, budget: Int) {\n    val bagged = 2\n    $before$after"
            val file = sources.resolve("Use.kt")
            file.toFile().writeText(text)
            val offset = text.lastIndexOf(before) + before.length
            var start = offset
            while (start > 0 && (text[start - 1].isLetterOrDigit() || text[start - 1] == '_')) start--
            KotlinColouring.complete(file, text, start, offset, sources, emptyMap())
        } finally {
            sources.toFile().deleteRecursively()
        }
    }

    private fun List<KotlinOffer>.texts() = map { it.text }

    @Test
    fun inALambdaWithAReceiverItsMembersAreInScope() {
        val applied = offers("bag.apply {\n        cou", "\n    }\n}\n")
        assertTrue("count" in applied.texts(), "the receiver's members, without its name: ${applied.texts()}")
        val built = offers("buildString {\n        appe", "\n    }\n}\n")
        assertTrue("append" in built.texts(), built.texts().toString())
        // A lambda without a receiver brings nothing of what it is given into scope.
        val given = offers("bag.let {\n        cou", "\n    }\n}\n")
        assertFalse("count" in given.texts(), given.texts().toString())
    }

    @Test
    fun afterADotTheReceiversMembersAndExtensions() {
        val members = offers("bag.")
        assertTrue(members.texts().containsAll(listOf("items", "count", "add", "each")), members.texts().toString())
        assertFalse("secret" in members.texts(), "a private member of another class is not offered")
        // Calls are put in with their parentheses, the caret after them, or inside where they take arguments; a lambda's braces.
        assertEquals("count()" to 7, members.first { it.text == "count" }.let { it.insert to it.caretAt })
        assertEquals("add()" to 4, members.first { it.text == "add" }.let { it.insert to it.caretAt })
        assertEquals("each {  }" to 7, members.first { it.text == "each" }.let { it.insert to it.caretAt })
        val list = offers("bag.items.fi")
        assertTrue(list.texts().containsAll(listOf("first", "filter", "firstOrNull")), "the standard library's extensions: ${list.texts()}")
        assertTrue(list.all { KotlinCompletions.matches("fi", it.text) }, list.texts().toString())
        val humps = offers("bag.items.fON")
        assertEquals("firstOrNull", humps.first().text, "camel humps: ${humps.texts()}")
    }

    @Test
    fun afterAnObjectsNameItsOwnMembers() {
        val members = offers("Shelf.")
        assertTrue(members.texts().containsAll(listOf("width", "stock")), members.texts().toString())
    }

    @Test
    fun plainNamesNearestFirst() {
        val near = offers("ba")
        // The local, then the parameter, before classes and the rest.
        assertEquals(listOf("bagged", "bag"), near.texts().take(2), near.texts().toString())
        val types = offers("Ba")
        assertTrue("Bag" in types.texts(), "the module's class: ${types.texts()}")
        val keywords = offers("whi")
        assertTrue("while" in keywords.texts(), keywords.texts().toString())
    }

    @Test
    fun whatTheFileDoesNotSeeIsOfferedWithItsImport() {
        // The first ask has the libraries read, on another thread, and offers what is seen meanwhile.
        fun await(before: String, name: String): KotlinOffer {
            val until = System.nanoTime() + 60_000_000_000
            while (true) {
                offers(before).firstOrNull { it.text == name }?.let { return it }
                check(System.nanoTime() < until) { "$name was not offered" }
                Thread.sleep(50)
            }
        }
        val sqrt = await("sqr", "sqrt")
        assertEquals("(x: Double): Double (kotlin.math)", sqrt.detail)
        assertEquals(listOf("\n\nimport kotlin.math.sqrt"), sqrt.imports.map { it.text })
        assertEquals("java.time", await("LocalDa", "LocalDate").detail)
        val absolute = await("bag.items.size.absol", "absoluteValue")
        assertEquals(listOf("\n\nimport kotlin.math.absoluteValue"), absolute.imports.map { it.text })
        // For a receiver of another type, none; what is seen brings no import and comes first.
        assertFalse("absoluteValue" in offers("bag.items.absol").texts())
        val seen = offers("ba")
        assertEquals(listOf("bagged", "bag"), seen.texts().take(2), seen.texts().toString())
        assertTrue(seen.first().imports.isEmpty())
        val listOf = offers("listO").filter { it.text == "listOf" }
        assertTrue(listOf.isNotEmpty() && listOf.all { it.imports.isEmpty() })
    }

    @Test
    fun afterANameNotImportedItsMembersAreOfferedWithItsImport() {
        librariesRead()
        fun List<KotlinOffer>.imports(name: String) = filter { it.text == name }.map { offer -> offer.imports.joinToString { it.text.trim() } }
        assertEquals(listOf("import kotlin.time.Clock"), offers("Clock.Syste").imports("System"), "a nested object")
        // Each class of the name has its own, Kotlin's before Java's; as soon as the dot is typed.
        val all = offers("Clock.")
        assertEquals(listOf("import java.time.Clock"), all.imports("systemUTC"), all.texts().toString())
        assertTrue(all.indexOfFirst { it.text == "System" } in 0..<all.indexOfFirst { it.text == "systemUTC" }, all.texts().toString())
        assertEquals("(): Clock! (java.time)", all.first { it.text == "systemUTC" }.detail)
        // Further along, of a companion, after a call, and of an extension's result.
        assertEquals(listOf("import kotlin.time.Clock"), offers("Clock.System.no").imports("now"))
        assertTrue("import kotlin.time.Clock" in offers("Clock.System.now().toEpochMill").imports("toEpochMilliseconds"))
        assertEquals(listOf("import kotlin.time.Instant"), offers("Instant.fromEpochSec").imports("fromEpochSeconds").distinct())
        assertEquals(listOf("import java.util.concurrent.TimeUnit"), offers("TimeUnit.SECO").imports("SECONDS"), "an enum's entry")
        // A name only an import of its own brings, on one that needs one: both.
        assertEquals(listOf("import java.io.File\nimport kotlin.io.path.name"), offers("File(\"a\").toPath().nam").imports("name").filter { "kotlin.io.path" in it })
        // In a type, the classes nested in the one named, imported or not.
        assertEquals(listOf("import kotlin.time.Clock"), offers("val clock: Clock.Syste").imports("System"))
        assertEquals(listOf(""), offers("val entry: Map.Ent").imports("Entry"))
        // What the file sees, a package's name and a name of nothing bring no import.
        assertTrue(offers("Shelf.").all { it.imports.isEmpty() })
        assertEquals(emptyList(), offers("nothingOfTheSort.").texts())
        assertEquals(emptyList(), offers("kotlin.").filter { it.imports.isNotEmpty() }.texts())
    }

    /** Waits for the libraries' names, which the first ask has read. */
    private fun librariesRead() {
        val until = System.nanoTime() + 60_000_000_000
        while (offers("sqr").none { it.text == "sqrt" }) {
            check(System.nanoTime() < until) { "the libraries were not read" }
            Thread.sleep(50)
        }
    }

    /** What else a project declares: extensions of each kind. */
    private val extensions = """
        package tools

        infix fun game.Bag.holds(item: String): Boolean = item in items
        infix fun <T> T.shouldBe(other: T) {}
        fun game.Bag.shake() {}
        val game.Bag.shape: Int get() = 1
        val <T> List<T>.shortest: T get() = first()
        fun <T : Comparable<T>> T.shrink(): T = this
        fun (() -> Unit).shTwice() {}
        object Shop { fun game.Bag.shop() {} }
    """.trimIndent() + "\n"

    private fun named(before: String, name: String, after: String = "\n}\n") = offers(before, after, extensions).filter { it.text == name }.map { offer -> offer.insert to offer.imports.joinToString { it.text.trim() } }

    @Test
    fun afterAValueAndASpaceInfixFunctions() {
        librariesRead()
        assertEquals(listOf("holds " to "import tools.holds"), named("bag hol", "holds"))
        assertEquals(listOf("holds" to "import tools.holds"), named("bag hol", "holds", " \"a\"\n}\n"), "a space that is there is kept")
        assertEquals(setOf("until " to ""), named("budget unt", "until").toSet())
        assertEquals(setOf("until " to ""), named("1 unt", "until").toSet())
        assertEquals(listOf("shouldBe " to "import tools.shouldBe"), named("bag.count() sho", "shouldBe"))
        // Only infix ones, and only for the value's type; the keywords that follow a value.
        val all = offers("bag sh", more = extensions)
        assertEquals(listOf("shouldBe"), all.texts())
        assertEquals(emptyList(), named("budget hol", "holds"))
        assertEquals(listOf("is", "in"), offers("bag i").texts().filter { it.length == 2 }.sortedDescending())
        assertTrue("else" in offers("if (budget > 1) 2 el").texts())
        // A word that is no value is followed by any name.
        assertTrue("class" in offers("data cla").texts())
    }

    /** An import of one name says nothing of the others in its package: each is offered once, with its own import. */
    @Test
    fun anImportBringsItsOwnNameAlone() {
        librariesRead()
        fun reads(head: String) = offers("Path(\"a\").readTe", head = head).filter { it.text == "readText" }.map { offer -> offer.imports.joinToString { it.text.trim() } }
        assertEquals(listOf("import kotlin.io.path.readText"), reads("import kotlin.io.path.Path"))
        assertEquals(listOf(""), reads("import kotlin.io.path.Path\nimport kotlin.io.path.readText"))
        assertEquals(listOf(""), reads("import kotlin.io.path.*"))
    }

    @Test
    fun extensionsOfEachKindWithTheirImports() {
        librariesRead()
        assertEquals(listOf("shake()" to "import tools.shake"), named("bag.sha", "shake"))
        assertEquals(listOf("shape" to "import tools.shape"), named("bag.sha", "shape"))
        assertEquals(listOf("shortest" to "import tools.shortest"), named("bag.items.sho", "shortest"))
        assertEquals(listOf("shTwice()" to "import tools.shTwice"), named("{ }.shT", "shTwice"))
        // One of what can be compared, not of a bag.
        assertEquals(listOf("shrink()" to "import tools.shrink"), named("budget.shr", "shrink"))
        assertEquals(emptyList(), named("bag.shr", "shrink"))
        // An object's: the project's, a library's companion's, and once imported.
        assertEquals(listOf("shop()" to "import tools.Shop.shop"), named("bag.sho", "shop"))
        assertEquals(listOf("seconds" to "import kotlin.time.Duration.Companion.seconds"), named("5.sec", "seconds"))
        assertEquals(listOf("seconds" to ""), offers("5.sec", head = "import kotlin.time.Duration.Companion.seconds").map { it.insert to it.imports.joinToString() })
        // Of what is `this`: a lambda's receiver, an extension's own.
        assertEquals(listOf("shake()" to "import tools.shake"), named("bag.apply {\n        sha", "shake", "\n    }\n}\n"))
        assertEquals(listOf("shake()" to "import tools.shake"), named("}\nfun Bag.own() {\n    sha", "shake"))
        assertEquals(listOf("items" to ""), named("}\nfun Bag.own() {\n    ite", "items"), "its members too")
        // What a receiver around declares for others.
        assertEquals(listOf("wrapped()" to ""), named("}\nclass Paper { fun Bag.wrapped() {} }\nfun Paper.wrap(bag: Bag) {\n    bag.wra", "wrapped"))
    }

    @Test
    fun completionIsQuickOnceWarm() {
        repeat(3) { offers("bag.items.fi") }
        val times = (1..10).map {
            val started = System.nanoTime()
            offers("bag.items.fi")
            (System.nanoTime() - started) / 1_000_000
        }.sorted()
        println("completion after a dot: p50 ${times[5]} ms, p90 ${times[9]} ms")
        val plain = (1..10).map {
            val started = System.nanoTime()
            offers("ba")
            (System.nanoTime() - started) / 1_000_000
        }.sorted()
        println("completion of a plain name: p50 ${plain[5]} ms, p90 ${plain[9]} ms")
        val importing = (1..10).map {
            val started = System.nanoTime()
            offers("Clock.Syste")
            (System.nanoTime() - started) / 1_000_000
        }.sorted()
        println("completion after a name not imported: p50 ${importing[5]} ms, p90 ${importing[9]} ms")
        assertTrue(times[5] < 500 && plain[5] < 500, "completion takes under half a second")
    }
}
