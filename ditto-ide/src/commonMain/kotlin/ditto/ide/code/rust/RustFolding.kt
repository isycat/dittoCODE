package ditto.ide.code.rust

import ditto.ide.code.FoldingProvider
import ditto.ide.code.ProviderFolding
import ditto.ide.library.ParserLibrary

/**
 * Rust folded as rust-analyzer's language server folds it for VS Code: its own folding over its own parser, in the native
 * IDE library (ditto-ide-native); null in a page whose program did not start it. The library loads as the first Rust file
 * folds, not as the languages are listed, so one that cannot load fails that folding alone, as folding says.
 */
val rustFolding: FoldingProvider? get() = folding.takeIf { ParserLibrary.available }

private val folding = ProviderFolding { text ->
    ParserLibrary.rustLineFolds(text.encodeToByteArray()) ?: error("rust-analyzer could not fold this text")
}
