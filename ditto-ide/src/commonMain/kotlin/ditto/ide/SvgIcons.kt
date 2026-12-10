package ditto.ide

import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.unit.Density

/**
 * An SVG icon dittoCODE ships ([Bundled]) as a painter, at its own size at [density]: Compose's own SVG painter on the
 * JVM; natively Skia's SVG document drawn the same way.
 */
internal expect fun svgPainter(bytes: ByteArray, density: Density): Painter
