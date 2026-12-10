package ditto.ide

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

internal actual val interfaceThread: CoroutineDispatcher get() = Dispatchers.Main
