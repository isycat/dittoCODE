@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package ditto.ide.app

import com.isycat.editormodule.host.HostPlatform
import com.isycat.editormodule.host.NativeHost
import ditto.ide.Disk
import kotlinx.coroutines.Dispatchers
import toolkit.files.FilePath
import toolkit.files.programDirectory

internal actual fun pictureDirectory(): FilePath = FilePath.of(checkNotNull(Disk.environment("DITTO_IDE_PICTURES"))).resolve("native")

// The interface's fonts from beside the test's executable, as a native program reads them: once, before the first picture. The
// theme keeps the text styles of the fonts it was first drawn in, and takes other ones for a program's own family, which
// has no wide cut for the headings.
private val fontsRead by lazy {
    fun read(path: String) = checkNotNull(Disk.bytes(programDirectory()!!.resolve(path))) { "$path is not beside the test" }
    toolkit.ui.useSymbolFont(read("fonts/toolkit-symbols.ttf"))
    toolkit.ui.useDittoFonts { read("ditto-fonts/$it") }
}

internal actual fun picturePlatform(): HostPlatform = NativeHost(Dispatchers.Unconfined).also { fontsRead }
