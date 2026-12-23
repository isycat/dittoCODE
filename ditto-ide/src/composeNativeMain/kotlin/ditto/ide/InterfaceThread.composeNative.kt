package ditto.ide

import androidx.compose.ui.util.DesktopNativeMainThread
import kotlinx.coroutines.CoroutineDispatcher

actual val interfaceThread: CoroutineDispatcher get() = DesktopNativeMainThread.dispatcher
