@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package ditto.ide.code

import kotlinx.cinterop.readBytes
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image as SkiaImage
import platform.AppKit.NSPasteboard
import platform.AppKit.NSPasteboardTypePNG
import platform.AppKit.NSPasteboardTypeTIFF
import platform.Foundation.NSData

internal fun macosClipboardHasImage(): Boolean =
    NSPasteboard.generalPasteboard.availableTypeFromArray(listOf(NSPasteboardTypePNG, NSPasteboardTypeTIFF)) != null

internal fun macosClipboardImage(): ClipboardImage? {
    val board = NSPasteboard.generalPasteboard
    board.dataForType(NSPasteboardTypePNG)?.toByteArray()?.let { png ->
        if (png.size >= 8) return ClipboardImage("image/png", png)
    }
    val tiff = board.dataForType(NSPasteboardTypeTIFF)?.toByteArray() ?: return null
    val png = runCatching {
        val image = SkiaImage.makeFromEncoded(tiff)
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
    }.getOrNull() ?: return null
    return ClipboardImage("image/png", png)
}

private fun NSData.toByteArray(): ByteArray? {
    val size = length.toLong()
    if (size <= 0L || size > MAX_CLIPBOARD_IMAGE_BYTES) return null
    val ptr = bytes ?: return null
    return ptr.readBytes(size.toInt())
}

private const val MAX_CLIPBOARD_IMAGE_BYTES = 64L * 1024L * 1024L
