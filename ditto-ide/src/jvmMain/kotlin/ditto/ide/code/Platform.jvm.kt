package ditto.ide.code

import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.utf16CodePoint
import toolkit.ui.spell.installSystem

actual fun nanoTime(): Long = System.nanoTime()

actual fun isIdentifierPart(c: Char): Boolean = Character.isJavaIdentifierPart(c)

internal actual val systemClipboard: CodeClipboard = object : CodeClipboard {
    override var text: String?
        get() = runCatching {
            java.awt.Toolkit.getDefaultToolkit().systemClipboard.getData(java.awt.datatransfer.DataFlavor.stringFlavor) as? String
        }.getOrNull()
        set(value) {
            runCatching {
                java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(java.awt.datatransfer.StringSelection(value ?: ""), null)
            }
        }

    override fun hasImage(): Boolean = runCatching {
        java.awt.Toolkit.getDefaultToolkit().systemClipboard.isDataFlavorAvailable(java.awt.datatransfer.DataFlavor.imageFlavor)
    }.getOrDefault(false)

    override fun image(): ClipboardImage? = runCatching {
        val board = java.awt.Toolkit.getDefaultToolkit().systemClipboard
        if (!board.isDataFlavorAvailable(java.awt.datatransfer.DataFlavor.imageFlavor)) return null
        val awtImage = board.getData(java.awt.datatransfer.DataFlavor.imageFlavor) as? java.awt.Image ?: return null
        val buffered = if (awtImage is java.awt.image.BufferedImage) {
            awtImage
        } else {
            val w = awtImage.getWidth(null)
            val h = awtImage.getHeight(null)
            if (w <= 0 || h <= 0) return null
            java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_ARGB).also { img ->
                val g = img.createGraphics()
                try {
                    g.drawImage(awtImage, 0, 0, null)
                } finally {
                    g.dispose()
                }
            }
        }
        val out = java.io.ByteArrayOutputStream()
        if (!javax.imageio.ImageIO.write(buffered, "png", out)) return null
        ClipboardImage("image/png", out.toByteArray())
    }.getOrNull()
}

internal actual val KeyEvent.millis: Long
    get() = (nativeKeyEvent as? java.awt.event.KeyEvent)?.`when` ?: System.currentTimeMillis()

internal actual val KeyEvent.altGraph: Boolean
    get() = (nativeKeyEvent as? java.awt.event.KeyEvent)?.isAltGraphDown == true

actual val KeyEvent.typedCodePoint: Int get() = utf16CodePoint
internal actual val typesOnKeyDown: Boolean = false

internal actual fun warn(message: String) {
    java.util.logging.Logger.getLogger("ditto.ide").warning(message)
}

internal actual fun installSystemSpelling() {
    toolkit.ui.spell.SpellChecking.installSystem()
}
internal actual val shaperUsesUtf8: Boolean = false
actual val MatchGroup.span: IntRange get() = range
