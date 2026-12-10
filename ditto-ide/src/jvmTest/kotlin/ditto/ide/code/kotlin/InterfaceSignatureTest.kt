package ditto.ide.code.kotlin

import java.nio.file.Path
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** What a call can be given, read from the function the compiler resolved it to: the game's own or a library's. */
class InterfaceSignatureTest {
    private val parts = """
        package game

        import androidx.compose.runtime.Composable
        import androidx.compose.ui.graphics.Color
        import androidx.compose.ui.text.style.TextAlign
        import androidx.compose.ui.unit.Dp
        import androidx.compose.ui.unit.dp

        enum class Tone { Calm, Loud }

        typealias Paint = Color

        @Composable
        fun Badge(
            label: String,
            tone: Tone = Tone.Calm,
            colour: Paint = Color.White,
            align: TextAlign? = null,
            padding: Dp = 4.dp,
            shown: Boolean = true,
            content: @Composable () -> Unit = {},
        ) {
        }

        @Composable
        fun Badge(count: Int) {
        }
    """.trimIndent() + "\n"

    private val hud = """
        package game

        import androidx.compose.foundation.layout.Row
        import androidx.compose.runtime.Composable

        @Composable
        fun Hud() {
            Row {
                Badge("Goals")
                Badge(3)
            }
        }
    """.trimIndent() + "\n"

    // One analysis for each test, its libraries read once, as the IDE keeps one for a project.
    private val made = lazy {
        val wanted = Regex("""(kotlin-stdlib|runtime-desktop|ui-desktop|ui-graphics-desktop|ui-unit-desktop|ui-text-desktop|ui-geometry-desktop|foundation-layout-desktop)-\d.*\.jar""")
        val libraries = System.getProperty("java.class.path").split(java.io.File.pathSeparator).map(Path::of)
            .filter { jar -> jar.fileName.toString().matches(wanted) }.map { it.toFile() }
        KotlinAnalysis(libraries)
    }
    private val analysis by made

    @AfterEach
    fun close() {
        if (made.isInitialized()) analysis.close()
    }

    /** [code], analysed with the parts as a game's module is, with no error in it. */
    private fun <T> analysed(code: String, read: (KotlinAnalysis.Resolved) -> T): T {
        return run {
            val resolved = analysis.analyse(KotlinAnalysis.Source("Hud.kt", code), listOf(KotlinAnalysis.Source("Parts.kt", parts))) ?: error("no tree")
            assertEquals(emptyList(), resolved.diagnostics.filter { it.severity == org.jetbrains.kotlin.diagnostics.Severity.ERROR }.map { it.message })
            read(resolved)
        }
    }

    private fun parameters(at: String): List<InterfaceSignature.Parameter>? =
        analysed(hud) { InterfaceSignature.parameters(it, hud.indexOf(at).also { found -> check(found >= 0) }, at.length) }

    private val screen = """
        package game

        import androidx.compose.foundation.layout.Row
        import androidx.compose.runtime.Composable

        open class Titled {
            var title: String = ""
        }

        class Other {
            var lives: Int = 0
        }

        class Held<T>(private var value: T) {
            operator fun provideDelegate(owner: Any?, property: kotlin.reflect.KProperty<*>): Held<T> = this
            operator fun getValue(owner: Any?, property: kotlin.reflect.KProperty<*>): T = value
            operator fun setValue(owner: Any?, property: kotlin.reflect.KProperty<*>, now: T) {
                value = now
            }
        }

        class Screen : Titled() {
            var lives: Int = 3
            var portrait: String = ""
            val other = Other()
            var caption by Held("")

            @Composable
            fun Content() {
                val portrait = 4
                Badge("${'$'}title: ${'$'}lives", content = { Badge(lives) })
                Badge(label = this.title + other.lives)
                Badge(portrait)
                Row { Badge(lives + 1) }
                Badge(caption.trim())
            }
        }

        @Composable
        fun Loose(lives: Int) {
            Badge(lives - 1)
        }
    """.trimIndent() + "\n"

    private fun reads(at: String): InterfaceSignature.Reads? =
        analysed(screen) { InterfaceSignature.reads(it, screen.indexOf(at).also { found -> check(found >= 0) }, at.length) }

