package ditto.ide

import kotlinx.coroutines.CoroutineDispatcher

/**
 * The interface's thread, where the documents and their views change: Swing's event thread on the JVM, the native
 * program's main thread natively (its event loop's queue on Linux and Windows, Dispatchers.Main on macOS).
 */
internal expect val interfaceThread: CoroutineDispatcher

/**
 * Runs [block] on the interface's thread: what a composition reads is made there. State made on another thread while a
 * composition runs is newer than the composition's snapshot, and its reads there fail ("Reading a state that was created
 * after the snapshot was taken").
 */
suspend fun <T> onInterfaceThread(block: () -> T): T = kotlinx.coroutines.withContext(interfaceThread) { block() }
