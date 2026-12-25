package ditto.ide

import androidx.compose.runtime.Composable
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import com.isycat.compose.ditto.Choice
import com.isycat.compose.ditto.DittoFonts
import com.isycat.compose.ditto.DittoTheme
import com.isycat.compose.ditto.ViewSwitch
import org.jetbrains.skia.Bitmap
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The ditto standard's parts draw in every kind of program dittoCODE is, in the fonts they were made with. */
class DittoPartsTest {
    @Test
    fun aPartDrawsInTheStandardsFonts() {
        bundledForTests(*DittoFonts.files.map { "ditto-fonts/$it" }.toTypedArray())
        // As the host does before its first frame, where the platform does not read them itself.
        toolkit.ui.useDittoFonts { assertNotNull(Bundled.bytes("ditto-fonts/$it"), "the program carries $it") }
        val parts = drawn { DittoParts { ViewSwitch(VIEWS, 0, {}) } }
        assertTrue(parts.toSet().size > 2, "the switch shows")
        val system = drawn { DittoTheme(fonts = DittoFonts.System) { ViewSwitch(VIEWS, 0, {}) } }
        assertFalse(parts.contentEquals(system), "its words are not in the system's font")
    }

    private companion object {
        val VIEWS = listOf("Live", "Source", "Split").mapIndexed { index, name -> Choice(index, name) }
    }

    private fun drawn(content: @Composable () -> Unit): ByteArray {
        val scene = ImageComposeScene(400, 60, Density(1f), content = content)
        try {
            scene.render(0)
            val bitmap = Bitmap.makeFromImage(scene.render(1_000_000_000))
            return checkNotNull(bitmap.readPixels()).also { bitmap.close() }
        } finally {
            scene.close()
        }
    }
}
