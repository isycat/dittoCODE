@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package ditto.ide

import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.windows.CloseHandle
import platform.windows.CreateFileW
import platform.windows.DWORDVar
import platform.windows.FILE_ATTRIBUTE_NORMAL
import platform.windows.FILE_ATTRIBUTE_READONLY
import platform.windows.FILE_SHARE_DELETE
import platform.windows.FILE_SHARE_READ
import platform.windows.FILE_SHARE_WRITE
import platform.windows.GENERIC_READ
import platform.windows.GetFileAttributesW
import platform.windows.INVALID_FILE_ATTRIBUTES
import platform.windows.INVALID_HANDLE_VALUE
import platform.windows.OPEN_EXISTING
import platform.windows.ReadFile

internal actual fun readOnly(path: String): Boolean {
    val attributes = GetFileAttributesW(path)
    return attributes != INVALID_FILE_ATTRIBUTES && attributes and FILE_ATTRIBUTE_READONLY.convert() != 0u
}

internal actual fun openFileCursor(path: String): FileCursor? {
    val handle = CreateFileW(
        path,
        GENERIC_READ,
        (FILE_SHARE_READ or FILE_SHARE_WRITE or FILE_SHARE_DELETE).convert(),
        null,
        OPEN_EXISTING.convert(),
        FILE_ATTRIBUTE_NORMAL.convert(),
        null,
    )
    if (handle == INVALID_HANDLE_VALUE) return null
    return object : FileCursor {
        private var closed = false

        override fun read(into: ByteArray, offset: Int, length: Int): Int {
            if (length <= 0) return 0
            return memScoped {
                val read = alloc<DWORDVar>()
                val ok = into.usePinned { pinned ->
                    ReadFile(handle, pinned.addressOf(offset), length.convert(), read.ptr, null)
                }
                if (ok == 0) -1 else read.value.toInt()
            }
        }

        override fun close() {
            if (!closed) {
                closed = true
                CloseHandle(handle)
            }
        }
    }
}
