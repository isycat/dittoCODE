package ditto.ide.mermaid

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
    private fun drawn(text: String, dark: Boolean = true): SvgPicture = when (val diagram = runBlocking { Diagrams.of(text, dark) }) {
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
        for (kind in kinds) for (dark in listOf(true, false)) {
            val picture = drawn(kind.readText(), dark)
            val page = if (dark) DARK else LIGHT
            captures?.resolve("${kind.nameWithoutExtension}-${if (dark) "dark" else "light"}.png")?.writeBytes(image(picture, page).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            val bitmap = pixels(picture, page)
            val inked = (0 until bitmap.height step 2).sumOf { y -> (0 until bitmap.width step 2).count { x -> bitmap.getColor(x, y) != page } }
            assertTrue(inked > 200, "${kind.nameWithoutExtension} has $inked points drawn")
        }
    }

    @Test
    fun aBoxStandsWhereMermaidPutItInItsColours() {
        val picture = drawn("flowchart LR\nA[ ]\nstyle A fill:#ff0000,stroke:#00ff00,stroke-width:4px\n")
        val bitmap = pixels(picture, DARK)
        val middle = bitmap.height / 2
        assertEquals(0xFFFF0000.toInt(), bitmap.getColor(bitmap.width / 2, middle))
        val row = (0 until bitmap.width).map { bitmap.getColor(it, middle) }
        val border = row.indexOf(0xFF00FF00.toInt())
        assertTrue(border > 0, "its line is drawn")
        assertEquals(3, (border until border + 4).count { row[it] == 0xFF00FF00.toInt() }.coerceAtMost(3), "4 px wide")
        assertEquals(DARK, bitmap.getColor(2, 2), "the page shows round it")
    }

    @Test
    fun aTextThatIsNoDiagramSaysWhyAndWhere() {
        val failed = assertIs<Diagram.Failed>(runBlocking { Diagrams.of("flowchart LR\n  A[one] --> -->\n", true) })
        assertEquals(2, failed.line)
        assertTrue("node" in failed.message, failed.message)
        assertIs<Diagram.Failed>(runBlocking { Diagrams.of("hello", true) })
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
        assertSame(first, assertIs<Diagram.Drawn>(Diagrams.ready(text, true)).picture)
        assertEquals(null, Diagrams.ready(text, false), "each page's own")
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
        val DARK = 0xFF0D1117.toInt()
        val LIGHT = 0xFFFFFFFF.toInt()
    }
}
