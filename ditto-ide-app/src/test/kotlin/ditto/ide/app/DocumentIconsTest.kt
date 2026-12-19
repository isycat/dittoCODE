package ditto.ide.app

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DocumentIconsTest {
    @Test
    fun documentIconArtWritesLightFoldedPageInAllFormats() {
        val dir = Files.createTempDirectory("dittocode-doc-icons")
        try {
            DocumentIconArt.writeAll(DittoCode.markOnly(512), dir, DittoCodeIcons.NAME)
            val ico = dir.resolve("dittocode-doc.ico")
            val icns = dir.resolve("dittocode-doc.icns")
            val png = dir.resolve("dittocode-doc.png")
            assertTrue(Files.isRegularFile(ico) && Files.size(ico) > 1000)
            assertTrue(Files.isRegularFile(icns) && Files.readAllBytes(icns).take(4).map { it.toInt().toChar() }.joinToString("") == "icns")
            assertTrue(Files.isRegularFile(png) && Files.size(png) > 1000)

            val rendered = DocumentIconArt.render(DittoCode.markOnly(256), 256)
            assertEquals(0, rendered.getRGB(2, 2) ushr 24, "canvas outside page stays transparent")
            val sheetRgb = rendered.getRGB(50, 40)
            val r = (sheetRgb ushr 16) and 0xFF
            val g = (sheetRgb ushr 8) and 0xFF
            val b = sheetRgb and 0xFF
            assertTrue(r > 235 && g > 235 && b > 240, "light folded-page tone: rgb=($r,$g,$b)")
        } finally {
            dir.toFile().deleteRecursively()
        }
    }
}
