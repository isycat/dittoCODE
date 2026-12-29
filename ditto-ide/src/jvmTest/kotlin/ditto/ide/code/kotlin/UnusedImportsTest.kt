package ditto.ide.code.kotlin

import org.junit.jupiter.api.Test
import org.jetbrains.kotlin.config.LanguageFeature
import java.nio.file.Path
import kotlin.test.assertEquals

/** Which imports are said to be unused (CODE-75): never one the code uses, by a name or without one. */
class UnusedImportsTest {
    private val library = """
        package lib

        class Point(val x: Int, val y: Int)
        class Other
        interface Shape { companion object { val EMPTY = 0; fun make() = 1 } }
        annotation class Marked(val of: Int = 0)
        typealias Points = ArrayList<Point>
        typealias Same = other.Same
        enum class Colour { RED, GREEN }
        object Tools { fun tool() = 1; val String.long get() = length > 9; operator fun Other.not() = this }
        open class Base { fun inherited() = 1 }
        object Derived : Base()
        operator fun Point.plus(other: Point) = this
        operator fun Point.component1() = x
        operator fun Point.component2() = y
        operator fun Point.iterator() = listOf(1).iterator()
        operator fun Point.get(i: Int) = i
        operator fun Point.set(i: Int, value: Int) {}
        operator fun Point.invoke() = 1
        operator fun Point.contains(i: Int) = true
        operator fun Point.compareTo(other: Point) = 0
        operator fun Point.getValue(of: Any?, property: Any?) = 1
        operator fun Point.provideDelegate(of: Any?, property: Any?) = this
        infix fun Point.meets(other: Point) = true
        fun String.shout() = uppercase()
        val String.half get() = length / 2
        val block: String.() -> Int = { length }
        fun free() = 1
        fun free(i: Int) = i
        const val LIMIT = 3
        fun interface Action { fun act() }
    """.trimIndent()
    private val other = "package other\n\nclass Same\nclass Point\nfun free(s: String) = s\nfun String.shout() = this\n"

    private fun unused(text: String, features: Set<LanguageFeature> = emptySet()): List<String> {
        val libraries = System.getProperty("java.class.path").split(java.io.File.pathSeparator).map(Path::of)
            .filter { it.fileName.toString().matches(Regex("""kotlin-stdlib-\d.*\.jar""")) }.map { it.toFile() }
        return SharedTestAnalysis.use(libraries, features) { analysis ->
            val sources = listOf(KotlinAnalysis.Source("Library.kt", library), KotlinAnalysis.Source("Other.kt", other))
            analysis.analyse(KotlinAnalysis.Source("Run.kt", text), sources)!!.unusedImports.map { it.importPath.toString() }
        }
    }

    private fun check(imports: String, code: String, vararg unused: String) {
        val all = imports.split(' ').joinToString("\n") { "import " + it.replace(":", " as ") }
        assertEquals(unused.toList(), unused("package run\n\n$all\n\n$code\n"), code)
    }

    @Test fun whatNothingNamesIsUnused() = check("lib.Point lib.Other lib.free lib.shout lib.Tools.tool other.*", "fun f(p: Point) = p", "lib.Other", "lib.free", "lib.shout", "lib.Tools.tool", "other.*")

    @Test fun aConventionUsesItsFunction() {
        val none = "lib.plus lib.component1 lib.component2 lib.iterator lib.get lib.set lib.invoke lib.contains lib.compareTo lib.getValue lib.provideDelegate"
        check("lib.Point $none", "fun f(p: Point) = p", *none.split(' ').toTypedArray())
        check("lib.Point lib.plus lib.get", "fun f(p: Point) = p + p", "lib.get")
        check("lib.Point lib.plus", "fun f(p: Point) { var q = p; q += p }")
        // A part left out with `_` is asked for all the same.
        check("lib.Point lib.component1 lib.component2", "fun f(p: Point) { val (_, b) = p; println(b) }")
        check("lib.Point lib.component1 lib.component2", "fun f(p: List<Point>) = p.map { (a, b) -> a + b }")
        check("lib.Point lib.iterator", "fun f(p: Point) { for (i in p) println(i) }")
        check("lib.Point lib.get lib.set", "fun f(p: Point) { p[1] += 2 }")
        check("lib.Point lib.invoke", "fun f(p: Point) = p()")
        check("lib.Point lib.contains", "fun f(p: Point) = 1 !in p")
        check("lib.Point lib.compareTo", "fun f(p: Point) = p < p")
        check("lib.Point lib.getValue lib.provideDelegate", "val f by Point(1, 2)")
        check("lib.Point lib.*", "fun f(p: Point) = p + p")
        check("lib.Other lib.Tools.not", "fun f(o: Other) = !o")
    }

