package ditto.ide.code.kotlin

import org.jetbrains.kotlin.com.intellij.psi.PsiErrorElement
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType
import java.nio.file.Path
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** What the interface editor writes to move, copy, wrap and take out an element is code the compiler takes. */
class InterfaceEditsCompileTest {
    private val hud = """
        package game

        import androidx.compose.foundation.layout.Column
        import androidx.compose.foundation.layout.Row
        import androidx.compose.runtime.Composable

        @Composable
        fun Label(text: String, content: @Composable () -> Unit = {}) {
            content()
        }

        @Composable
        fun Hud(open: Boolean, names: List<String>) {
            Column {
                // The title.
                Label("Shop") // first

                Row {
                    Label("a")
                    Label(
                        text = ${'"'}""
                            two
                              lines
                        ${'"'}"".trimIndent(),
                    )
                }
                Row { Label("b"); Label("c") }
                if (open) Label("open") else Label("shut")
                for (name in names) Label(name)
                Label("last")
            }
        }
    """.trimIndent() + "\n"

    private fun at(what: String) = hud.indexOf(what).also { check(it >= 0) { what } }

    // One analysis for each test, its libraries read once, as the IDE keeps one for a project.
    private val made = lazy {
        val wanted = Regex("""(kotlin-stdlib|runtime-desktop|ui-desktop|ui-graphics-desktop|ui-unit-desktop|ui-text-desktop|foundation-layout-desktop)-\d.*\.jar""")
        val libraries = System.getProperty("java.class.path").split(java.io.File.pathSeparator).map(Path::of)
            .filter { jar -> jar.fileName.toString().matches(wanted) }.map { it.toFile() }
        KotlinAnalysis(libraries)
    }
    private val analysis by made

    @AfterEach
    fun close() {
        if (made.isInitialized()) analysis.close()
    }

    /** The errors the compiler finds in [text], the HUD's code after an edit. */
    private fun errors(text: String): List<String> {
        return run {
            val resolved = analysis.analyse(KotlinAnalysis.Source("Hud.kt", text), emptyList()) ?: error("no tree")
            // What cannot be read as Kotlin at all, which the analysis does not list, and what it finds wrong in what can.
            val unread = resolved.file.collectDescendantsOfType<PsiErrorElement>().map { it.errorDescription }
            val wrong = resolved.diagnostics.filter { it.severity == org.jetbrains.kotlin.diagnostics.Severity.ERROR }.map { it.message }
            (unread + wrong).map { "$it in\n$text" }
        }
    }

    private fun checked(what: String, written: InterfaceEdits.Written?) {
        val text = KotlinIntentions.apply(hud, assertNotNull(written, what).change)
        assertEquals(emptyList(), errors(text), what)
    }

    @Test
    fun theCodeAsWrittenCompilesAndWhatIsBrokenDoesNot() {
        assertEquals(emptyList(), errors(hud))
        assert(errors(hud.replace("Label(\"last\")", "Label(\"last\"")).isNotEmpty()) { "a parenthesis left open" }
        assert(errors(hud.replace("        Label(\"last\")\n    }\n", "        Label(\"last\")\n")).isNotEmpty()) { "a brace left open" }
        assert(errors(hud.replace("Label(\"last\")", "Lable(\"last\")")).isNotEmpty()) { "a name nothing has" }
    }

    @Test
    fun whatEachEditWritesCompiles() {
        fun move(what: String, to: String, place: InterfaceEdits.Place, slot: InterfaceEdits.Slot? = null) =
            checked("$what ${place.name.lowercase()} $to", InterfaceEdits.move("Hud.kt", hud, at(what), what.length, at(to), to.length, place, slot))
        move("Label(\"Shop\")", "Label(\"last\")", InterfaceEdits.Place.AFTER)
        move("Label(\"last\")", "Label(\"Shop\")", InterfaceEdits.Place.BEFORE)
        move("Label(\"last\")", "Row {\n", InterfaceEdits.Place.INSIDE)
        move("Label(\"last\")", "Row { Label(\"b\")", InterfaceEdits.Place.INSIDE)
        move("Label(\"last\")", "Label(\"Shop\")", InterfaceEdits.Place.INSIDE, InterfaceEdits.Slot("content", last = true))
        move("Label(\n", "Label(\"last\")", InterfaceEdits.Place.AFTER)
        move("Label(\"c\")", "Label(\"b\")", InterfaceEdits.Place.BEFORE)
        move("Label(\"b\")", "Label(\"a\")", InterfaceEdits.Place.AFTER)
        // By the one thing a branch or a loop does: braces are given to hold both.
        move("Label(\"last\")", "Label(\"open\")", InterfaceEdits.Place.BEFORE)
        move("Label(\"last\")", "Label(\"shut\")", InterfaceEdits.Place.AFTER)
        move("Label(\"Shop\")", "Label(name)", InterfaceEdits.Place.BEFORE)
        for (what in listOf("Label(\"Shop\")", "Row {\n", "Label(\"b\")", "Label(\"c\")", "Label(\n", "Label(\"last\")")) {
            checked("without $what", InterfaceEdits.remove("Hud.kt", hud, at(what), what.length))
            checked("a label before $what", InterfaceEdits.insertBeside("Hud.kt", hud, at(what), what.length, true, "Label(\"new\")", emptyList()))
            checked("a label after $what", InterfaceEdits.insertBeside("Hud.kt", hud, at(what), what.length, false, "Label(\"new\")", emptyList()))
            checked("$what twice", InterfaceEdits.duplicate("Hud.kt", hud, at(what), what.length))
        }
        for (what in listOf("Label(\"open\")", "Label(\"shut\")", "Label(name)")) {
            checked("a label before $what", InterfaceEdits.insertBeside("Hud.kt", hud, at(what), what.length, true, "Label(\"new\")", emptyList()))
            checked("a label after $what", InterfaceEdits.insertBeside("Hud.kt", hud, at(what), what.length, false, "Label(\"new\")", emptyList()))
        }
        for (what in listOf("Label(\"Shop\")", "Row {\n", "Label(\"b\")", "Label(\"open\")", "Label(name)", "Label(\n")) {
            checked("$what in a Column", InterfaceEdits.wrap("Hud.kt", hud, at(what), what.length, "Column", emptyList()))
            checked("$what in a Box", InterfaceEdits.wrap("Hud.kt", hud, at(what), what.length, "Box", listOf("androidx.compose.foundation.layout.Box")))
        }
    }
}
