package ditto.ide

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.swing.Swing

actual val interfaceThread: CoroutineDispatcher get() = Dispatchers.Swing
