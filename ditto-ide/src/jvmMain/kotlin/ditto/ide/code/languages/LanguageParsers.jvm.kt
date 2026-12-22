package ditto.ide.code.languages

import ditto.ide.code.FoldingProvider

actual object LanguageParsers {
    actual val kotlinFolding: FoldingProvider? get() = ditto.ide.code.kotlin.KotlinFolding

    actual val kotlinDialectExtensions: List<String> get() = ditto.ide.code.kotlin.KotlinDialects.extensions

    actual val yamlFolding: FoldingProvider? get() = ditto.ide.yaml.YamlFolding
}
