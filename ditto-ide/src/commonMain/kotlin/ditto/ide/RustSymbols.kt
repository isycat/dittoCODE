package ditto.ide

import ditto.ide.code.rust.RustAnalyzer
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import toolkit.files.FilePath

/** A project's Rust declarations for Go to Symbol, as rust-analyzer finds them (`workspace/symbol`). */
internal object RustSymbols {
    /** How long a rust-analyzer's answer is waited for. */
    private const val MILLIS = 5_000L

    /** Starts rust-analyzer for [root]'s own Cargo package, if it is one; [loaded] once it has loaded, if it had not. */
    suspend fun start(root: FilePath, loaded: () -> Unit) {
        val cargo = root.resolve("Cargo.toml")
        if (!Disk.isFile(cargo)) return
        val server = RustAnalyzer.start(cargo) ?: return
        if (!server.loaded.value) {
            server.loaded.first { it }
            loaded()
        }
    }

    /** What matches [pattern] in each Cargo workspace a rust-analyzer runs for under [root]. */
    suspend fun find(root: FilePath, pattern: String): List<CodeSymbol> {
        val found = ArrayList<CodeSymbol>()
        for (server in RustAnalyzer.runningIn(root)) {
            for (symbol in withTimeoutOrNull(MILLIS) { server.symbols(pattern.filter { it != ' ' && it != '*' }) }.orEmpty()) {
                val (mark, tint) = symbolMark(symbol.kind)
                found += CodeSymbol(symbol.name, mark, tint, symbol.container, symbol.file, symbol.place)
            }
        }
        return found.distinctBy { Triple(it.file, it.place, it.name) }
    }
}
