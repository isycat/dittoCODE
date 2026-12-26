package ditto.ide

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.unit.Density
import org.jetbrains.skia.Data
import org.jetbrains.skia.Rect
import org.jetbrains.skia.svg.SVGDOM
import org.jetbrains.skia.svg.SVGLength
import org.jetbrains.skia.svg.SVGLengthUnit
import org.jetbrains.skia.svg.SVGPreserveAspectRatio
import org.jetbrains.skia.svg.SVGPreserveAspectRatioAlign

/** An SVG icon dittoCODE ships ([Bundled]) as a painter, at its own size at [density]: Skia's SVG document. */
internal fun svgPainter(bytes: ByteArray, density: Density): Painter = SvgPainter(SVGDOM(Data.makeFromBytes(bytes)), density)

/**
 * [dom] drawn as Compose's desktop SVG painter draws it: at the size its root's width and height name, times
 * [density], stretched to the size it is drawn at, alpha and a colour filter applied as one layer.
 */
private class SvgPainter(private val dom: SVGDOM, private val density: Density) : Painter() {
    private val defaultSize: Size = run {
        val width = dom.root?.width?.withUnit(SVGLengthUnit.PX)?.value ?: 0f
        val height = dom.root?.height?.withUnit(SVGLengthUnit.PX)?.value ?: 0f
        if (width == 0f && height == 0f) Size.Unspecified else Size(width, height)
    }

    init {
        // As large as it is drawn, whatever size it names.
        dom.root?.let { root ->
            if (root.viewBox == null && defaultSize.isSpecified) root.viewBox = Rect.makeWH(defaultSize.width, defaultSize.height)
            root.width = SVGLength(100f, SVGLengthUnit.PERCENTAGE)
            root.height = SVGLength(100f, SVGLengthUnit.PERCENTAGE)
            root.preserveAspectRatio = SVGPreserveAspectRatio(SVGPreserveAspectRatioAlign.NONE)
        }
    }

    override val intrinsicSize: Size = if (defaultSize.isSpecified) defaultSize * density.density else Size.Unspecified

    private var alpha = 1f
    private var colorFilter: ColorFilter? = null
    private var containerSize = Size.Unspecified

    override fun applyAlpha(alpha: Float): Boolean {
        this.alpha = alpha
        return true
    }

    override fun applyColorFilter(colorFilter: ColorFilter?): Boolean {
        this.colorFilter = colorFilter
        return true
    }

    override fun DrawScope.onDraw() {
        if (alpha < 1f || colorFilter != null) {
            drawIntoCanvas { canvas ->
                val paint = androidx.compose.ui.graphics.Paint().also {
                    it.alpha = alpha
                    it.colorFilter = colorFilter
                }
                canvas.saveLayer(androidx.compose.ui.geometry.Rect(0f, 0f, size.width, size.height), paint)
                drawSvg()
                canvas.restore()
            }
        } else drawSvg()
    }

    private fun DrawScope.drawSvg() {
        drawIntoCanvas { canvas ->
            if (containerSize != size) {
                dom.setContainerSize(size.width, size.height)
                containerSize = size
            }
            dom.render(canvas.nativeCanvas)
        }
    }
}