    @Test
    fun whatACallsArgumentsReadOfTheClassTheyAreWrittenInIsToldByArgument() {
        // Its own and what it derives, in a template as anywhere; what a lambda reads is not what the call is given.
        val templated = assertNotNull(reads("Badge(\"${'$'}title: ${'$'}lives\", content = { Badge(lives) })"))
        assertEquals("game.Screen", templated.owner)
        assertEquals(listOf(listOf("title", "lives"), emptyList()), templated.properties)
        // Of `this` it is the class's; of something else it is that thing's, which is itself what is read.
        assertEquals(listOf(listOf("title", "other")), assertNotNull(reads("Badge(label = this.title + other.lives)")).properties)
        // A local of a property's name is not the property.
        assertEquals(listOf(emptyList()), assertNotNull(reads("Badge(portrait)")).properties)
        // Inside another element's content it is still the class's.
        assertEquals(listOf(listOf("lives")), assertNotNull(reads("Badge(lives + 1)")).properties)
        // One held by a delegate that is told its property, as an engine component's are, read through a call on it.
        assertEquals(listOf(listOf("caption")), assertNotNull(reads("Badge(caption.trim())")).properties)
        // Written in no class, a call reads no class's properties.
        assertNull(reads("Badge(lives - 1)"))
    }

    private val chained = """
        package game

        import androidx.compose.foundation.layout.Arrangement
        import androidx.compose.foundation.layout.PaddingValues
        import androidx.compose.foundation.layout.Row
        import androidx.compose.foundation.layout.fillMaxWidth
        import androidx.compose.foundation.layout.padding
        import androidx.compose.runtime.Composable
        import androidx.compose.ui.Alignment
        import androidx.compose.ui.Modifier
        import androidx.compose.ui.draw.alpha
        import androidx.compose.ui.graphics.Brush
        import androidx.compose.ui.graphics.Color
        import androidx.compose.ui.unit.DpOffset
        import androidx.compose.ui.unit.dp

        @Composable
        fun Plate(room: PaddingValues, paint: Brush? = null, moved: DpOffset = DpOffset.Zero) {
        }

        @Composable
        fun Hud(name: String) {
            Row(Modifier.padding(horizontal = 4.dp).fillMaxWidth()
                .alpha(0.5f), verticalAlignment = Alignment.Top) {
                Badge(name.trim().uppercase())
            }
            Row(Modifier) { }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Plate(PaddingValues(horizontal = 4.dp), Brush.linearGradient(listOf(Color.Red, Color(0xFF00FF00))), DpOffset(1.dp, 2.dp))
            }
        }
    """.trimIndent() + "\n"

    @Test
    fun theCallsOfAChainACallIsGivenAreEachResolvedToWhatTheyCanBeGiven() {
        fun links(at: String) = analysed(chained) { resolved ->
            val start = chained.indexOf(at).also { found -> check(found >= 0) }
            InterfaceSignature.links(resolved, start, chained.indexOf(") {", start) + 1 - start)
                .mapValues { (_, chain) -> chain.map { link -> link.name + link.parameters?.joinToString(", ", "(", ")") { "${it.name}: ${it.type}${if (it.optional) "?" else ""}" } } }
        }
        // The overload called, of each: `padding` has four, and the names given say which.
        assertEquals(mapOf(0 to listOf("padding(horizontal: Dp?, vertical: Dp?)", "fillMaxWidth(fraction: Float?)", "alpha(alpha: Float)")), links("Row(Modifier.padding"))
        assertEquals(mapOf(0 to listOf("trim()", "uppercase()")), links("Badge(name.trim()"), "any argument chained on a name")
        assertEquals(emptyMap(), links("Row(Modifier)"), "a name alone is no chain")
    }

    @Test
    fun theCallsAnArgumentIsWrittenAsAreResolvedAndThoseTheyAreGivenInTurn() {
        fun said(links: Map<Int, List<InterfaceSignature.Linked>>): String = links.toSortedMap().entries.joinToString("; ") { (index, chain) ->
            "$index " + chain.joinToString(".") { link ->
                link.name + (link.parameters?.joinToString(", ", "(", ")") { "${it.name}: ${it.type}${if (it.optional) "?" else ""}" } ?: "(…)") +
                    if (link.links.isEmpty()) "" else " {" + said(link.links) + "}"
            }
        }
        // The values of a call that takes any number of them are items, named by their places.
        analysed(chained) { resolved ->
            val start = chained.indexOf("Plate(PaddingValues")
            val listed = InterfaceSignature.links(resolved, start, chained.indexOf("2.dp))", start) + 6 - start).getValue(1).single().links.getValue(0).single()
            assertEquals("listOf", listed.name)
            assertEquals(listOf(true, true), listed.parameters?.map { it.item })
            assertEquals(listOf("androidx.compose.ui.graphics.Color", "androidx.compose.ui.graphics.Color"), listed.parameters?.map { it.qualified }, "of the type each value written is")
            assert("Color.Red" in listed.parameters!![0].choices) { listed.parameters!![0].choices.toString() }
        }
        fun links(at: String, end: String) = analysed(chained) { resolved ->
            val start = chained.indexOf(at).also { found -> check(found >= 0) }
            said(InterfaceSignature.links(resolved, start, chained.indexOf(end, start) + end.length - start))
        }
        // A call of a name: what `Arrangement`'s function can be given.
        assertEquals("0 spacedBy(space: Dp)", links("Row(horizontalArrangement", "4.dp))"))
        // A function's call, a call given calls in turn (one that takes any number of values is given them by place), and a constructor's.
        assertEquals(
            "0 PaddingValues(horizontal: Dp?, vertical: Dp?); " +
                "1 linearGradient(colors: List<Color>, start: Offset?, end: Offset?, tileMode: TileMode?) {0 listOf(1: Color?, 2: Color?) {1 Color(color: Long)}}; " +
                "2 DpOffset(x: Dp, y: Dp)",
            links("Plate(PaddingValues", "2.dp))"),
        )
    }

