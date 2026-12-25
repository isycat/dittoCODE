@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package ditto.ide.app

import com.isycat.editormodule.host.HostPlatform
import com.isycat.editormodule.host.NativeHost
import ditto.ide.Disk
import kotlinx.coroutines.Dispatchers
import toolkit.files.FilePath
import toolkit.files.programDirectory

internal actual fun pictureDirectory(): FilePath = FilePath.of(checkNotNull(Disk.environment("DITTO_IDE_PICTURES"))).resolve("native")

// The interface's fonts from beside the test's executable, as a native program reads them.
internal actual fun picturePlatform(): HostPlatform = NativeHost(Dispatchers.Unconfined).also {
    fun read(path: String) = checkNotNull(Disk.bytes(programDirectory()!!.resolve(path))) { "$path is not beside the test" }
    toolkit.ui.useSymbolFont(read("fonts/toolkit-symbols.ttf"))
    toolkit.ui.useDittoFonts { read("ditto-fonts/$it") }
}
