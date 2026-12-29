@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package ditto.ide

import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import platform.posix.W_OK
import platform.posix.access
import platform.posix.fclose
import platform.posix.ferror
import platform.posix.fopen
import platform.posix.fread
import platform.posix.stat

internal actual fun readOnly(path: String): Boolean = memScoped {
    val info = alloc<stat>()
    stat(path, info.ptr) == 0 && (info.st_mode.toInt() and 0b010_010_010 == 0 || access(path, W_OK) != 0)
}

internal actual fun readFileChunks(path: String, chunkSize: Int, onChunk: (ByteArray, Int) -> Boolean): Boolean {
    val file = fopen(path, "rb") ?: return false
    try {
        val buffer = ByteArray(chunkSize)
        while (true) {
            val count = buffer.usePinned { pinned ->
                fread(pinned.addressOf(0), 1u, chunkSize.convert(), file)
            }.toInt()
            if (count > 0 && !onChunk(buffer, count)) break
            if (count < chunkSize) {
                if (ferror(file) != 0) return false
                break
            }
        }
        return true
    } finally {
        fclose(file)
    }
}
