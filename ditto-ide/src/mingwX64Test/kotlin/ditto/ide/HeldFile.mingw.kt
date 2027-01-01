package ditto.ide

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.convert
import platform.windows.CloseHandle
import platform.windows.CreateFileW
import platform.windows.FILE_ATTRIBUTE_NORMAL
import platform.windows.GENERIC_READ
import platform.windows.INVALID_HANDLE_VALUE
import platform.windows.OPEN_EXISTING
import toolkit.files.FilePath

@OptIn(ExperimentalForeignApi::class)
actual fun heldByAnotherProgram(file: FilePath): AutoCloseable? {
    // Shared with nobody (share mode 0).
    val held = CreateFileW(file.text, GENERIC_READ.convert(), 0u, null, OPEN_EXISTING.convert(), FILE_ATTRIBUTE_NORMAL.convert(), null)
    check(held != INVALID_HANDLE_VALUE) { "$file could not be held" }
    return AutoCloseable { CloseHandle(held) }
}
