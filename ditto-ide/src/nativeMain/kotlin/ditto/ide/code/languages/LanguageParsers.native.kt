package ditto.ide.code.languages

import ditto.ide.code.FoldingProvider

internal actual object LanguageParsers {
    actual val kotlinFolding: FoldingProvider? get() = null

    actual val kotlinDialectExtensions: List<String> get() = emptyList()

    actual val rustFolding: FoldingProvider? get() = null

    actual val yamlFolding: FoldingProvider? get() = ditto.ide.yaml.YamlFolding
}
