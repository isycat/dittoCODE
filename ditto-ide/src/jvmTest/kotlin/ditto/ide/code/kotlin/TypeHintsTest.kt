package ditto.ide.code.kotlin

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

/** Type hints (IDE-121): a `val` or `var` with no type written shows its type after its name, as `‹: Int›`. */
class TypeHintsTest {
    private fun libraries() = System.getProperty("java.class.path").split(java.io.File.pathSeparator).map(java.nio.file.Path::of)
        .filter { it.fileName.toString().matches(Regex("""kotlin-stdlib-\d.*\.jar""")) }.map { it.toFile() }

    /** [text] with each type hint written in after its name. */
    private fun hinted(text: String): String = SharedTestAnalysis.use(libraries()) { analysis ->
        val resolved = analysis.analyse(KotlinAnalysis.Source("Types.kt", text), emptyList()) ?: error("no tree")
        val out = StringBuilder(text)
        for (hint in KotlinParameterHints.types(resolved).sortedByDescending { it.offset }) out.insert(hint.offset, "‹${hint.text}›")
        out.toString()
    }

    private val declarations = "package game\n\nclass Point(val x: Int, val y: Int)\n\n"

    @Test fun aComputedValueShowsItsTypeAConstructorCallOrALiteralDoNot() = assertEquals(
        declarations + "val origin = Point(0, 0)\nval count = 5\nval name = \"game\"\n\nfun f(list: List<Point>) {\n    val n‹: Int› = list.size\n    var p = Point(1, 2)\n    val firsts‹: List<Int>› = list.map { it.x }\n    val typed: Int = 1\n}\n",
        hinted(declarations + "val origin = Point(0, 0)\nval count = 5\nval name = \"game\"\n\nfun f(list: List<Point>) {\n    val n = list.size\n    var p = Point(1, 2)\n    val firsts = list.map { it.x }\n    val typed: Int = 1\n}\n"),
    )

    @Test fun aTopLevelPropertyShowsItsTypeAndAnUntypeableOneNone() = assertEquals(
        "val pair‹: Pair<Int, String>› = 1 to \"a\"\nval broken = missing()\n",
        hinted("val pair = 1 to \"a\"\nval broken = missing()\n"),
    )
}
