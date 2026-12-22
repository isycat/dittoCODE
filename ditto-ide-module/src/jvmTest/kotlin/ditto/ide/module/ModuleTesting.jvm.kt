package ditto.ide.module

import com.isycat.editormodule.host.DesktopHost
import com.isycat.editormodule.host.HostPlatform
import kotlinx.coroutines.Dispatchers
import toolkit.files.FilePath
import toolkit.files.Preferences
import toolkit.files.filePath
import toolkit.files.path
import java.nio.file.Path

internal actual fun testPlatform(): HostPlatform = DesktopHost(Dispatchers.Unconfined)

internal actual fun testPreferences(directory: FilePath): Preferences = Preferences(directory.path)

// AWT has a thread of its own for it.
internal actual fun interfaceRuns() = Unit

/** [DirectoryHost] in a directory Java names. */
internal fun DirectoryHost(directory: Path): DirectoryHost = DirectoryHost(directory.filePath)

internal fun DirectoryHost.open(file: Path) = open(file.filePath)
