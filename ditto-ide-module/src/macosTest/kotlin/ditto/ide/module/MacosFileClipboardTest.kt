package ditto.ide.module

import platform.AppKit.NSPasteboard
import toolkit.files.FilePath
import kotlin.test.Test
import kotlin.test.assertEquals

class MacosFileClipboardTest {
    @Test
    fun fileClipboardRoundTripsFileUrlsThroughGeneralPasteboard() {
        val board = NSPasteboard.generalPasteboard
        try {
            val expected = listOf(FilePath.of("/tmp/ditto-a.kt"), FilePath.of("/tmp/ditto-b.md"))
            FileClipboard.copy(expected)
            assertEquals(expected, FileClipboard.paths())
        } finally {
            board.clearContents()
        }
    }
}
