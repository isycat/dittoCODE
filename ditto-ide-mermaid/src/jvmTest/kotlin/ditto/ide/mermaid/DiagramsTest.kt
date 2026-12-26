package ditto.ide.mermaid

import ditto.ide.code.Themes
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Surface
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.nameWithoutExtension
import kotlin.io.path.readText
import kotlin.io.path.toPath
import kotlin.io.path.writeBytes
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** Mermaid's diagrams drawn: every kind, on a dark page and a light one, and what is said where a text is none. */
class DiagramsTest {
    private fun drawn(text: String, look: DiagramLook = DARK): SvgPicture = when (val diagram = runBlocking { Diagrams.of(text, look) }) {
        is Diagram.Drawn -> diagram.picture
        is Diagram.Failed -> error("line ${diagram.line}: ${diagram.message}\n$text")
    }

    private fun image(picture: SvgPicture, page: Int): Image = Surface.makeRasterN32Premul(picture.width.toInt(), picture.height.toInt()).use { surface ->
        surface.canvas.clear(page)
        surface.canvas.drawPicture(picture.picture)
        surface.makeImageSnapshot()
    }

    private fun pixels(picture: SvgPicture, page: Int): Bitmap = Bitmap.makeFromImage(image(picture, page))

    @Test
    fun everyKindOfDiagramDraws() {
        val captures = System.getProperty("ditto.ide.captures")?.let { Path.of(it).createDirectories() }
        val kinds = checkNotNull(javaClass.getResource("/diagrams")).toURI().toPath().listDirectoryEntries("*.mmd")
        assertEquals(22, kinds.size)
        for (kind in kinds) for (look in listOf(DARK, LIGHT)) {
            val picture = drawn(kind.readText(), look)
            val page = look.background
            captures?.resolve("${kind.nameWithoutExtension}-${if (look.dark) "dark" else "light"}.png")?.writeBytes(image(picture, page).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            val bitmap = pixels(picture, page)
            val inked = (0 until bitmap.height step 2).sumOf { y -> (0 until bitmap.width step 2).count { x -> bitmap.getColor(x, y) != page } }
            assertTrue(inked > 200, "${kind.nameWithoutExtension} has $inked points drawn")
        }
    }

    @Test
    fun aBoxStandsWhereMermaidPutItInItsColours() {
        val picture = drawn("flowchart LR\nA[ ]\nstyle A fill:#ff0000,stroke:#00ff00,stroke-width:4px\n")
        val bitmap = pixels(picture, DARK.background)
        val middle = bitmap.height / 2
        assertEquals(0xFFFF0000.toInt(), bitmap.getColor(bitmap.width / 2, middle))
        val row = (0 until bitmap.width).map { bitmap.getColor(it, middle) }
        val border = row.indexOf(0xFF00FF00.toInt())
        assertTrue(border > 0, "its line is drawn")
        assertEquals(3, (border until border + 4).count { row[it] == 0xFF00FF00.toInt() }.coerceAtMost(3), "4 px wide")
        assertEquals(DARK.background, bitmap.getColor(2, 2), "the page shows round it")
    }

    @Test
    fun aDiagramWearsItsThemesColours() {
        for (look in listOf(DARK, LIGHT)) {
            val bitmap = pixels(drawn("flowchart LR\nA[ ]\n", look), look.background)
            val box = bitmap.getColor(bitmap.width / 2, bitmap.height / 2)
            for (shift in listOf(16, 8, 0)) {
                fun part(colour: Int) = colour shr shift and 0xFF
                assertEquals(part(look.background) + (part(look.foreground) - part(look.background)) * 0.07, part(box).toDouble(), 1.0, "a box is the text's colour, thin, on the page")
            }
        }
    }

    @Test
    fun aTextThatIsNoDiagramSaysWhyAndWhere() {
        val failed = assertIs<Diagram.Failed>(runBlocking { Diagrams.of("flowchart LR\n  A[one] --> -->\n", DARK) })
        assertEquals(2, failed.line)
        assertTrue("node" in failed.message, failed.message)
        assertIs<Diagram.Failed>(runBlocking { Diagrams.of("hello", DARK) })
        // The next draws all the same.
        drawn("flowchart LR\nA-->B\n")
    }

    @Test
    fun aLinkIsWhereItsNodeStands() {
        val picture = drawn("flowchart LR\nA --> B\nclick B \"https://example.com\"\n")
        assertEquals(setOf("https://example.com"), picture.links.map { it.target }.toSet())
        val node = picture.links.first().area
        assertTrue(node.left > picture.width / 2 && node.right <= picture.width && node.width > 50, "$node of ${picture.width}")
    }

    @Test
    fun whatIsDrawnIsKept() {
        val text = "pie\n\"a\" : 1\n\"b\" : 2\n"
        val first = drawn(text)
        assertSame(first, assertIs<Diagram.Drawn>(Diagrams.ready(text, DARK)).picture)
        assertEquals(null, Diagrams.ready(text, LIGHT), "each theme's own")
    }

    @Test
    fun coloursAreReadAsCssWritesThem() {
        val red = 0xFFFF0000.toInt()
        for (text in listOf("red", "#f00", "#FF0000", "#ff0000ff", "rgb(255,0,0)", "rgb(255 0 0 / 1)", "rgba(100%, 0%, 0%, 100%)", "hsl(0, 100%, 50%)")) assertEquals(red, CssColours.parse(text), text)
        assertEquals(0x80FF0000.toInt(), CssColours.parse("rgb(255 0 0 / 0.5)"))
        assertEquals(0xFF708090.toInt(), CssColours.parse("SlateGrey"))
        assertEquals(0xFF336699.toInt(), CssColours.parse("hsl(210, 50%, 40%)"))
        for (none in listOf("none", "transparent", "nothing", "#12345")) assertEquals(null, CssColours.parse(none), none)
    }

    private companion object {
        val DARK = DiagramLook.of(Themes.DITTO_DARK)
        val LIGHT = DiagramLook(
            dark = false, background = 0xFFFFFFFF.toInt(), foreground = 0xFF1F2328.toInt(), error = 0xFFCF222E.toInt(),
            accents = listOf(0xFF8250DF, 0xFF0550AE, 0xFF116329, 0xFF953800, 0xFFCF222E).map { it.toInt() },
        )
    }
}
