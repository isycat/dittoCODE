package ditto.ide

import kotlinx.coroutines.CoroutineDispatcher

/**
 * The interface's thread, where the documents and their views change: Swing's event thread on the JVM, the native
 * program's main thread natively (its event loop's queue on Linux and Windows, Dispatchers.Main on macOS).
 */
internal expect val interfaceThread: CoroutineDispatcher
