package ditto.ide.app

import androidx.compose.ui.util.DesktopNativeMainThread
import kotlinx.coroutines.CoroutineDispatcher

internal actual val sceneDispatcher: CoroutineDispatcher get() = DesktopNativeMainThread.dispatcher

// The tests run on the main thread, whose loop a window would run.
internal actual fun <T> onInterface(work: () -> T): T {
    while (DesktopNativeMainThread.hasWork) DesktopNativeMainThread.runs()
    return work()
}
