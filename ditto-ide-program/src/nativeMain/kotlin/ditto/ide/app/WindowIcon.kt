package ditto.ide.app

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.geometry.CornerRadius
import org.jetbrains.skia.Font
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontStyle
import org.jetbrains.skia.Paint

/**
 * dittoCODE's mark as the window's icon, drawn as the JVM's logo is (DittoCode.logo): a bold C in the accent on its
 * round-cornered tile, the glyph centred by the font's metrics. It needs no composition, so the window wears it before
 * its first frame, and it is drawn at whatever size the system asks.
 */
internal object WindowIcon : Painter() {
    override val intrinsicSize: Size = Size(256f, 256f)

    private val tile = Color(0xFF000000 or DittoCodeBrand.TILE.toLong())
    private val accent = Color(0xFF000000 or DittoCodeBrand.ACCENT.toLong())

    override fun DrawScope.onDraw() {
        val side = size.width
        drawRoundRect(tile, cornerRadius = CornerRadius(side * DittoCodeBrand.CORNER))
        val typeface = FontMgr.default.matchFamilyStyle(null, FontStyle.BOLD)
        val font = Font(typeface, side * DittoCodeBrand.LETTER)
        try {
            val metrics = font.metrics
            val width = font.measureTextWidth("C")
            val paint = Paint()
            try {
                paint.color = accent.toArgb()
                paint.isAntiAlias = true
                // Centred as the JVM's: the glyph's advance across, the baseline at half of the side plus the ascent less the descent (Skia's ascent is negative).
                drawIntoCanvas { canvas -> canvas.nativeCanvas.drawString("C", (side - width) / 2f, (side - metrics.ascent - metrics.descent) / 2f, font, paint) }
            } finally {
                paint.close()
            }
        } finally {
            font.close()
        }
    }
}
