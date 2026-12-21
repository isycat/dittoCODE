package ditto.ide.code

import org.jetbrains.skia.Image as SkiaImage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class WindowsClipboardImageTest {

    @Test
    fun dibToPngConvertsWin32DibIntoValidPng() {
        // 2x2 32-bit BGRA BITMAPINFOHEADER (40 bytes) + 4 pixels (16 bytes).
        val dib = ByteArray(40 + 16)
        fun put32(o: Int, v: Int) {
            dib[o] = (v and 0xFF).toByte()
            dib[o + 1] = ((v ushr 8) and 0xFF).toByte()
            dib[o + 2] = ((v ushr 16) and 0xFF).toByte()
            dib[o + 3] = ((v ushr 24) and 0xFF).toByte()
        }
        put32(0, 40) // biSize
        put32(4, 2)  // biWidth
        put32(8, 2)  // biHeight (bottom-up)
        dib[12] = 1  // biPlanes = 1
        dib[14] = 32 // biBitCount = 32
        put32(16, 0) // biCompression = BI_RGB
        put32(20, 16) // biSizeImage
        for (i in 40 until 56 step 4) {
            dib[i] = 0xFF.toByte()     // B
            dib[i + 1] = 0x80.toByte() // G
            dib[i + 2] = 0x40.toByte() // R
            dib[i + 3] = 0xFF.toByte() // A
        }

        val png = assertNotNull(dibToPng(dib), "dibToPng should produce PNG bytes")
        assertTrue(png.size > 8, "PNG should have header and body")
        assertEquals(0x89.toByte(), png[0])
        assertEquals('P'.code.toByte(), png[1])
        assertEquals('N'.code.toByte(), png[2])
        assertEquals('G'.code.toByte(), png[3])

        val decoded = SkiaImage.makeFromEncoded(png)
        try {
            assertEquals(2, decoded.width)
            assertEquals(2, decoded.height)
        } finally {
            decoded.close()
        }
    }
}
