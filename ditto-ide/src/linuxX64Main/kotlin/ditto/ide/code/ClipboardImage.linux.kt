@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package ditto.ide.code

import kotlinx.cinterop.addressOf
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import platform.posix.fread
import platform.posix.getenv
import platform.posix.pclose
import platform.posix.popen

private val LINUX_IMAGE_TYPES = listOf("image/png", "image/jpeg", "image/webp")

internal actual fun nativeClipboardHasImage(): Boolean {
    val wayland = getenv("WAYLAND_DISPLAY")?.toKString()?.isNotEmpty() == true
    val cmd = if (wayland) "wl-paste --list-types 2>/dev/null" else "xclip -selection clipboard -t TARGETS -o 2>/dev/null"
    val out = readProcessBytes(cmd, limit = 64 * 1024)?.decodeToString() ?: return false
    val lines = out.lineSequence().map { it.trim() }.toSet()
    return LINUX_IMAGE_TYPES.any { it in lines }
}

internal actual fun nativeClipboardImage(): ClipboardImage? {
    val wayland = getenv("WAYLAND_DISPLAY")?.toKString()?.isNotEmpty() == true
    val listCmd = if (wayland) "wl-paste --list-types 2>/dev/null" else "xclip -selection clipboard -t TARGETS -o 2>/dev/null"
    val targets = readProcessBytes(listCmd, limit = 64 * 1024)?.decodeToString()
        ?.lineSequence()?.map { it.trim() }?.toSet() ?: return null
    val mime = LINUX_IMAGE_TYPES.firstOrNull { it in targets } ?: return null
    val readCmd = if (wayland) "wl-paste --no-newline --type $mime 2>/dev/null" else "xclip -selection clipboard -t $mime -o 2>/dev/null"
    val bytes = readProcessBytes(readCmd, limit = MAX_CLIPBOARD_IMAGE_BYTES) ?: return null
    if (bytes.size < 8) return null
    return ClipboardImage(mime, bytes)
}

private fun readProcessBytes(command: String, limit: Int): ByteArray? {
    val pipe = popen(command, "r") ?: return null
    val chunks = ArrayList<ByteArray>()
    var total = 0
    val buf = ByteArray(16384)
    try {
        while (true) {
            val read = buf.usePinned { pinned ->
                fread(pinned.addressOf(0), 1u, buf.size.toULong(), pipe).toInt()
            }
            if (read <= 0) break
            if (total + read > limit) return null
            chunks += buf.copyOf(read)
            total += read
        }
    } finally {
        pclose(pipe)
    }
    if (total == 0) return null
    val out = ByteArray(total)
    var pos = 0
    for (chunk in chunks) {
        chunk.copyInto(out, pos)
        pos += chunk.size
    }
    return out
}

private const val MAX_CLIPBOARD_IMAGE_BYTES = 64 * 1024 * 1024
