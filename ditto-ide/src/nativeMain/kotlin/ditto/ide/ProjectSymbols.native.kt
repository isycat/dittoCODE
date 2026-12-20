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
import kotlinx.coroutines.launch
import toolkit.files.FilePath

/**
 * The declarations of the project in [root] for Go to Symbol, natively: its Kotlin as the JVM the program starts inside
 * itself reads it ([KotlinSymbolsService]), as the JVM program's ProjectSymbols reads it there; its Rust as
 * rust-analyzer finds it ([RustSymbols]).
 */
internal class ProjectSymbols private constructor(private val root: FilePath, private val kotlinService: () -> KotlinSymbolsService?) : SymbolSource {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val counted = MutableStateFlow(0)
    override val changes: StateFlow<Int> = counted
    private var following: Job? = null

    override fun refresh() {
        scope.launch { kotlinService()?.read(root.text) }
        scope.launch { RustSymbols.start(root) { counted.value++ } }
        if (following?.isActive == true) return
        following = scope.launch {
            val kotlin = kotlinService() ?: return@launch
            var seen = 0L
            while (true) {
                seen = kotlin.next(root.text, seen)
                counted.value++
            }
        }
    }

    override fun find(pattern: String): Flow<List<CodeSymbol>> = flow {
        val kotlin = kotlinService()?.find(root.text, pattern)?.map { declared ->
            val (mark, tint) = KotlinCompletion.mark(declared.kind)
            CodeSymbol(declared.name, mark, tint, declared.container, FilePath.of(declared.file), Place(declared.line, declared.column))
        }.orEmpty()
        emit(kotlin)
        val rust = RustSymbols.find(root, pattern)
        if (rust.isNotEmpty()) emit(kotlin + rust)
    }

    companion object {
        private val service: KotlinSymbolsService? by lazy { jvmPart.service(KotlinSymbolsCodec, KotlinSymbolsCodec.IMPLEMENTATION) }
        private val lock = SynchronizedObject()
        private val sources = HashMap<FilePath, ProjectSymbols>()

        /** The one for [root]'s project, which every window of it shares; null where the program carries no JVM. */
        fun of(root: FilePath): ProjectSymbols? {
            if (!jvmPart.carried) return null
            return synchronized(lock) { sources.getOrPut(root) { ProjectSymbols(root) { service } } }
        }
    }
}
