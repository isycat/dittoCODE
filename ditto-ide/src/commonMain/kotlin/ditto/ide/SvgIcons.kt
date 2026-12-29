package ditto.ide

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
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
import kotlin.math.ceil

/** An SVG icon dittoCODE ships ([Bundled]) as a painter, at its own size at [density]: Skia's SVG document. */
internal fun svgPainter(bytes: ByteArray, density: Density): Painter = SvgPainter(SVGDOM(Data.makeFromBytes(bytes)), density)

/**
 * [dom] drawn as Compose's desktop SVG painter draws it: at the size its root's width and height name, times
 * [density], stretched to the size it is drawn at, as a picture alpha and a colour filter are applied to.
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

    // Drawn once at each size: what is on the window is the same whatever it is drawn over.
    private var picture: ImageBitmap? = null

    override fun DrawScope.onDraw() {
        val drawn = picture?.takeIf { containerSize == size } ?: picture(size).also { picture = it; containerSize = size }
        drawImage(drawn, alpha = alpha, colorFilter = colorFilter)
    }

    private fun picture(size: Size): ImageBitmap = ImageBitmap(ceil(size.width).toInt(), ceil(size.height).toInt()).also { picture ->
        dom.setContainerSize(size.width, size.height)
        dom.render(Canvas(picture).nativeCanvas)
    }
}
