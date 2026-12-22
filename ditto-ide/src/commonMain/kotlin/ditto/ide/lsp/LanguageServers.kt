package ditto.ide.lsp

import ditto.ide.code.LockedMap
import ditto.ide.code.onProgramEnd
import ditto.ide.schema.wallClockMillis
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import toolkit.files.FilePath

/**
 * The servers of one [kind], one for each project directory (as VS Code runs one for each workspace folder), started as
 * the first of its files opens; one that stopped is started again only [RETRY_MILLIS] after it was started. Each is asked
 * to exit with the program. As a language's [ServerAccess], every editor feature its server answers comes with it.
 */
open class LanguageServers(
    val kind: ServerKind, override val analysisName: String = "${kind.name}'s analysis",
    private val client: (FilePath, ServerKind) -> LanguageServerClient = ::LanguageServerClient,
) : ServerAccess {
    private val servers = LockedMap<FilePath, LanguageServerClient>()
    private val starting = SynchronizedObject()

    // The project directory of each file started on: its server.
    private val roots = LockedMap<FilePath, FilePath>()

    override fun running(file: FilePath): LanguageServerClient? = roots[file]?.let(::runningIn)

    override suspend fun start(file: FilePath, documents: ditto.ide.CodeDocuments): LanguageServerClient? {
        val root = roots[file] ?: documents.host.root
        roots[file] = root
        return startIn(root)
    }

    override fun lend(file: FilePath, server: LanguageServerClient) {
        if (roots[file] == null) roots[file] = server.root
    }

    init {
        onProgramEnd { closeAll() }
    }

    /** The server for the project at [root], started where none runs; null where none can be (not installed, failed lately). */
    suspend fun startIn(root: FilePath): LanguageServerClient? = withContext(ditto.ide.ioDispatcher) {
        synchronized(starting) {
            val old = servers[root]
            if (old != null && (old.alive || wallClockMillis() - old.startedAt < RETRY_MILLIS)) return@withContext old
            old?.close()
            client(root, kind).also { servers[root] = it; it.begin() }
        }
    }

    /** The running server for the project at [root]; null where none runs. */
    fun runningIn(root: FilePath): LanguageServerClient? = servers[root]?.takeIf { it.alive }

    /** Stops every server, as the program closes. */
    fun closeAll() {
        for (server in servers.values) server.close()
        servers.clear()
    }

    companion object {
        const val RETRY_MILLIS = 30_000L
    }
}
