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
            if (Files.isRegularFile(root.resolve("Cargo.toml"))) {
                val server = RustAnalyzer.start(root.resolve("Cargo.toml")) ?: return@launch
                if (!server.loaded.value) {
                    server.loaded.first { it }
                    counted.value++
                }
            }
        }
    }

    override fun find(pattern: String): Flow<List<CodeSymbol>> = flow {
        val kotlin = KotlinSymbols.find(root) { SymbolMatch.indices(it, pattern) != null }.map { (file, declared) ->
            val (mark, tint) = KotlinCompletion.mark(declared.kind)
            CodeSymbol(declared.name, mark, tint, declared.container, file.filePath, ditto.ide.code.Place(declared.line, declared.column))
        }
        emit(kotlin)
        val servers = RustAnalyzer.runningIn(root)
        if (servers.isEmpty()) return@flow
        val rust = ArrayList<CodeSymbol>()
        for (server in servers) {
            val found = withTimeoutOrNull(RUST_MILLIS) { server.symbols(pattern.filter { it != ' ' && it != '*' }) }.orEmpty()
            for (symbol in found) {
                val (mark, tint) = rustMark(symbol.kind)
                rust += CodeSymbol(symbol.name, mark, tint, symbol.container, symbol.file.filePath, symbol.place)
            }
        }
        emit(kotlin + rust.distinctBy { Triple(it.file, it.place, it.name) })
    }.flowOn(Dispatchers.IO)

    companion object {
        /** How long a rust-analyzer's answer is waited for. */
        private const val RUST_MILLIS = 5_000L

        /** A protocol SymbolKind's letter and colour, as Rust's completion list marks its kinds. */
        fun rustMark(kind: Int): Pair<String, Color> = when (kind) {
            5, 23 -> "S" to Color(0xFF6FD0C5) // class, struct
            11 -> "T" to Color(0xFF6FD0C5) // interface: a trait
            10 -> "E" to Color(0xFF6FD0C5) // enum
            26 -> "T" to Color(0xFF6FD0C5) // type parameter, type alias
            6, 9, 12 -> "f" to Color(0xFFC59BFF) // method, constructor, function
            7, 8 -> "p" to Color(0xFFE8C46A) // property, field
            22 -> "e" to Color(0xFFF2B07A) // enum member
            13 -> "v" to Color(0xFF8AB4FF) // variable
            14 -> "c" to Color(0xFFE8C46A) // constant
            2, 3, 4 -> "m" to Color(0xFF6FD0C5) // module, namespace, package
            19 -> "i" to Color(0xFF6FD0C5) // object: an impl block
            else -> "·" to Color(0xFFA3A7B3)
        }

        private val sources = java.util.concurrent.ConcurrentHashMap<Path, ProjectSymbols>()

        /** The one for [root]'s project, which every window of it shares. */
        fun of(root: FilePath): ProjectSymbols {
            val at = root.path.toAbsolutePath().normalize()
            return sources.getOrPut(at) { ProjectSymbols(at) }
        }
    }
}
