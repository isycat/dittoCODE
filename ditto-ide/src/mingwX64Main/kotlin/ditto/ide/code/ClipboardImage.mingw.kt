@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package ditto.ide.code

import kotlinx.cinterop.readBytes
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image as SkiaImage
import platform.windows.CF_DIB
import platform.windows.CF_DIBV5
import platform.windows.CloseClipboard
import platform.windows.GetClipboardData
import platform.windows.GlobalLock
import platform.windows.GlobalSize
import platform.windows.GlobalUnlock
import platform.windows.IsClipboardFormatAvailable
import platform.windows.OpenClipboard
import platform.windows.RegisterClipboardFormatW

private val pngFormat: UInt by lazy { RegisterClipboardFormatW("PNG") }

internal actual fun nativeClipboardHasImage(): Boolean =
    (pngFormat != 0u && IsClipboardFormatAvailable(pngFormat) != 0) ||
        IsClipboardFormatAvailable(CF_DIBV5.toUInt()) != 0 ||
        IsClipboardFormatAvailable(CF_DIB.toUInt()) != 0

internal actual fun nativeClipboardImage(): ClipboardImage? {
    if (!nativeClipboardHasImage()) return null
    if (OpenClipboard(null) == 0) return null
    val rawPng: ByteArray?
    val rawDib: ByteArray?
    try {
        rawPng = if (pngFormat != 0u && IsClipboardFormatAvailable(pngFormat) != 0) readClipboardBytes(pngFormat) else null
        rawDib = if (rawPng != null) null
        else if (IsClipboardFormatAvailable(CF_DIBV5.toUInt()) != 0) readClipboardBytes(CF_DIBV5.toUInt())
        else if (IsClipboardFormatAvailable(CF_DIB.toUInt()) != 0) readClipboardBytes(CF_DIB.toUInt())
        else null
    } finally {
        CloseClipboard()
    }
    if (rawPng != null && rawPng.size >= 8) return ClipboardImage("image/png", rawPng)
    if (rawDib != null) {
        val encoded = dibToPng(rawDib) ?: return null
        return ClipboardImage("image/png", encoded)
    }
    return null
}

private fun readClipboardBytes(format: UInt): ByteArray? {
    val handle = GetClipboardData(format) ?: return null
    val size = GlobalSize(handle).toLong()
    if (size <= 0L || size > MAX_CLIPBOARD_IMAGE_BYTES) return null
    val ptr = GlobalLock(handle) ?: return null
    return try {
        ptr.readBytes(size.toInt())
    } finally {
        GlobalUnlock(handle)
    }
}

/** Wraps a Win32 CF_DIB / CF_DIBV5 payload in a 14-byte BITMAPFILEHEADER so Skia decodes it as a BMP, then encodes PNG. */
internal fun dibToPng(dib: ByteArray): ByteArray? {
    val bmp = dibToBmp(dib) ?: return null
    return runCatching {
        val image = SkiaImage.makeFromEncoded(bmp)
        try {
            val data = image.encodeToData(EncodedImageFormat.PNG) ?: return@runCatching null
            try {
                data.bytes
            } finally {
                data.close()
            }
        } finally {
            image.close()
        }
    }.getOrNull()
}

internal fun dibToBmp(dib: ByteArray): ByteArray? {
    if (dib.size < 40) return null
    val headerSize = le32(dib, 0)
    if (headerSize < 40 || headerSize > dib.size) return null
    val bitCount = le16(dib, 14)
    val compression = le32(dib, 16)
    val colorsUsed = le32(dib, 32)
    val colorTableBytes = when {
        colorsUsed > 0 -> colorsUsed * 4
        bitCount in 1..8 -> (1 shl bitCount) * 4
        headerSize == 40 && compression == 3 -> 12 // BI_BITFIELDS masks after BITMAPINFOHEADER
        else -> 0
    }
    val pixelOffset = 14 + headerSize + colorTableBytes
    if (pixelOffset > 14 + dib.size) return null
    val fileSize = 14 + dib.size
    val bmp = ByteArray(fileSize)
    bmp[0] = 'B'.code.toByte()
    bmp[1] = 'M'.code.toByte()
    putLe32(bmp, 2, fileSize)
    putLe32(bmp, 6, 0)
    putLe32(bmp, 10, pixelOffset)
    dib.copyInto(bmp, destinationOffset = 14)
    return bmp
}

private fun le16(b: ByteArray, o: Int): Int =
    (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)

private fun le32(b: ByteArray, o: Int): Int =
    (b[o].toInt() and 0xFF) or
        ((b[o + 1].toInt() and 0xFF) shl 8) or
        ((b[o + 2].toInt() and 0xFF) shl 16) or
        ((b[o + 3].toInt() and 0xFF) shl 24)

private fun putLe32(b: ByteArray, o: Int, v: Int) {
    b[o] = (v and 0xFF).toByte()
    b[o + 1] = ((v ushr 8) and 0xFF).toByte()
    b[o + 2] = ((v ushr 16) and 0xFF).toByte()
    b[o + 3] = ((v ushr 24) and 0xFF).toByte()
}

private const val MAX_CLIPBOARD_IMAGE_BYTES = 64L * 1024L * 1024L
