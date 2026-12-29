package ditto.ide.app

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import platform.Foundation.NSDate
import platform.Foundation.NSRunLoop
import platform.Foundation.runUntilDate

internal actual val sceneDispatcher: CoroutineDispatcher get() = Dispatchers.Main

// The tests run on the main thread, whose loop a window would run.
internal actual fun <T> onInterface(work: () -> T): T {
    NSRunLoop.mainRunLoop.runUntilDate(NSDate())
    return work()
}
