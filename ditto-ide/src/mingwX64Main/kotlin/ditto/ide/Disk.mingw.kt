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

internal actual fun readFileChunks(path: String, chunkSize: Int, onChunk: (ByteArray, Int) -> Boolean): Boolean = memScoped {
    val handle = CreateFileW(
        path,
        GENERIC_READ,
        (FILE_SHARE_READ or FILE_SHARE_WRITE or FILE_SHARE_DELETE).convert(),
        null,
        OPEN_EXISTING.convert(),
        FILE_ATTRIBUTE_NORMAL.convert(),
        null,
    )
    if (handle == INVALID_HANDLE_VALUE) return false
    try {
        val buffer = ByteArray(chunkSize)
        val read = alloc<DWORDVar>()
        while (true) {
            val ok = buffer.usePinned { pinned ->
                ReadFile(handle, pinned.addressOf(0), chunkSize.convert(), read.ptr, null)
            }
            if (ok == 0) return false
            val count = read.value.toInt()
            if (count == 0) break
            if (!onChunk(buffer, count)) break
        }
        true
    } finally {
        CloseHandle(handle)
    }
}
