package ditto.ide.code

import kotlinx.coroutines.runBlocking
import ditto.ide.code.kotlin.KotlinAnalysis
import ditto.ide.code.kotlin.KotlinColouring
import ditto.ide.code.kotlin.KotlinUsages
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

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
    private fun counted(file: Path, text: String, sources: Path): List<ditto.ide.code.kotlin.KotlinUsageCount> = runBlocking {
        var counted: List<ditto.ide.code.kotlin.KotlinUsageCount>? = null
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

    /** What an assignment changes a member of is used, though the compiler reads it into a variable of its own. */
    @Test
    fun whatAMemberIsChangedOfIsCounted() = module { sources ->
        val text = """
            package game

            class Box { var value = 0 }
            val box = Box()
            fun a() { box.value += 1 }
            fun b() { box.value++ }
            fun c() { --box.value }
            fun d() { box.value = 3 }
            fun e() { box?.value -= 1 }
        """.trimIndent() + "\n"
        val counted = counted(sources.resolve("Box.kt"), text, sources).associate { Regex("""\w+""").find(text, it.name)!!.value to it.count }
        assertEquals(listOf(1, 5, 5), listOf("Box", "value", "box").map(counted::getValue))
    }

    @Test
    fun aFileWithNothingToCountGivesNoCounts() = module { sources ->
        val text = "package game\n\nfun main() {\n    val x = 1\n}\n"
        val counted = counted(sources.resolve("Main.kt"), text, sources)
        assertEquals(listOf("main" to 0), counted.map { Regex("""\w+""").find(text, it.name)!!.value to it.count })
    }

    /**
     * Only the bodies that may use a declaration are read for its count ([ditto.ide.code.kotlin.KotlinMentions]): a use on
     * a value whose type no word near it names is still found, however the value is come by.
     */
    @Test
    fun usesOfValuesWhoseTypeIsNotNamedAreCounted() {
        val declared = """
            package game

            class Point(val x: Int) {
                operator fun plus(other: Point) = Point(x + other.x)
                operator fun get(index: Int) = index
                operator fun contains(value: Int) = value == x
                override fun equals(other: Any?) = other is Point && other.x == x
                override fun hashCode() = x
                fun show() = "point"
                fun self() = this
            }

            class Sized(val size: Int) {
                companion object {
                    fun ofOne() = Sized(1)
                }
            }

            enum class Side(val far: Int) {
                LEFT(1), RIGHT(2);

                fun turned() = far
            }

            object Origin {
                val zero = Point(0)
                fun reset() {}
            }
        """.trimIndent() + "\n"
        val others = mapOf(
            "Values.kt" to """
                package game

                val first = Origin.zero
                val second get() = first
                val zero = 0
                val last = zero + first.x
                val several = listOf(first)
                class Holder { val held by lazy { second } }
                class Limited<T : Point>(val limited: T)
                fun limited() = Limited(second)
                data class Pair(val left: Point, val right: Int)
                fun pairs() = listOf(Pair(second, 1))
                fun each(action: (Point) -> Unit) { action(second) }
                fun interface Taker { fun take(taken: Point) }
                fun taking(taker: Taker) { taker.take(second) }
                typealias Spot = Point
                fun spot(): Spot = second
                open class Base<T>(val value: T)
                class Derived : Base<Point>(second) {
                    fun same() = value == null || value.show() == ""
                }
                class Given(point: Point) {
                    val shown = point.show()
                }
                fun Point.grown() = this + second
                interface Named { val label: String }
                class Label(override val label: String) : Named
                fun named() = object : Named by Label("one") {}
            """.trimIndent() + "\n",
            "Uses.kt" to """
                package game

                import game.Origin.reset
                import game.Side.*
                import game.spot as place

                fun a() = first.show() + second.show() + several[0].show() + Holder().held.show()
                fun b() { for ((left, _) in pairs()) left.show() }
                fun c() = each { it.show() }
                fun d() = taking { it.show() }
                fun e() = place().show() + place()[0]
                fun f() = Derived().value.show()
                fun g() = 1 in first && second == first
                fun h() = (first + second).show()
                fun i() = reset()
                fun j() = first.grown().x
                fun l() = limited().limited.show()
                fun m() = Sized.ofOne().size
                fun n() = LEFT.turned() + RIGHT.far
                fun k() = "nothing of it" == "other"
            """.trimIndent() + "\n",
            // Named in a class's header and a type alias alone.
            "Headers.kt" to "package game\n\ninterface Points : List<Point>\n\ntypealias Places = Map<Int, Point>\n",
        )
        val directory = Files.createTempDirectory("usage-mentions")
        try {
            for ((name, text) in others) Files.writeString(directory.resolve(name), text)
            val file = Files.writeString(directory.resolve("Point.kt"), declared)
            val counted = counted(file, declared, directory).map { it.name to it.count }
            val sources = (mapOf("Point.kt" to declared) + others).map { (name, text) -> ditto.ide.code.kotlin.KotlinAnalysis.Source(name, text) }
            val all = ditto.ide.code.kotlin.SharedTestAnalysis.use(KotlinColouring.classpath().map { it.toAbsolutePath().normalize().toFile() }) { analysis ->
                ditto.ide.code.kotlin.KotlinUsages.counts(analysis.analyseModule(sources), 0).map { it.name to it.count }
            }
            assertEquals(all, counted, "the counts are those of every body read")
            // Asked again, the bodies are read already.
            assertEquals(counted, counted(file, declared, directory).map { it.name to it.count }, "the counts the second time")
            // Files read in part for it are analysed whole when they open: `last` is initialized, though a count read neither.
            for ((name, text) in others) {
                val analysed = runBlocking { KotlinColouring.colour(-1, directory.resolve(name), text, directory, emptyMap()) }
                assertEquals(emptyList(), analysed.problems.filter { it.error }.map { it.message }, name)
            }
            KotlinColouring.forget(-1)
            // Find Usages reads the same bodies, and finds what is counted.
            for ((name, count) in counted) {
                val uses = runBlocking { KotlinColouring.uses(file, declared, name, directory, emptyMap(), exact = true, conventions = true) }!!
                assertEquals(count, uses.byFile.entries.sumOf { (path, ranges) -> ranges.count { it.first !in uses.declared[path].orEmpty() } }, uses.name)
                assertEquals(0, uses.byFile.entries.sumOf { (path, ranges) -> ranges.count { uses.texts.getValue(path).substring(it) == "this" } }, uses.name)
                // As renamed, with the members of other classes it overrides or that override it: classes in code left unread have none.
                runBlocking { KotlinColouring.uses(file, declared, name, directory, emptyMap()) }!!
            }
            assertEquals(13, counted.first { it.first == declared.indexOf("show") }.second, "each use of show()")
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    private val seen = """
        package game.shapes

        class Dot(val x: Int) {
            override fun equals(other: Any?) = other is Dot && other.x == x
            override fun hashCode() = x
            fun shown() = hidden()
            private fun hidden() = "dot"
        }

        fun made() = Dot(1)
        operator fun Dot.plus(other: Dot) = Dot(x + other.x)
        private fun kept() = made()
        val first = kept()
        fun unused() = 0
        class Made private constructor(val given: Int) { companion object { val one = Made(1) } }
    """.trimIndent() + "\n"

    // Each names what it uses in another way.
    private val seers = mapOf(
        "Same.kt" to "package game.shapes\n\nfun same() = made().shown()\n",
        "Each.kt" to "package game.each\n\nimport game.shapes.made\nimport game.shapes.plus\n\nfun each() = (made() + made()).shown()\n",
        "Whole.kt" to "package game.whole\n\nimport game.shapes.*\n\nfun whole() = first.shown() == made().shown()\n",
        "Renamed.kt" to "package game.renamed\n\nimport game.shapes.made as built\nimport game.shapes.Dot as Spot\n\nfun renamed(): Spot = built()\nfun again() = renamed().shown()\n",
        "Written.kt" to "package game.written\n\nfun written() = game.shapes.made().shown()\n",
        "Alias.kt" to "package game.alias\n\ntypealias Place = game.shapes.Dot\n\nfun place(of: Place) = of.shown()\n",
        "Aliased.kt" to "package game.aliased\n\nimport game.alias.Place\n\nfun placed(all: List<Place>) = all.map { it.shown() }\n",
        "Given.kt" to "package game.given\n\nimport game.shapes.Made\n\nfun given() = Made.one.given\n",
        // Names of its own, the same.
        "Other.kt" to "package game.other\n\nfun made() = 1\nval first = made()\nprivate fun kept() = made() == first\nfun unused() = kept()\n",
    )

    /** A file's own declarations are looked for where they can be seen: every way to name them is found, as when every body is read. */
    @Test
    fun usesAreFoundHoweverTheirFileNamesThem() {
        val directory = Files.createTempDirectory("usage-seen")
        try {
            for ((name, text) in seers) Files.writeString(directory.resolve(name), text)
            val file = Files.writeString(directory.resolve("Dot.kt"), seen)
            val counted = counted(file, seen, directory).map { it.name to it.count }
            val sources = (mapOf("Dot.kt" to seen) + seers).map { (name, text) -> ditto.ide.code.kotlin.KotlinAnalysis.Source(name, text) }
            val all = ditto.ide.code.kotlin.SharedTestAnalysis.use(KotlinColouring.classpath().map { it.toAbsolutePath().normalize().toFile() }) { analysis ->
                ditto.ide.code.kotlin.KotlinUsages.counts(analysis.analyseModule(sources), 0).map { it.name to it.count }
            }
            assertEquals(all, counted, "the counts are those of every body read")
            val byName = counted.associate { (name, count) -> Regex("""\w+""").find(seen, name)!!.value to count }
            assertEquals(mapOf("shown" to 8, "kept" to 1, "hidden" to 1, "unused" to 0), byName.filterKeys { it in setOf("shown", "kept", "hidden", "unused") })
            // A property isn't private because the constructor that declares it is.
            val given = runBlocking { KotlinColouring.uses(file, seen, seen.indexOf("given"), directory, emptyMap()) }!!
            assertEquals(1, given.byFile.entries.single { it.key.fileName.toString() == "Given.kt" }.value.size)
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    /** Asked for a part of the file, as the window shows one, its counts are the whole file's, and those of what only the file can use come with them. */
    @Test
    fun thePartAskedForIsCountedAsTheWholeFile() {
        val directory = Files.createTempDirectory("usage-part")
        try {
            for ((name, text) in seers) Files.writeString(directory.resolve(name), text)
            val file = Files.writeString(directory.resolve("Dot.kt"), seen)
            val shown = seen.indexOf("fun made")..seen.indexOf("private fun kept")
            val part = runBlocking {
                var part: List<ditto.ide.code.kotlin.KotlinUsageCount>? = null
                while (part == null) part = KotlinColouring.usageCounts(file, seen, directory, emptyMap(), shown)
                part.associate { it.name to it.count }
            }
            val names = part.keys.map { Regex("""\w+""").find(seen, it)!!.value }
            assertEquals(listOf("hidden", "made", "plus", "kept"), names)
            val all = counted(file, seen, directory).associate { it.name to it.count }
            assertEquals(all.filterKeys { it in part }, part)
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    /** What few files name is counted first, without what many do: that takes the longest. */
    @Test
    fun whatFewFilesNameIsCountedFirst() = module { sources ->
        val text = "package game\n\nclass Rare(val often: Int)\n"
        val file = Files.writeString(sources.resolve("Rare.kt"), text)
        for (i in 0..64) Files.writeString(sources.resolve("Of$i.kt"), "package game\n\nfun of$i(often: Int) = often\n")
        Files.writeString(sources.resolve("Use.kt"), "package game\n\nval used = Rare(1).often\n")
        fun counts(quick: Boolean): Map<String, Int> {
            var counted: List<ditto.ide.code.kotlin.KotlinUsageCount>? = null
            while (counted == null) counted = runBlocking { KotlinColouring.usageCounts(file, text, sources, emptyMap(), text.indices, quick) }
            return counted.associate { text.substring(it.name).takeWhile(Char::isLetter) to it.count }
        }
        val all = counts(quick = false)
        assertEquals(1, all["Rare"])
        assertEquals(all - "often", counts(quick = true))
    }

    /** Uses of an `expect` declaration that resolve to its `actual` in a platform source set are counted and found. */
    @Test
    fun expectDeclarationsCountAndFindUsesResolvedToTheirActuals() {
        val commonText = """
            package mp

            expect fun greet(name: String): String
            expect val platformId: String
            expect class Box(value: Int) {
                val value: Int
                fun double(): Int
            }
            expect object Registry {
                fun count(): Int
            }

            fun inCommon(): Int = greet(platformId).length + Box(2).value + Box(3).double() + Registry.count()
        """.trimIndent() + "\n"
        val actualText = """
            package mp

            actual fun greet(name: String): String = "jvm:${'$'}name"
            actual val platformId: String = "jvm"
            actual class Box actual constructor(actual val value: Int) {
                actual fun double(): Int = value * 2
            }
            actual object Registry {
                actual fun count(): Int = 1
            }

            fun inJvm(): Int = greet(platformId).length + Box(4).value + Box(5).double() + Registry.count()
        """.trimIndent() + "\n"
        val testText = """
            package mp

            fun inJvmTest(): Int = greet("t").length + Box(6).double() + Registry.count()
        """.trimIndent() + "\n"

        val jvm = ditto.ide.code.kotlin.KotlinAnalysis.Module(
            "jvmMain", ditto.ide.code.kotlin.KotlinAnalysis.Module.Use.DEPENDENT,
            dependsOn = listOf(ditto.ide.code.kotlin.KotlinAnalysis.Module.OWN),
        )
        val jvmTest = ditto.ide.code.kotlin.KotlinAnalysis.Module(
            "jvmTest", ditto.ide.code.kotlin.KotlinAnalysis.Module.Use.DEPENDENT,
            friends = listOf(jvm),
        )
        val sources = listOf(
            ditto.ide.code.kotlin.KotlinAnalysis.Source("Common.kt", commonText),
            ditto.ide.code.kotlin.KotlinAnalysis.Source("Actual.kt", actualText, jvm),
            ditto.ide.code.kotlin.KotlinAnalysis.Source("JvmTest.kt", testText, jvmTest),
        )
        ditto.ide.code.kotlin.SharedTestAnalysis.use(
            KotlinColouring.classpath().map { it.toAbsolutePath().normalize().toFile() },
            features = setOf(org.jetbrains.kotlin.config.LanguageFeature.MultiPlatformProjects),
        ) { analysis ->
            val mentions = ditto.ide.code.kotlin.KotlinUsages.countedMentions(analysis.parse("Common.kt", commonText))
            val module = analysis.analyseMentions(sources, mentions, within = { true })
            val counted = ditto.ide.code.kotlin.KotlinUsages.counts(module, 0)
            val byName = counted.associate { Regex("""\w+""").find(commonText, it.name)!!.value to it.count }
            assertEquals(
                mapOf(
                    "greet" to 3, // common + jvm + jvmTest
                    "platformId" to 2, // common + jvm
                    "Box" to 5, // 2 in common + 2 in jvm + 1 in jvmTest
                    "value" to 3, // common + jvm + `value * 2` inside actual Box.double()
                    "double" to 3, // common + jvm + jvmTest
                    "Registry" to 3, // common + jvm + jvmTest
                    "count" to 3, // common + jvm + jvmTest
                    "inCommon" to 0,
                ),
                byName,
            )
            // Find Usages from each expect declaration lists the exact same number of non-declared usages AND includes the actual declaration in declared/usages (for Rename).
            for (declaration in counted) {
                val targets = ditto.ide.code.kotlin.KotlinUsages.targets(module, 0, declaration.name)
                val uses = ditto.ide.code.kotlin.KotlinUsages.usages(module, targets, conventions = true)
                val declared = ditto.ide.code.kotlin.KotlinUsages.declared(module, targets).map { it.file to it.start }.toSet()
                val nonDeclared = uses.count { (it.file to it.start) !in declared }
                val name = Regex("""\w+""").find(commonText, declaration.name)!!.value
                assertEquals(declaration.count, nonDeclared, "Find Usages non-declared count for expect $name")
                if (name != "inCommon") {
                    assertEquals(2, declared.size, "expect + actual both marked declared for $name")
                }
            }
            // Starting from an actual declaration (`actual fun greet` in Actual.kt) also finds common + jvm + jvmTest uses.
            val fromActual = ditto.ide.code.kotlin.KotlinUsages.targets(module, 1, actualText.indexOf("greet"))
            val actualUses = ditto.ide.code.kotlin.KotlinUsages.usages(module, fromActual)
            val actualDeclared = ditto.ide.code.kotlin.KotlinUsages.declared(module, fromActual).map { it.file to it.start }.toSet()
            assertEquals(3, actualUses.count { (it.file to it.start) !in actualDeclared }, "Find Usages from actual fun greet")
            assertEquals(2, actualDeclared.size, "expect + actual declared from actual fun greet")
        }
    }

    /** Incremental passes (visible quick -> visible all -> whole file) reuse own-set counts and invalidate cleanly on edits. */
    @Test
    fun incrementalPassesMatchWholeFileAndInvalidateOnEdit() = module { sources ->
        val file = sources.resolve("Shapes.kt")
        val shown = 0..shapes.indexOf("val unit")
        fun runPass(text: String, within: IntRange?, quick: Boolean): Map<Int, Int> {
            var res: List<ditto.ide.code.kotlin.KotlinUsageCount>? = null
            while (res == null) res = runBlocking { KotlinColouring.usageCounts(file, text, sources, emptyMap(), within, quick) }
            return res.associate { it.name to it.count }
        }
        val p1 = runPass(shapes, shown, quick = true)
        val p2 = runPass(shapes, shown, quick = false)
        val p3 = runPass(shapes, null, quick = false)
        assertEquals(p1, p2)
        assertEquals(p1, p3.filterKeys { it in p1 })
        // Editing another file's call invalidates the cached own-set counts immediately.
        val editedUse = use.replace("Square(3.0).twice()", "0.0")
        val afterEdit = runBlocking {
            var res: List<ditto.ide.code.kotlin.KotlinUsageCount>? = null
            while (res == null) res = KotlinColouring.usageCounts(file, shapes, sources, mapOf(sources.resolve("Use.kt") to editedUse), null, false)
            res.associate { Regex("""\w+""").find(shapes, it.name)!!.value to it.count }
        }
        assertEquals(0, afterEdit["twice"], "removing the sole call to twice drops its count to 0")
    }

    /** `mayMention` short-circuits when unmentioned, still catches cross-file typealias uses, and never leaks DEPENDENT trees into `parsedLast`. */
    @Test
    fun mayMentionShortCircuitsWithoutLeakingDependentTreesAndKeepsTypealiases() {
        val analysis = KotlinAnalysis(emptyList())
        try {
            val dep = KotlinAnalysis.Module("dep", KotlinAnalysis.Module.Use.DEPENDENT, dependencies = listOf(KotlinAnalysis.Module.OWN))
            val targetText = "package demo\nclass Target\nfun untouched() = 1\n"
            val parsedTarget = analysis.parse("Target.kt", targetText)
            val decls = KotlinUsages.counted(parsedTarget)
            val targetClassIndex = decls.indexOfFirst { it.name == "Target" }
            val untouchedIndex = decls.indexOfFirst { it.name == "untouched" }
            val classMentions = KotlinUsages.countedMentions(parsedTarget) { it == targetClassIndex }!!
            val untouchedMentions = KotlinUsages.countedMentions(parsedTarget) { it == untouchedIndex }!!

            val aliasFile = KotlinAnalysis.Source("Alias.kt", "package demo\ntypealias TargetAlias = Target\n")
            val depUsingAlias = KotlinAnalysis.Source("UseAlias.kt", "package demo\nfun f(x: TargetAlias) = x\n", dep)
            val depUnrelated = KotlinAnalysis.Source("Other.kt", "package demo\nfun g() = 42\n", dep)

            // Unrelated dependent file: short-circuits to false.
            assertEquals(
                false,
                analysis.mayMention(listOf(KotlinAnalysis.Source("Target.kt", targetText), depUnrelated), untouchedMentions) { it == 1 },
            )
            // Dependent file using Target via a cross-file typealias: must still return true.
            assertEquals(
                true,
                analysis.mayMention(listOf(KotlinAnalysis.Source("Target.kt", targetText), aliasFile, depUsingAlias), classMentions) { it == 2 },
            )
            // Verify DEPENDENT trees were not retained in parsedLast.
            val field = KotlinAnalysis::class.java.getDeclaredField("parsedLast").apply { isAccessible = true }
            val cached = field.get(analysis) as Map<*, *>
            assertTrue(cached.keys.none { it.toString().contains("module=dep") }, "mayMention must not retain DEPENDENT trees in parsedLast: ${cached.keys}")
        } finally {
            analysis.close()
        }
    }

    /** `analyseMentions` with `within` restricted to dependent modules keeps own peers declarations-only and still counts accurately. */
    @Test
    fun analyseMentionsForDependentsKeepsOwnPeersDeclarationsOnly() {
        val dep = KotlinAnalysis.Module("dep", KotlinAnalysis.Module.Use.DEPENDENT, dependencies = listOf(KotlinAnalysis.Module.OWN))
        val targetText = "package demo\nfun greet(): String = \"hi\"\n"
        val peerText = "package demo\nfun helper(): String {\n    val x = greet()\n    return x\n}\n"
        val depText = "package demo\nfun caller(): String = greet() + helper()\n"
        ditto.ide.code.kotlin.SharedTestAnalysis.use(
            KotlinColouring.classpath().map { it.toAbsolutePath().normalize().toFile() },
        ) { analysis ->
            val parsedTarget = analysis.parse("Target.kt", targetText)
            val mentions = KotlinUsages.countedMentions(parsedTarget)!!
            val sources = listOf(
                KotlinAnalysis.Source("Target.kt", targetText),
                KotlinAnalysis.Source("Peer.kt", peerText),
                KotlinAnalysis.Source("Caller.kt", depText, dep),
            )
            // Only dependent module asked for: own peer (index 1) stays declarations-only.
            val module = analysis.analyseMentions(sources, mentions, within = { it == 2 })
            val counts = KotlinUsages.counts(module, 0) { it == 2 }
            assertEquals(1, counts.single().count)
            val peerTree = module[0]!!.others.first { it.name == "Peer.kt" }
            assertEquals(peerText, peerTree.getUserData(KotlinAnalysis.FULL_SOURCE_TEXT), "own peer stayed declarations-only")
            // `declaredText` matches whether derived from declarations-only or whole parse.
            assertEquals(
                KotlinUsages.declaredText(analysis.parse("Peer.kt", peerText)),
                analysis.declaredText(sources[1]),
            )
        }
    }

    /** Unmatched DEPENDENT files stay declarations-only in `analyseMentions`, while cross-file typealias matches upgrade cleanly. */
    @Test
    fun analyseMentionsBlanksUnmatchedDependentFilesAndUpgradesTypealiasMatches() {
        val dep = KotlinAnalysis.Module("depBlank", KotlinAnalysis.Module.Use.DEPENDENT, dependencies = listOf(KotlinAnalysis.Module.OWN))
        val targetText = "package demo\nclass Target { fun ping(): Int = 1 }\n"
        val aliasText = "package demo\ntypealias TargetAlias = Target\n"
        val unrelatedText = "package demo\nfun unrelated(): Int {\n    val a = 1\n    return a + 2\n}\n"
        val useAliasText = "package demo\nprivate fun makeAlias(): TargetAlias = TargetAlias()\nfun run(): Int {\n    val t = makeAlias()\n    return t.ping()\n}\n"
        ditto.ide.code.kotlin.SharedTestAnalysis.use(
            KotlinColouring.classpath().map { it.toAbsolutePath().normalize().toFile() },
        ) { analysis ->
            val parsedTarget = analysis.parse("Target.kt", targetText)
            val decls = KotlinUsages.counted(parsedTarget)
            val targetIdx = decls.indexOfFirst { it.name == "Target" }
            val pingIdx = decls.indexOfFirst { it.name == "ping" }
            val mentions = KotlinUsages.countedMentions(parsedTarget) { it == targetIdx || it == pingIdx }!!
            val sources = listOf(
                KotlinAnalysis.Source("Target.kt", targetText),
                KotlinAnalysis.Source("Alias.kt", aliasText),
                KotlinAnalysis.Source("Unrelated.kt", unrelatedText, dep),
                KotlinAnalysis.Source("UseAlias.kt", useAliasText, dep),
            )
            val module = analysis.analyseMentions(sources, mentions, within = { it >= 2 })
            assertEquals(null, module[2], "unrelated dependent file skipped")
            val counts = KotlinUsages.counts(module, 0) { it >= 2 }
            assertEquals(1, counts[targetIdx].count, "cross-file typealias constructor call counted in upgraded dependent file")
            assertEquals(1, counts[pingIdx].count, "member call via private helper returning cross-file typealias counted")
            // Check Unrelated.kt stayed blanked in lastMade while UseAlias.kt was upgraded to whole.
            val lastMadeField = KotlinAnalysis::class.java.getDeclaredField("lastMade").apply { isAccessible = true }
            val made = (lastMadeField.get(analysis) as Map<*, *>)["depBlank"]!!
            val filesField = made.javaClass.getDeclaredField("files").apply { isAccessible = true }
            @Suppress("UNCHECKED_CAST")
            val depFiles = filesField.get(made) as List<org.jetbrains.kotlin.psi.KtFile>
            val unrelatedTree = depFiles.first { it.name == "Unrelated.kt" }
            val useAliasTree = depFiles.first { it.name == "UseAlias.kt" }
            assertEquals(unrelatedText, unrelatedTree.getUserData(KotlinAnalysis.FULL_SOURCE_TEXT), "unrelated dependent file stayed declarations-only")
            assertEquals(null, useAliasTree.getUserData(KotlinAnalysis.FULL_SOURCE_TEXT), "typealias-matched dependent file upgraded to whole")
        }
    }
}
