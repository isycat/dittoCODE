package ditto.ide

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import org.jetbrains.skia.Bitmap
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Every platform's SVG icons ([svgPainter]) are the ones Compose draws where it has a painter of its own, pixel for pixel. */
class SvgIconsTest {
    @Test
    fun iconsAreDrawnAsComposeDrawsThem() {
        for (name in listOf("intentionBulb", "intentionBulb_dark", "quickfixBulb", "quickfixBulb_dark")) for (scale in listOf(1f, 1.25f, 2f)) {
            val bytes = checkNotNull(Bundled.bytes("icons/$name.svg")) { name }
            val density = Density(scale)
            @Suppress("DEPRECATION")
            val composes = androidx.compose.ui.res.loadSvgPainter(bytes.inputStream(), density)
            val ours = svgPainter(bytes, density)
            assertEquals(composes.intrinsicSize, ours.intrinsicSize, "$name at $scale")
            for (side in listOf(ours.intrinsicSize.width.toInt(), 13, 40)) for (tint in listOf(null, Color.Red)) {
                val expected = pixels(composes, side, density, tint)
                assertTrue(expected.any { it != 0.toByte() }, "$name draws something")
                assertContentEquals(expected, pixels(ours, side, density, tint), "$name at $scale, $side px, $tint")
            }
        }
    }

    private fun pixels(painter: Painter, side: Int, density: Density, tint: Color?): ByteArray =
        ImageComposeScene(side, side, density) {
            Canvas(Modifier.fillMaxSize()) { with(painter) { draw(size, if (tint == null) 1f else 0.6f, tint?.let(ColorFilter::tint)) } }
        }.use { scene -> scene.render().use { image -> checkNotNull(Bitmap.makeFromImage(image).readPixels()) } }
}
