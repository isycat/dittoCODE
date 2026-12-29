package ditto.ide.code.kotlin

import java.nio.file.Path
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** Making a component of part of an interface: what is written, what the component is given, and what is refused. */
class InterfaceExtractTest {
    private val hud = """
        package game

        import androidx.compose.runtime.Composable

        @Composable
        fun Row(spacing: Int = 0, content: @Composable () -> Unit) = content()

        @Composable
        fun Text(text: String, size: Int = 12) {
        }

        interface CellScope {
            fun String.wide(): String
            val gap: Int
        }

        @Composable
        fun Cells(content: @Composable CellScope.() -> Unit) {
        }

        @Composable
        fun Table(names: List<String>) {
            Cells {
                Text("a".wide())
                Row(gap) {
                    Text(names.first().wide(), size = gap)
                }
                Text("plain")
                Text("gap", gap)
            }
        }

        @Composable
        fun CellScope.Headed() {
            Text("head".wide())
        }

        val TITLE = "Scores"

        object Sizes {
            val large = 30
        }

        class Hud(private val names: List<String>) {
            var goals = 0
            private fun label(name: String) = name.uppercase()

            @Composable
            fun Content(scale: Float) {
                val size = (12 * scale).toInt()
                Row(spacing = 4) {
                    Text(TITLE, Sizes.large)
                    for (name in names) {
                        Row {
                            Text(name, size)
                            Text("${'$'}goals", size = size + names.size)
                        }
                    }
                    Text(label("a"))
                }
            }
        }
    """.trimIndent() + "\n"

    /**
     * The HUD with the call written as [at] made a component named [name]; null where it is refused, with why in
     * [why]. Worked out as the editor does: the code before and the code it makes analysed by one analysis, which is
     * open while what it read is asked of.
     */
    private fun extracted(at: String, name: String, hud: String = this.hud, why: (String) -> Unit = {}): String? {
        val wanted = Regex("""(kotlin-stdlib|runtime-desktop|ui-desktop|ui-graphics-desktop|ui-unit-desktop|foundation-layout-desktop)-\d.*\.jar""")
        val libraries = System.getProperty("java.class.path").split(java.io.File.pathSeparator).map(Path::of)
            .filter { jar -> jar.fileName.toString().matches(wanted) }.map { it.toFile() }
        return SharedTestAnalysis.use(libraries) { analysis ->
            val before = analysis.analyse(KotlinAnalysis.Source("Hud.kt", hud)) ?: error("no tree")
            assertEquals(emptyList(), before.diagnostics.filter { it.severity == org.jetbrains.kotlin.diagnostics.Severity.ERROR }.map { it.message }, "the code as it stands builds")
            val written = assertNotNull(InterfaceExtract.extract(before, hud.indexOf(at).also { check(it >= 0) }, at.length, name))
            val text = KotlinChanges.apply(hud, written.change)
            val broken = InterfaceExtract.broken(before, analysis.analyse(KotlinAnalysis.Source("Hud.kt", text)) ?: error("no tree"))
            if (broken != null) {
                why(broken)
                null
            } else {
                assert(text.substring(written.at, written.at + written.length).startsWith("$name(")) { text.substring(written.at) }
                text
            }
        }
    }

    /** As [extracted], which must not be refused: where it is, the failure says why. */
    private fun made(at: String, name: String, hud: String = this.hud): String {
        var why = ""
        return assertNotNull(extracted(at, name, hud) { why = it }, "refused: $why")
    }

    @Test
    fun whatIsGivenAWeightInARowBecomesAComponentOfTheRowsScope() {
        val bar = """
            package game

            import androidx.compose.foundation.layout.Box
            import androidx.compose.foundation.layout.Row
            import androidx.compose.runtime.Composable
            import androidx.compose.ui.Alignment
            import androidx.compose.ui.Modifier

            @Composable
            fun Label(text: String, modifier: Modifier = Modifier) {
            }

            @Composable
            fun Bar(name: String) {
                Row {
                    Label(name, Modifier.weight(1f))
                    Box {
                        Label("end", Modifier.align(Alignment.Center))
                    }
                }
            }
        """.trimIndent() + "\n"
        // Compose's own: a weight is the row's to give, so the component is the row's scope's, which is imported.
        val wide = made("Label(name, Modifier.weight(1f))", "Wide", bar)
        assert("    Row {\n        Wide(name)\n" in wide) { wide }
        assert(wide.endsWith("@Composable\nfun RowScope.Wide(name: String) {\n    Label(name, Modifier.weight(1f))\n}\n")) { wide }
        assert("import androidx.compose.foundation.layout.Row\nimport androidx.compose.foundation.layout.RowScope\n" in wide) { wide }
        // The box with what is aligned in it brings its own scope: a plain component.
        val boxed = made("Box {\n            Label(\"end\", Modifier.align(Alignment.Center))\n        }", "End", bar)
        assert(boxed.endsWith("@Composable\nfun End() {\n    Box {\n        Label(\"end\", Modifier.align(Alignment.Center))\n    }\n}\n")) { boxed }
        // What is aligned alone is the box's scope's.
        val centred = made("Label(\"end\", Modifier.align(Alignment.Center))", "Centred", bar)
        assert(centred.endsWith("@Composable\nfun BoxScope.Centred() {\n    Label(\"end\", Modifier.align(Alignment.Center))\n}\n")) { centred }
    }

