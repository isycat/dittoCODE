package ditto.ide.module

import platform.AppKit.NSPasteboard
import platform.AppKit.NSPasteboardURLReadingFileURLsOnlyKey
import platform.Foundation.NSURL
import toolkit.files.FilePath

// The files as file URLs on the general pasteboard, as Finder copies them: Finder pastes what is copied here, and what it
// copied pastes here.
actual object FileClipboard {
    actual fun copy(paths: List<FilePath>) {
        val board = NSPasteboard.generalPasteboard
        board.clearContents()
        board.writeObjects(paths.map { NSURL.fileURLWithPath(it.text) })
    }

    actual fun paths(): List<FilePath> =
        NSPasteboard.generalPasteboard
            .readObjectsForClasses(listOf(NSURL), options = mapOf(NSPasteboardURLReadingFileURLsOnlyKey to true))
            .orEmpty()
            .mapNotNull { (it as? NSURL)?.path?.let(FilePath::of) }
}
