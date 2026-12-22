@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package ditto.ide.app

import com.isycat.editormodule.host.HostPlatform
import com.isycat.editormodule.host.NativeHost
import ditto.ide.Disk
import kotlinx.coroutines.Dispatchers
import toolkit.files.FilePath
import toolkit.files.programDirectory

internal actual fun pictureDirectory(): FilePath = FilePath.of(checkNotNull(Disk.environment("DITTO_IDE_PICTURES"))).resolve("native")

// Toolkit Symbols from beside the test's executable, as a native program reads it.
internal actual fun picturePlatform(): HostPlatform = NativeHost(Dispatchers.Unconfined).also {
    toolkit.ui.useSymbolFont(checkNotNull(Disk.bytes(programDirectory()!!.resolve("fonts/toolkit-symbols.ttf"))) { "Toolkit Symbols is not beside the test" })
}