    @Test
    fun aCallBecomesAComponentGivenWhatItReadOfItsSurroundings() {
        val inner = "Row {\n                    Text(name, size)\n                    Text(\"\$goals\", size = size + names.size)\n                }"
        val text = assertNotNull(extracted(inner, "Player"))
        assert("            for (name in names) {\n                Player(name, size, goals, names)\n            }\n" in text) { text }
        assert(
            text.endsWith(
                "            Text(label(\"a\"))\n        }\n    }\n}\n\n@Composable\nfun Player(name: String, size: Int, goals: Int, names: List<String>) {\n" +
                    "    Row {\n        Text(name, size)\n        Text(\"\$goals\", size = size + names.size)\n    }\n}\n",
            ),
        ) { text }
        assertEquals(hud.substringBefore("class Hud"), text.substringBefore("class Hud"), "nothing above it moved, and nothing was imported again")
    }

    @Test
    fun severalWrittenOneAfterAnotherBecomeOneComponent() {
        val two = "Text(name, size)\n                    Text(\"\$goals\", size = size + names.size)"
        val text = made(two, "Scores")
        assert("                Row {\n                    Scores(name, size, goals, names)\n                }\n" in text) { text }
        assert(text.endsWith("@Composable\nfun Scores(name: String, size: Int, goals: Int, names: List<String>) {\n    Text(name, size)\n    Text(\"\$goals\", size = size + names.size)\n}\n")) { text }
        // With a loop between them, and what the loop reads.
        val three = hud.substring(hud.indexOf("Text(TITLE, Sizes.large)"), hud.indexOf("Text(label(\"a\"))")).trimEnd()
        val top = made(three, "Players")
        assert("        Row(spacing = 4) {\n            Players(names, size, goals)\n            Text(label(\"a\"))\n        }\n" in top) { top }
        assert("@Composable\nfun Players(names: List<String>, size: Int, goals: Int) {\n    Text(TITLE, Sizes.large)\n    for (name in names) {\n        Row {\n" in top) { top }
    }

    @Test
    fun whatTheFileOrAnObjectHoldsIsReadWhereItIsAndNotGiven() {
        val text = assertNotNull(extracted("Text(TITLE, Sizes.large)", "Title"))
        assert("            Title()\n" in text) { text }
        assert(text.endsWith("@Composable\nfun Title() {\n    Text(TITLE, Sizes.large)\n}\n")) { text }
    }

    @Test
    fun whatUsesTheScopeOfTheLayoutItStandsInBecomesAComponentOfThatScope() {
        // A function of the scope's, called on something: the component is the scope's own, and is called where the scope is.
        val cell = made("Text(\"a\".wide())", "Cell")
        assert("    Cells {\n        Cell()\n" in cell) { cell }
        assert("\n}\n\n@Composable\nfun CellScope.Cell() {\n    Text(\"a\".wide())\n}\n\n@Composable\nfun CellScope.Headed()" in cell) { cell }
        // A value of the scope's read by name, in what a layout inside it holds too, with what else it reads given.
        val row = "Row(gap) {\n            Text(names.first().wide(), size = gap)\n        }"
        val gapped = made(row, "Gapped")
        assert("        Gapped(names)\n" in gapped) { gapped }
        assert("@Composable\nfun CellScope.Gapped(names: List<String>) {\n    Row(gap) {\n        Text(names.first().wide(), size = gap)\n    }\n}\n" in gapped) { gapped }
        // What uses nothing of the scope is a plain component, though it stands in it.
        val plain = made("Text(\"plain\")", "Plain")
        assert("@Composable\nfun Plain() {\n    Text(\"plain\")\n}\n" in plain) { plain }
        // A value of the scope's that is only read is given like any other, and the component is a plain one.
        val sized = made("Text(\"gap\", gap)", "Sized")
        assert("        Sized(gap)\n" in sized) { sized }
        assert("@Composable\nfun Sized(gap: Int) {\n    Text(\"gap\", gap)\n}\n" in sized) { sized }
        // The layout whole brings its scope with it.
        val all = "Cells {\n        Text(\"a\".wide())\n        Row(gap) {\n            Text(names.first().wide(), size = gap)\n        }\n        Text(\"plain\")\n        Text(\"gap\", gap)\n    }"
        val whole = made(all, "All")
        assert("@Composable\nfun All(names: List<String>) {\n    Cells {\n" in whole) { whole }
        // In a function that is itself a scope's, the scope is that function's.
        val headed = made("Text(\"head\".wide())", "Head")
        assert("fun CellScope.Headed() {\n    Head()\n}\n\n@Composable\nfun CellScope.Head() {\n    Text(\"head\".wide())\n}\n" in headed) { headed }
    }

    @Test
    fun whatOnlyItsSurroundingsCanDoIsRefusedAndSaysWhy() {
        var why = ""
        assertNull(extracted("Text(label(\"a\"))", "Label") { why = it }, "it calls its class's own function")
        assert("label" in why) { why }
    }
}
