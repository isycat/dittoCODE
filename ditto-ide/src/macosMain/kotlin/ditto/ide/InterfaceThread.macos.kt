package ditto.ide

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

actual val interfaceThread: CoroutineDispatcher get() = Dispatchers.Main
