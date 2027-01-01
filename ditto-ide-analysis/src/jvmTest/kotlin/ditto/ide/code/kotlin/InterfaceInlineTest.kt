package ditto.ide.code.kotlin

import java.nio.file.Path
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** Putting a component back where it is called: what is written for its parameters, its content, and what is refused. */
class InterfaceInlineTest {
    private val parts = """
        package game

        import androidx.compose.runtime.Composable
        import kotlin.math.max

        @Composable
        fun Row(spacing: Int = 0, content: @Composable () -> Unit) = content()

        @Composable
        fun Text(text: String, size: Int = 12) {
        }

        @Composable
        fun Counter(label: String, count: Int, size: Int = 12) {
            Row(spacing = 4) {
                Text("${'$'}label:", size)
                Text("${'$'}count", max(size, 10))
            }
        }

        @Composable
        fun Twice(count: Int) {
            Text("${'$'}count")
            Text("${'$'}{count + 1}")
        }

        @Composable
        fun Card(title: String, content: @Composable () -> Unit) {
            Text(title, 20)
            Row {
                content()
            }
        }

        @Composable
        fun Framed(content: @Composable () -> Unit) {
            Row(content = content)
        }

        @Composable
        fun Early(count: Int) {
            if (count < 0) return
            Text("${'$'}count")
        }

        interface CellScope {
            fun String.wide(): String
        }

        @Composable
        fun Cells(content: @Composable CellScope.() -> Unit) {
        }

        @Composable
        fun CellScope.Cell(label: String) {
            Text(label.wide())
        }
    """.trimIndent() + "\n"

    private val hud = """
        package game

        import androidx.compose.runtime.Composable

        class Hud {
            var goals = 0

            @Composable
            fun Content() {
                Row {
                    Counter("Goals", goals)
                    Counter(label = "Lives", count = goals * 2, size = 14)
                    Twice(goals)
                    Twice(goals + 1)
                }
                Card("Scores") {
                    Text("a")
                    Text("b")
                }
                Framed {
                    Text("c")
                }
                Early(goals)
                Cells {
                    Cell("wide")
                }
            }

            @Composable
            fun Other() {
                val count = 3
                Twice(count + 1)
            }
        }
    """.trimIndent() + "\n"

    /** The HUD with the call written as [at] inlined; null where it is refused, with why in [why]. */
    private fun inlined(at: String, why: (String) -> Unit = {}): String? {
        val libraries = System.getProperty("java.class.path").split(java.io.File.pathSeparator).map(Path::of)
            .filter { jar -> jar.fileName.toString().matches(Regex("""kotlin-stdlib-\d.*\.jar""")) || jar.fileName.toString().matches(Regex("""runtime-desktop-.*\.jar""")) }.map { it.toFile() }
        // The component's own file is read as the call is put back, so the analysis lasts until that is done.
        return SharedTestAnalysis.use(libraries) { analysis ->
            fun analysed(text: String) = analysis.analyse(KotlinAnalysis.Source("Hud.kt", text), listOf(KotlinAnalysis.Source("Parts.kt", parts))) ?: error("no tree")
            val before = analysed(hud)
            assertNull(InterfaceExtract.broken(before, before))
            val made = InterfaceInline.inline(before, hud.indexOf(at).also { check(it >= 0) }, at.length)
            val written = made.written
            if (written == null) {
                why(assertNotNull(made.why))
                null
            } else {
                val text = KotlinChanges.apply(hud, written.change)
                assertNull(InterfaceExtract.broken(before, analysed(text)), text)
                text
            }
        }
    }

    @Test
    fun aCallGivesWayToWhatTheComponentDoesWithWhatItWasGiven() {
        val text = assertNotNull(inlined("Counter(\"Goals\", goals)"))
        assert(
            "        Row {\n            Row(spacing = 4) {\n                Text(\"Goals:\", 12)\n                Text(\"\$goals\", max(12, 10))\n            }\n            Counter(label = \"Lives\"" in text,
        ) { text }
        assert("import androidx.compose.runtime.Composable\nimport kotlin.math.max\n" in text) { text }

        val named = assertNotNull(inlined("Counter(label = \"Lives\", count = goals * 2, size = 14)"))
        assert("            Row(spacing = 4) {\n                Text(\"Lives:\", 14)\n                Text(\"\${goals * 2}\", max(14, 10))\n            }\n            Twice(goals)" in named) { named }
    }

    @Test
    fun aComponentOfALayoutsScopeIsPutBackWhereThatScopeIs() {
        val text = assertNotNull(inlined("Cell(\"wide\")"))
        assert("        Cells {\n            Text(\"wide\".wide())\n        }\n" in text) { text }
    }

    @Test
    fun whatIsReadMoreThanOnceIsWrittenAsItIsOrWorkedOutOnce() {
        val simple = assertNotNull(inlined("Twice(goals)"))
        assert("            Text(\"\$goals\")\n            Text(\"\${goals + 1}\")\n            Twice(goals + 1)" in simple) { simple }
        val once = assertNotNull(inlined("Twice(goals + 1)"))
        assert("            val count = goals + 1\n            Text(\"\$count\")\n            Text(\"\${count + 1}\")\n        }" in once) { once }
        var why = ""
        assertNull(inlined("Twice(count + 1)") { why = it }, "the name it would be worked out under is taken")
        assertEquals("Twice reads its count more than once, and the name count is taken here", why)
    }

    @Test
    fun contentInBracesStandsWhereTheComponentCalledItOrHandedItOn() {
        val card = assertNotNull(inlined("Card(\"Scores\") {\n            Text(\"a\")\n            Text(\"b\")\n        }"))
        assert("        }\n        Text(\"Scores\", 20)\n        Row {\n            Text(\"a\")\n            Text(\"b\")\n        }\n        Framed {" in card) { card }
        val framed = assertNotNull(inlined("Framed {\n            Text(\"c\")\n        }"))
        assert("        Row(content = {\n            Text(\"c\")\n        })\n        Early(goals)" in framed) { framed }
    }

    @Test
    fun whatCannotStandThereIsRefusedAndSaysWhy() {
        var why = ""
        assertNull(inlined("Early(goals)") { why = it })
        assertEquals("Early returns from its middle", why)
        assertNull(inlined("Text(\"a\")") { why = it })
        assertEquals("Text does nothing", why)
    }
}
