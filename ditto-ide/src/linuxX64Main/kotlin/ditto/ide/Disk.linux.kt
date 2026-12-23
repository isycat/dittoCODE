@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package ditto.ide

import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import platform.posix.W_OK
import platform.posix.access
import platform.posix.stat

internal actual fun readOnly(path: String): Boolean = memScoped {
    val info = alloc<stat>()
    stat(path, info.ptr) == 0 && (info.st_mode.toInt() and 0b010_010_010 == 0 || access(path, W_OK) != 0)
}
