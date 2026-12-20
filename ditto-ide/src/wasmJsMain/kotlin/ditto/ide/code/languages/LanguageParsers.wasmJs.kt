package ditto.ide.code.languages

import ditto.ide.code.FoldingProvider

actual object LanguageParsers {
    actual val kotlinFolding: FoldingProvider? = null
    actual val kotlinDialectExtensions: List<String> = emptyList()
    actual val rustFolding: FoldingProvider? = null
    actual val yamlFolding: FoldingProvider? get() = ditto.ide.yaml.YamlFolding
}
