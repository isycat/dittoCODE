package ditto.ide.code.kotlin

import ditto.ide.code.SymbolMatch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap

/** [KotlinSymbolsService] on the JVM: [KotlinSymbols], for the native program. */
class JvmKotlinSymbols : KotlinSymbolsService {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val reading = ConcurrentHashMap<Path, Job>()
    private val counts = ConcurrentHashMap<Path, MutableStateFlow<Long>>()

    private fun count(root: Path) = counts.getOrPut(root) { MutableStateFlow(ditto.ide.gradle.GradleBuilds.FIRST) }

    private fun pathOf(root: String) = Path.of(root).toAbsolutePath().normalize()

    override suspend fun read(root: String) {
        val at = pathOf(root)
        val counted = count(at)
        reading.compute(at) { _, job ->
            job?.takeIf { it.isActive } ?: scope.launch { runInterruptible { KotlinSymbols.read(at) { counted.value++ } } }
        }
    }

    override suspend fun next(root: String, seen: Long): Long = count(pathOf(root)).first { it > seen }

    override suspend fun find(root: String, pattern: String): List<KotlinDeclared> =
        KotlinSymbols.find(pathOf(root)) { SymbolMatch.indices(it, pattern) != null }.map { (file, declared) ->
            KotlinDeclared(file.toString(), declared.name, declared.kind, declared.container, declared.line, declared.column)
        }
}
