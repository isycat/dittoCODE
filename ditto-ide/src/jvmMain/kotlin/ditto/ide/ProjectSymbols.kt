package ditto.ide

import androidx.compose.ui.graphics.Color
import ditto.ide.code.SymbolMatch
import ditto.ide.code.kotlin.KotlinSymbols
import ditto.ide.code.rust.RustAnalyzer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull
import toolkit.files.FilePath
import toolkit.files.filePath
import toolkit.files.path
import java.nio.file.Files
import java.nio.file.Path

/**
 * The declarations of the project in [root] for Go to Symbol: its Kotlin as [KotlinSymbols] reads it, and its Rust as
 * rust-analyzer finds it (`workspace/symbol`) for each of its Cargo workspaces it runs for, one for the directory's own
 * started where it is one.
 */
internal class ProjectSymbols(private val root: Path) : SymbolSource {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val counted = MutableStateFlow(0)
    override val changes: StateFlow<Int> = counted
    private var reading: Job? = null

    override fun refresh() {
        if (reading?.isActive == true) return
        reading = scope.launch {
            launch { runInterruptible { KotlinSymbols.read(root) { counted.value++ } } }
            RustSymbols.start(root.filePath) { counted.value++ }
        }
    }

    override fun find(pattern: String): Flow<List<CodeSymbol>> = flow {
        val kotlin = KotlinSymbols.find(root) { SymbolMatch.indices(it, pattern) != null }.map { (file, declared) ->
            val (mark, tint) = KotlinCompletion.mark(declared.kind)
            CodeSymbol(declared.name, mark, tint, declared.container, file.filePath, ditto.ide.code.Place(declared.line, declared.column))
        }
        emit(kotlin)
        val rust = RustSymbols.find(root.filePath, pattern)
        if (rust.isNotEmpty()) emit(kotlin + rust)
    }.flowOn(Dispatchers.IO)

    companion object {
        /** A protocol SymbolKind's letter and colour, as Rust's completion list marks its kinds. */
        fun rustMark(kind: Int): Pair<String, Color> = ditto.ide.symbolMark(kind)

        private val sources = java.util.concurrent.ConcurrentHashMap<Path, ProjectSymbols>()

        /** The one for [root]'s project, which every window of it shares. */
        fun of(root: FilePath): ProjectSymbols {
            val at = root.path.toAbsolutePath().normalize()
            return sources.getOrPut(at) { ProjectSymbols(at) }
        }
    }
}
