package ditto.ide.app

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.painter.Painter
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.MipmapMode
import org.jetbrains.skia.Rect
import toolkit.files.programDirectory
import toolkit.files.systemFiles

/**
 * dittoCODE's mark as the window's icon: `dittocode.png`, which the build draws from the same mark as the launcher's icon
 * (DittoCodeIcons) and puts beside the program, so the window wears what the executable wears, on every system and
 * whatever fonts it has. It needs no composition, so the window wears it before its first frame; it is drawn at whatever
 * size the system asks, smoothed down from the picture's.
 */
internal class WindowIcon private constructor(private val picture: Image) : Painter() {
    override val intrinsicSize: Size = Size(picture.width.toFloat(), picture.height.toFloat())

    override fun DrawScope.onDraw() {
        drawIntoCanvas { canvas ->
            canvas.nativeCanvas.drawImageRect(
                picture, Rect.makeWH(picture.width.toFloat(), picture.height.toFloat()), Rect.makeWH(size.width, size.height),
                FilterMipmap(FilterMode.LINEAR, MipmapMode.LINEAR), null, true,
            )
        }
    }

    companion object {
        /** The icon read from beside the program, or null where the program has no such file (the window then wears the system's). */
        fun beside(): WindowIcon? {
            val file = programDirectory()?.resolve(FILE) ?: return null
            val bytes = runCatching { runBlocking { systemFiles.read(file) } }.getOrNull() ?: return null
            return Image.makeFromEncoded(bytes).let(::WindowIcon)
        }

        const val FILE = "dittocode.png"
    }
}