    @Test fun aNameUsesWhatItStandsFor() {
        check("lib.Point lib.meets", "fun f(p: Point) = p meets p")
        check("lib.shout lib.half lib.block", "fun f() = \"\".shout().half + \"\".block()")
        check("lib.shout lib.free", "val f = String::shout\nval g: () -> Int = ::free")
        check("lib.Marked lib.LIMIT", "@Marked(LIMIT) fun f() {}")
        check("lib.Action", "val f = Action { }")
        check("lib.Shape lib.Shape.Companion.make", "val f = Shape.EMPTY + make()")
        check("lib.Points lib.Same", "val f = Points()\nval g = Same()")
        check("lib.*", "val f = Points()")
        check("lib.*", "val g = Same()")
        check("lib.Colour.RED lib.Colour.GREEN", "val f = RED", "lib.Colour.GREEN")
        check("lib.Colour.*", "val f = RED")
        check("lib.Tools.long lib.Derived.inherited", "val f = \"\".long\nval g = inherited()")
        check("lib.Point:P lib.Other:O lib.plus:add", "fun f(p: P) = p.add(p)", "lib.Other as O")
        check("lib.free other.free", "val f = free(\"\") + free(1)")
        check("lib.free", "class A { val f = free() }\nfun g(free: Int) = free")
    }

    @Test fun anotherOfItsNameDoesNotUseIt() {
        check("lib.free lib.Point other.shout", "fun f(free: Int, p: lib.Point) = free + lib.free()\nclass A { fun shout() = 1 }\nval g = A().shout()", "lib.Point", "other.shout")
        check("lib.free lib.free", "val f = free()", "lib.free")
        check("lib.Point lib.*", "fun f(p: Point) = p", "lib.*")
        check("run.Mine run.* lib.Point:Point", "class Mine\nval f = Mine()", "run.Mine", "run.*", "lib.Point as Point")
    }

    /** Where `A` has the member on one platform alone, the others need the extension. */
    @Test fun codeOfSeveralPlatformsKeepsAnExtensionItHasAsAMember() {
        val text = "package run\n\nimport lib.Other\nimport other.shout\n\nclass A { fun shout() = 1 }\nval g = A().shout()\n"
        assertEquals(listOf("lib.Other", "other.shout"), unused(text))
        assertEquals(listOf("lib.Other"), unused(text, setOf(LanguageFeature.MultiPlatformProjects)))
    }

    @Test fun documentationUsesWhatItLinks() {
        check("lib.Point lib.Other lib.shout", "/** Of a [Point], or [the other][Other], not free. */\nfun f() {}", "lib.shout")
        check("lib.*", "/** See [Point.x]. */\nfun f() {}")
    }

    @Test fun codeWithErrorsKeepsWhatItMayUse() {
        check("lib.Point lib.plus lib.shout lib.Other", "fun f(p: Pont) = p + p.shout(", "lib.Point", "lib.Other")
        check("lib.shout lib.free lib.Other", "fun f() = nothing.shout() + free(\"\", 1)", "lib.Other")
        // One that names nothing is an error, not unused.
        check("lib.Nothing lib.Other", "fun f() {}", "lib.Other")
    }

    @Test fun aSuppressedFileIsLeft() = assertEquals(emptyList(), unused("@file:Suppress(\"UNUSED_IMPORT\")\n\nimport lib.Point\n"))

    @Test fun oneOrAllAreRemoved() {
        val text = "package run\n\nimport kotlin.math.§abs\nimport kotlin.math.max\nimport kotlin.math.min\n\nval f = max(1, 2)\n"
        IntentionRun.check(text, "Remove unused import", text.replace("import kotlin.math.§abs\n", ""))
        IntentionRun.check(text, "Remove all unused imports", "package run\n\nimport kotlin.math.max\n\nval f = max(1, 2)\n")
        IntentionRun.check(text.replace("max(1, 2)", "1"), "Remove all unused imports", "package run\n\nval f = 1\n")
        IntentionRun.check("import kotlin.math.§abs; import kotlin.math.max\nval f = max(1, 2)", "Remove unused import", "import kotlin.math.max\nval f = max(1, 2)")
        IntentionRun.notOffered("import kotlin.math.§max\nimport kotlin.math.abs\n\nval f = max(1, 2)", "Remove unused import")
        IntentionRun.notOffered("import kotlin.math.§abs\n\nval f = 1", "Remove all unused imports")
    }
}
