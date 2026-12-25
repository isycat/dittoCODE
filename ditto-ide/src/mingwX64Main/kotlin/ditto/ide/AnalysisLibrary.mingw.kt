@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package ditto.ide

import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.convert
import kotlinx.cinterop.reinterpret
import platform.windows.GetProcAddress
import platform.windows.LOAD_WITH_ALTERED_SEARCH_PATH
import platform.windows.LoadLibraryExW

// What it links is looked for beside it, not beside the program.
internal actual fun loadLibrary(file: String): ((symbol: String) -> COpaquePointer?)? =
    LoadLibraryExW(file, null, LOAD_WITH_ALTERED_SEARCH_PATH.convert())?.let { library -> { GetProcAddress(library, it)?.reinterpret() } }
