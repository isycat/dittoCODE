package ditto.ide.yaml

import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.Platform

@OptIn(ExperimentalNativeApi::class)
internal actual fun availableProcessors(): Int = Platform.getAvailableProcessors()

internal actual fun isStackOverflow(failure: Throwable): Boolean = false

// About 10 KB of stack a level in a debug build (12-11, linuxX64): 64 levels stay near 640 KB, inside the smallest stack
// a native thread has, Windows' 1 MB main thread (128 levels overran it: the mingwX64 test process ended, IDE-131).
internal actual val nestingLimit: Int = 64
