package ditto.ide.code.languages

import ditto.ide.code.FoldingProvider
import ditto.ide.code.ProviderFolding

internal actual object LanguageParsers {
    actual val kotlinFolding: FoldingProvider? get() = ditto.ide.code.kotlin.KotlinFolding

    actual val kotlinDialectExtensions: List<String> get() = ditto.ide.code.kotlin.KotlinDialects.extensions

    // The native library loads as the first Rust file folds, not as the languages are listed, so one that cannot load
    // fails that folding alone, as folding says.
    actual val rustFolding: FoldingProvider? = ProviderFolding { ditto.ide.code.rust.RustSyntax.lineFolds(it) }

    actual val yamlFolding: FoldingProvider? get() = ditto.ide.yaml.YamlFolding
}
