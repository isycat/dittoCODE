package ditto.ide.code

import androidx.compose.ui.platform.systemClipboard as hostClipboard

// The clipboard the native window's host gives Compose (X11's selection, the Windows clipboard).
internal actual val systemClipboard: CodeClipboard = object : CodeClipboard {
    override var text: String?
        get() = hostClipboard?.text()
        set(value) {
            hostClipboard?.setText(value ?: "")
        }

    override fun hasImage(): Boolean = nativeClipboardHasImage()

    override fun image(): ClipboardImage? = nativeClipboardImage()
}

internal expect fun nativeClipboardHasImage(): Boolean

internal expect fun nativeClipboardImage(): ClipboardImage?
