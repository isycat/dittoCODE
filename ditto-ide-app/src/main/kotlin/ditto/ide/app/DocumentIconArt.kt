package ditto.ide.app

import toolkit.shell.AppIcons
import java.awt.AlphaComposite
import java.awt.BasicStroke
import java.awt.Color
import java.awt.GradientPaint
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.geom.Path2D
import java.awt.geom.RoundRectangle2D
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Generates light folded-page document icons (`dittocode-doc.ico`, `dittocode-doc.icns`, `dittocode-doc.png`) from the
 * borderless transparent dittoCODE mark, matching dittoCAD and ditto3D across Windows, macOS, and Linux.
 */
object DocumentIconArt {
    val ICO_SIZES = listOf(16, 24, 32, 48, 64, 128, 256)
    val LINUX_SIZES = listOf(16, 24, 32, 48, 64, 128, 256)
    private const val PNG_SIZE = 512
    private const val MARK_SCALE = 0.50

    private val SHEET_TOP = Color(0xFA, 0xFA, 0xFE)
    private val SHEET_BOTTOM = Color(0xED, 0xEC, 0xF6)
    private val SHEET_BORDER = Color(0xB8, 0xB5, 0xCC)
    private val FOLD_FILL = Color(0xD8, 0xD6, 0xE8)
    private val FOLD_SHADOW = Color(0x1D, 0x1C, 0x28, 24)
    private val DROP_SHADOW = Color(0x1D, 0x1C, 0x28, 72)

    /** Writes `<baseName>-doc.ico`, `<baseName>-doc.icns`, and `<baseName>-doc.png` into [directory]. */
    fun writeAll(mark: BufferedImage, directory: Path, baseName: String = DittoCodeIcons.NAME) {
        Files.createDirectories(directory)
        Files.write(directory.resolve("$baseName-doc.ico"), AppIcons.ico(ICO_SIZES.map { render(mark, it) }))
        Files.write(directory.resolve("$baseName-doc.icns"), checkNotNull(AppIcons.icns { px -> render(mark, px) }))
        ImageIO.write(render(mark, PNG_SIZE), "png", directory.resolve("$baseName-doc.png").toFile())
    }

    /** Renders the light folded-page document icon at [size]×[size] pixels. */
    fun render(mark: BufferedImage, size: Int): BufferedImage {
        val out = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
        val g = out.createGraphics()
        try {
            applyHints(g)
            val w = size * 0.78
            val h = size * 0.92
            val left = (size - w) / 2.0
            val top = (size - h) / 2.0
            val right = left + w
            val bottom = top + h
            val fold = w * 0.27
            val r = w * 0.085

            val page = Path2D.Double().apply {
                moveTo(left + r, top)
                lineTo(right - fold, top)
                lineTo(right, top + fold)
                lineTo(right, bottom - r)
                quadTo(right, bottom, right - r, bottom)
                lineTo(left + r, bottom)
                quadTo(left, bottom, left, bottom - r)
                lineTo(left, top + r)
                quadTo(left, top, left + r, top)
                closePath()
            }
            g.paint = GradientPaint(0f, top.toFloat(), SHEET_TOP, 0f, bottom.toFloat(), SHEET_BOTTOM)
            g.fill(page)

            val shadowShift = max(1.0, fold * 0.14)
            val foldShadow = Path2D.Double().apply {
                moveTo(right - fold, top + fold)
                lineTo(right, top + fold)
                lineTo(right, top + fold + shadowShift)
                lineTo(right - fold, top + fold + shadowShift)
                closePath()
            }
            g.color = FOLD_SHADOW
            g.fill(foldShadow)

            val flap = Path2D.Double().apply {
                moveTo(right - fold, top)
                lineTo(right, top + fold)
                lineTo(right - fold + r * 0.5, top + fold)
                quadTo(right - fold, top + fold, right - fold, top + fold - r * 0.5)
                closePath()
            }
            g.color = FOLD_FILL
            g.fill(flap)

            g.color = SHEET_BORDER
            g.stroke = BasicStroke(max(1f, (size * 0.022).toFloat()), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
            g.draw(page)
            g.draw(flap)

            val ratio = if (size <= 32) MARK_SCALE * 1.08 else MARK_SCALE
            val markSize = max(1, (size * ratio).roundToInt())
            val scaledMark = AppIcons.scaled(mark, markSize)
            val mx = (left + (w - markSize) / 2.0).roundToInt()
            val my = (top + h * 0.575 - markSize / 2.0).roundToInt()
            val drop = max(1, (markSize * 0.028).roundToInt())
            g.drawImage(tinted(scaledMark, DROP_SHADOW), mx, my + drop, null)
            g.drawImage(scaledMark, mx, my, null)
        } finally {
            g.dispose()
        }
        return out
    }

    private fun applyHints(g: Graphics2D) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
    }

    private fun tinted(src: BufferedImage, color: Color): BufferedImage {
        val out = BufferedImage(src.width, src.height, BufferedImage.TYPE_INT_ARGB)
        val g = out.createGraphics()
        try {
            g.drawImage(src, 0, 0, null)
            g.composite = AlphaComposite.SrcIn
            g.color = color
            g.fill(RoundRectangle2D.Double(0.0, 0.0, src.width.toDouble(), src.height.toDouble(), 0.0, 0.0))
        } finally {
            g.dispose()
        }
        return out
    }
}
