package ditto.ide.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import com.isycat.editormodule.frame.runEditor
import ditto.ide.module.IdeModule
import toolkit.files.Product

/** dittoCODE as a native program on the host's frame ([runEditor]): `ditto-ide [--timed] [--quit-after <seconds>] [file ...]`. */
fun main(args: Array<String>) {
    Product.start(DittoCodeBrand.ID, DittoCodeBrand.COMPANY)
    EditorPlugins.configure()
    ditto.ide.module.DittoLanguages.install()
    // A person started this: what it opens for them outside itself, their browser for a link, it may; a test never does.
    toolkit.shell.Outside.forPerson = true
    val program = ideProgram(DittoCodeBrand.NAME, DittoCodeBrand::tagline, { Logo(it) }, pages = generalPages(offer = null))
    val windowIcon = com.isycat.editormodule.frame.iconBeside("dittocode.png")
    val titleBarMark = com.isycat.editormodule.frame.iconBeside("dittocode-mark.png")
    val appIcon = if (windowIcon != null && titleBarMark != null) SplitWindowAndTitleBarIcon(windowIcon, titleBarMark) else windowIcon
    // The person's keys and settings where the JVM program keeps them, and its documents: a file opened works in its directory.
    runEditor(
        program, args, listOf(IdeModule(), ditto.ide.images.ImagesModule(), EditorPlugins), icon = appIcon,
        settings = ideSettings(program, toolkit.files.Preferences.shared()), makeDocuments = ::ideDocuments,
    )
}

/**
 * Draws the borderless transparent mark when rendered inside Compose UI ([ContentDrawScope], i.e., `WindowTabBar`'s
 * `Image(LocalAppIcon)`), and the rounded-tile window icon when rasterized offscreen via `CanvasDrawScope` for the OS
 * taskbar / `WM_SETICON` (`ComposeWindow.setIcon`).
 */
private class SplitWindowAndTitleBarIcon(
    private val windowIcon: Painter,
    private val titleBarIcon: Painter,
) : Painter() {
    override val intrinsicSize: Size = windowIcon.intrinsicSize

    override fun DrawScope.onDraw() {
        val chosen = if (this is androidx.compose.ui.graphics.drawscope.ContentDrawScope) titleBarIcon else windowIcon
        with(chosen) { draw(size) }
    }
}

/** Its mark at [size]: a bold C in the accent on its round-cornered tile. */
@Composable
private fun Logo(size: Dp) {
    val icon = remember { com.isycat.editormodule.frame.iconBeside("dittocode.png") }
    if (icon != null) {
        Image(icon, contentDescription = DittoCodeBrand.NAME, modifier = Modifier.size(size))
        return
    }
    val text = rememberTextMeasurer()
    Canvas(Modifier.size(size)) {
        drawRoundRect(Color(0xFF000000 or DittoCodeBrand.TILE.toLong()), cornerRadius = CornerRadius(this.size.width * DittoCodeBrand.CORNER))
        val letter = text.measure("C", TextStyle(color = Color(0xFF000000 or DittoCodeBrand.ACCENT.toLong()), fontSize = (this.size.width * DittoCodeBrand.LETTER).toSp(), fontWeight = FontWeight.Bold))
        drawText(letter, topLeft = Offset((this.size.width - letter.size.width) / 2f, (this.size.height - letter.size.height) / 2f))
    }
}
