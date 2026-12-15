package ditto.ide.lsp

import ditto.ide.code.LockedMap
import ditto.ide.code.onProgramEnd
import ditto.ide.schema.wallClockMillis
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import toolkit.files.FilePath

/**
 * The servers of one [kind], one for each project directory, started as the first of its files opens; one that stopped
 * is started again only [RETRY_MILLIS] after it was started. Each is asked to exit with the program.
 */
class LanguageServers(val kind: ServerKind) {
    private val servers = LockedMap<FilePath, LanguageServerClient>()
    private val starting = SynchronizedObject()

    init {
        onProgramEnd { closeAll() }
    }

    /** The server for the project at [root], started where none runs; null where none can be (not installed, failed lately). */
    suspend fun start(root: FilePath): LanguageServerClient? = withContext(Dispatchers.IO) {
        synchronized(starting) {
            val old = servers[root]
            if (old != null && (old.alive || wallClockMillis() - old.startedAt < RETRY_MILLIS)) return@withContext old
            old?.close()
            LanguageServerClient(root, kind).also { servers[root] = it; it.begin() }
        }
    }

    /** The running server for the project at [root]; null where none runs. */
    fun running(root: FilePath): LanguageServerClient? = servers[root]?.takeIf { it.alive }

    /** Stops every server, as the program closes. */
    fun closeAll() {
        for (server in servers.values) server.close()
        servers.clear()
    }

    companion object {
        const val RETRY_MILLIS = 30_000L
    }
}
