@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package ditto.ide

import kotlinx.cinterop.COpaquePointer
import platform.posix.RTLD_LOCAL
import platform.posix.RTLD_NOW
import platform.posix.dlopen
import platform.posix.dlsym

internal actual fun loadLibrary(file: String): ((symbol: String) -> COpaquePointer?)? = dlopen(file, RTLD_NOW or RTLD_LOCAL)?.let { library -> { dlsym(library, it) } }
