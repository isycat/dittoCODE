package ditto.ide.yaml

import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.Platform

@OptIn(ExperimentalNativeApi::class)
internal actual fun availableProcessors(): Int = Platform.getAvailableProcessors()

internal actual fun isStackOverflow(failure: Error): Boolean = false

// About 10 KB of stack a level in a debug build (12-11, linuxX64): 128 levels stay near 1 MB, inside every native thread's stack.
internal actual val nestingLimit: Int = 128
