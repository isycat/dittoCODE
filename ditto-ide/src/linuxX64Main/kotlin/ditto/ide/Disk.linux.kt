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

internal actual fun openFileCursor(path: String): FileCursor? {
    val file = fopen(path, "rb") ?: return null
    return object : FileCursor {
        private var closed = false

        override fun read(into: ByteArray, offset: Int, length: Int): Int {
            if (length <= 0) return 0
            val count = into.usePinned { pinned ->
                fread(pinned.addressOf(offset), 1u, length.convert(), file)
            }.toInt()
            return if (count == 0 && ferror(file) != 0) -1 else count
        }

        override fun close() {
            if (!closed) {
                closed = true
                fclose(file)
            }
        }
    }
}
