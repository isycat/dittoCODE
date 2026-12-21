package ditto.ide.code

import androidx.compose.ui.input.key.KeyEvent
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
}

internal actual val KeyEvent.millis: Long
    get() = (nativeKeyEvent as? java.awt.event.KeyEvent)?.`when` ?: System.currentTimeMillis()

internal actual val KeyEvent.altGraph: Boolean
    get() = (nativeKeyEvent as? java.awt.event.KeyEvent)?.isAltGraphDown == true

internal actual val typesOnKeyDown: Boolean = false

internal actual fun warn(message: String) {
    java.util.logging.Logger.getLogger("ditto.ide").warning(message)
}

internal actual fun installSystemSpelling() {
    toolkit.ui.spell.SpellChecking.installSystem()
}
internal actual val shaperUsesUtf8: Boolean = false
actual val MatchGroup.span: IntRange get() = range
