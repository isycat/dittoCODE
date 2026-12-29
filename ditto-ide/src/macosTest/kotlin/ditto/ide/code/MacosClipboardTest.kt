package ditto.ide.code

import ditto.ide.Disk
import ditto.ide.interfaceThread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image as SkiaImage
import org.jetbrains.skia.Surface
import platform.AppKit.NSPasteboard
import platform.AppKit.NSPasteboardTypePNG
import platform.Foundation.*
import toolkit.files.systemFiles
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class MacosClipboardTest {
    @Test
    fun interfaceThreadUsesMainDispatcher() {
        assertEquals(Dispatchers.Main, interfaceThread)
    }

    @Test
    fun textClipboardRoundTripsThroughGeneralPasteboard() {
        val board = NSPasteboard.generalPasteboard
        try {
            systemClipboard.text = "hello dittoCODE"
            assertEquals("hello dittoCODE", systemClipboard.text)
        } finally {
            board.clearContents()
        }
    }

    @Test
    fun imageClipboardReadsPngFromGeneralPasteboard() {
        val root = runBlocking { systemFiles.temporaryDirectory("macos-clipboard-image") }
        val surface = Surface.makeRasterN32Premul(2, 2)
        val png = try {
            val snap = surface.makeImageSnapshot()
            try {
                val encoded = assertNotNull(snap.encodeToData(EncodedImageFormat.PNG))
                try {
                    encoded.bytes
                } finally {
                    encoded.close()
                }
            } finally {
                snap.close()
            }
        } finally {
            surface.close()
        }
        val board = NSPasteboard.generalPasteboard
        try {
            val file = root.resolve("sample.png")
            Disk.writeWhole(file) { it(png) }
            val data = assertNotNull(NSData.dataWithContentsOfFile(file.text))
            board.clearContents()
            assertTrue(board.setData(data, forType = NSPasteboardTypePNG))
            assertTrue(systemClipboard.hasImage())
            val got = assertNotNull(systemClipboard.image())
            assertEquals("image/png", got.mimeType)
            val decoded = SkiaImage.makeFromEncoded(got.bytes)
            try {
                assertEquals(2, decoded.width)
                assertEquals(2, decoded.height)
            } finally {
                decoded.close()
            }
        } finally {
            board.clearContents()
            Disk.deleteTree(root)
        }
    }
}
