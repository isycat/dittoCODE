package ditto.ide.module

import com.isycat.editormodule.host.HostPlatform
import com.isycat.editormodule.host.NativeHost
import kotlinx.coroutines.Dispatchers
import toolkit.files.FilePath
import toolkit.files.Preferences

internal actual fun testPlatform(): HostPlatform = NativeHost(Dispatchers.Unconfined)

internal actual fun testPreferences(directory: FilePath): Preferences = Preferences(directory)
