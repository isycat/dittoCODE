package ditto.ide.module

import androidx.compose.ui.util.DesktopNativeMainThread

internal actual fun interfaceRuns() {
    while (DesktopNativeMainThread.hasWork) DesktopNativeMainThread.runs()
}
