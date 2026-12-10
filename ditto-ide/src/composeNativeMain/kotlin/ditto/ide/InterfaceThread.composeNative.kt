package ditto.ide

import androidx.compose.ui.util.DesktopNativeMainThread
import kotlinx.coroutines.CoroutineDispatcher

internal actual val interfaceThread: CoroutineDispatcher get() = DesktopNativeMainThread.dispatcher
