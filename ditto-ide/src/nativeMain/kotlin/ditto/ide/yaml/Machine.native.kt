package ditto.ide.yaml

import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.Platform

@OptIn(ExperimentalNativeApi::class)
internal actual fun availableProcessors(): Int = Platform.getAvailableProcessors()

internal actual fun isStackOverflow(failure: Error): Boolean = false
