package ditto.ide.code.kotlin

import ditto.ide.code.SymbolMatch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap

/** [KotlinSymbolsService] by [KotlinSymbols]. */
class JvmKotlinSymbols : KotlinSymbolsService {
    private val reading = ConcurrentHashMap<Path, Iterator<Path>>()

    private fun pathOf(root: String) = Path.of(root).toAbsolutePath().normalize()

    override suspend fun read(root: String) {
        val at = pathOf(root)
        reading.putIfAbsent(at, KotlinSymbols.reading(at).iterator())
    }

    override suspend fun readOn(root: String): Boolean = withContext(Dispatchers.IO) {
        val at = pathOf(root)
        val files = reading[at] ?: return@withContext false
        val until = System.nanoTime() + MOMENT_NANOS
        synchronized(files) {
            while (files.hasNext()) {
                files.next()
                if (System.nanoTime() > until) return@withContext true
            }
        }
        reading.remove(at, files)
        false
    }

    override suspend fun find(root: String, pattern: String): List<KotlinDeclared> = withContext(Dispatchers.Default) {
        KotlinSymbols.find(pathOf(root)) { SymbolMatch.indices(it, pattern) != null }.map { (file, declared) ->
            KotlinDeclared(file.toString(), declared.name, declared.kind, declared.container, declared.line, declared.column)
        }
    }

    private companion object {
        const val MOMENT_NANOS = 60_000_000L
    }
}