    @Test
    fun aGameComponentsParametersAreThoseOfTheOverloadCalled() {
        val badge = assertNotNull(parameters("Badge(\"Goals\")"))
        assertEquals(listOf("label", "tone", "colour", "align", "padding", "shown", "content"), badge.map { it.name })
        assertEquals(listOf("String", "Tone", "Paint", "TextAlign?", "Dp", "Boolean", "@Composable () -> Unit"), badge.map { it.type })
        assertEquals(
            listOf("kotlin.String", "game.Tone", "androidx.compose.ui.graphics.Color", "androidx.compose.ui.text.style.TextAlign", "androidx.compose.ui.unit.Dp", "kotlin.Boolean", "kotlin.Function0"),
            badge.map { it.qualified },
        )
        assertEquals(listOf(false, true, true, true, true, true, true), badge.map { it.optional })
        assertEquals(listOf(null, "Tone.Calm", "Color.White", "null", "4.dp", "true", "{}"), badge.map { it.default })
        assertEquals(listOf(false, false, false, false, false, false, true), badge.map { it.content })

        val counted = assertNotNull(parameters("Badge(3)"))
        assertEquals(listOf("count"), counted.map { it.name })
        assertEquals("kotlin.Int", counted.single().qualified)
    }

    @Test
    fun aTypesOwnValuesAreOfferedAsTheCodeWritesThem() {
        val badge = assertNotNull(parameters("Badge(\"Goals\")")).associateBy { it.name }
        assertEquals(listOf("Tone.Calm", "Tone.Loud"), badge.getValue("tone").choices)
        assertEquals(setOf("TextAlign.Left", "TextAlign.Right", "TextAlign.Center", "TextAlign.Justify", "TextAlign.Start", "TextAlign.End", "TextAlign.Unspecified"), badge.getValue("align").choices.toSet())
        assert("Color.Red" in badge.getValue("colour").choices && "Color.Transparent" in badge.getValue("colour").choices) { badge.getValue("colour").choices.toString() }
        assertEquals(emptyList(), badge.getValue("label").choices)
        assertEquals(emptyList(), badge.getValue("shown").choices)
        assertEquals(emptyList(), badge.getValue("content").choices)
    }

    @Test
    fun aLibrarysElementSaysWhatItTakesWithWhatItsTypesName() {
        val row = assertNotNull(parameters("Row {\n        Badge(\"Goals\")\n        Badge(3)\n    }")).associateBy { it.name }
        assertEquals(listOf("modifier", "horizontalArrangement", "verticalAlignment", "content"), row.keys.toList())
        assertEquals("Arrangement.Horizontal", row.getValue("horizontalArrangement").type)
        // What an object holds of a type declared inside it, a narrower type's values among them.
        val arrangements = row.getValue("horizontalArrangement").choices
        assert(listOf("Arrangement.Start", "Arrangement.End", "Arrangement.Center", "Arrangement.SpaceBetween").all { it in arrangements }) { arrangements.toString() }
        assert("Arrangement.Top" !in arrangements) { arrangements.toString() }
        val alignments = row.getValue("verticalAlignment").choices
        assertEquals(setOf("Alignment.Top", "Alignment.CenterVertically", "Alignment.Bottom"), alignments.toSet())
        val content = row.getValue("content")
        assert(content.content && !content.optional) { content.type }
        assertEquals("@Composable RowScope.() -> Unit", content.type)
        assertNull(content.default)
    }
}
