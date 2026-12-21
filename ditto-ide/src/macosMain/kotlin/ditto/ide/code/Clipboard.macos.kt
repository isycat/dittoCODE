package ditto.ide.code

import platform.AppKit.NSPasteboard
import platform.AppKit.NSPasteboardTypeString

// The general pasteboard, as plain text and encoded images.
internal actual val systemClipboard: CodeClipboard = object : CodeClipboard {
    override var text: String?
        get() = NSPasteboard.generalPasteboard.stringForType(NSPasteboardTypeString)
        set(value) {
            val board = NSPasteboard.generalPasteboard
            board.clearContents()
            board.setString(value ?: "", NSPasteboardTypeString)
        }

    override fun hasImage(): Boolean = macosClipboardHasImage()

    override fun image(): ClipboardImage? = macosClipboardImage()
}
