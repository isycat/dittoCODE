package ditto.ide

import ditto.ide.code.Place
import ditto.ide.code.kotlin.KotlinSymbolsCodec
import ditto.ide.code.kotlin.KotlinSymbolsService
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import toolkit.files.FilePath
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

/**
 * The declarations of the project in [root] for Go to Symbol: its Kotlin as [kotlin] reads it, where the program has it,
 * and its Rust as rust-analyzer finds it (`workspace/symbol`) for each of its Cargo workspaces it runs for, one for the
 * directory's own started where it is one.
 */
internal class ProjectSymbols(private val root: FilePath, private val kotlin: KotlinSymbolsService?) : SymbolSource {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val counted = MutableStateFlow(0)
    override val changes: StateFlow<Int> = counted
    private var reading: Job? = null
    private var starting: Job? = null

    override fun refresh() {
        if (kotlin != null && reading?.isActive != true) reading = scope.launch { read(kotlin) }
        if (starting?.isActive != true) starting = scope.launch { RustSymbols.start(root) { more() } }
    }

    private suspend fun read(kotlin: KotlinSymbolsService) {
        kotlin.read(root.text)
        var told = TimeSource.Monotonic.markNow()
        while (kotlin.readOn(root.text)) if (told.elapsedNow() > PROGRESS) {
            more()
            told = TimeSource.Monotonic.markNow()
        }
        more()
    }

    private fun more() = counted.update { it + 1 }

    override fun find(pattern: String): Flow<List<CodeSymbol>> = flow {
        val kotlin = kotlin?.find(root.text, pattern).orEmpty().map { declared ->
            val (mark, tint) = KotlinCompletion.mark(declared.kind)
            CodeSymbol(declared.name, mark, tint, declared.container, FilePath.of(declared.file), Place(declared.line, declared.column))
        }
        emit(kotlin)
        val rust = RustSymbols.find(root, pattern)
        if (rust.isNotEmpty()) emit(kotlin + rust)
    }.flowOn(Dispatchers.Default)

    companion object {
        /** How often what was found so far is looked through again as more is read. */
        private val PROGRESS = 200.milliseconds

        private val service by lazy { AnalysisServices.of(KotlinSymbolsCodec, KotlinSymbolsCodec.IMPLEMENTATION) }
        private val lock = SynchronizedObject()
        private val sources = HashMap<FilePath, ProjectSymbols>()

        /** The one for [root]'s project, which every window of it shares; null where the program can't read Kotlin. */
        fun of(root: FilePath): ProjectSymbols? =
            if (AnalysisServices.available) synchronized(lock) { sources.getOrPut(root) { ProjectSymbols(root, service) } } else null
    }
}
