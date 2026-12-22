package ditto.ide.app

import com.isycat.editormodule.host.DesktopHost
import com.isycat.editormodule.host.HostPlatform
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.swing.Swing
import toolkit.files.FilePath
import java.awt.EventQueue

internal actual fun pictureDirectory(): FilePath = FilePath.of(System.getenv("DITTO_IDE_PICTURES")).resolve("jvm")

internal actual fun picturePlatform(): HostPlatform = DesktopHost(Dispatchers.Unconfined)

internal actual val sceneDispatcher: CoroutineDispatcher get() = Dispatchers.Swing

internal actual fun <T> onInterface(work: () -> T): T {
    if (EventQueue.isDispatchThread()) return work()
    var result: Result<T>? = null
    EventQueue.invokeAndWait { result = runCatching(work) }
    return result!!.getOrThrow()
}
