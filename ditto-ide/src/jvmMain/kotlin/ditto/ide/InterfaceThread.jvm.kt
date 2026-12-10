package ditto.ide

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.swing.Swing

internal actual val interfaceThread: CoroutineDispatcher get() = Dispatchers.Swing
