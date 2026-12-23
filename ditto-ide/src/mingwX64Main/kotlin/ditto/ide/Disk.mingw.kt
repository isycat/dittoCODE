@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package ditto.ide

import kotlinx.cinterop.convert
import platform.windows.FILE_ATTRIBUTE_READONLY
import platform.windows.GetFileAttributesW
import platform.windows.INVALID_FILE_ATTRIBUTES

internal actual fun readOnly(path: String): Boolean {
    val attributes = GetFileAttributesW(path)
    return attributes != INVALID_FILE_ATTRIBUTES && attributes and FILE_ATTRIBUTE_READONLY.convert() != 0u
}
