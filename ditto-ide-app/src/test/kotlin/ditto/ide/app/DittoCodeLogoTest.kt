package ditto.ide.app

import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.geom.RoundRectangle2D
import java.awt.image.BufferedImage
import kotlin.test.Test
import kotlin.test.assertEquals

/** dittoCODE's mark drawn as a glyph vector has the pixels it has drawn with drawString, at every size it ships in. */
class DittoCodeLogoTest {
    @Test
    fun theMarkIsDrawnAsDrawStringDrawsIt() {
        for (size in listOf(16, 24, 32, 48, 64, 128, 256, 512)) {
            val drawn = DittoCode.logo(size)
            val reference = byDrawString(size)
            val differing = (0 until size * size).count { drawn.getRGB(it % size, it / size) != reference.getRGB(it % size, it / size) }
            assertEquals(0, differing, "pixels differing at $size px")
        }
    }

    /** The mark as it was drawn before: its C by drawString. */
    private fun byDrawString(size: Int): BufferedImage = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB).also { image ->
        val g = image.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON)
        g.color = Color(0x22, 0x21, 0x2B)
        g.fill(RoundRectangle2D.Float(0f, 0f, size.toFloat(), size.toFloat(), size * 0.44f, size * 0.44f))
        g.font = Font(Font.SANS_SERIF, Font.BOLD, (size * 0.72f).toInt())
        val metrics = g.fontMetrics
        g.color = DittoCode.ACCENT
        g.drawString("C", (size - metrics.stringWidth("C")) / 2f, (size + metrics.ascent - metrics.descent) / 2f)
        g.dispose()
    }
}
