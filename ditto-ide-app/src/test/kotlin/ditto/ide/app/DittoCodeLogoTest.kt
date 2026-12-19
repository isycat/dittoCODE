package ditto.ide.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** dittoCODE's app icon renders cleanly at every size it ships in from the bundled `dittocode.png` artwork. */
class DittoCodeLogoTest {
    @Test
    fun theMarkRendersAtEveryShippedSize() {
        for (size in listOf(16, 24, 32, 48, 64, 128, 256, 512)) {
            val drawn = DittoCode.logo(size)
            assertEquals(size, drawn.width, "width at $size px")
            assertEquals(size, drawn.height, "height at $size px")
            val centerAlpha = (drawn.getRGB(size / 2, size / 2) ushr 24) and 0xFF
            assertTrue(centerAlpha > 200, "center pixel should be opaque at $size px (alpha=$centerAlpha)")
            val cornerAlpha = (drawn.getRGB(0, 0) ushr 24) and 0xFF
            assertTrue(cornerAlpha < 255, "rounded outer corner should not be fully opaque at $size px (alpha=$cornerAlpha)")
        }
    }
}
