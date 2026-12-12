package ditto.ide.code.languages

import ditto.ide.JvmPart
import ditto.ide.code.FoldRegion
import ditto.ide.code.FoldingProvider
import ditto.ide.code.LanguageFolding
import ditto.ide.code.LanguageFoldingCodec
import kotlinx.coroutines.runBlocking

internal actual object LanguageParsers {
    // Kotlin's and Rust's parsers run in the JVM the program starts inside itself; YAML's here.
    private val folding: LanguageFolding? by lazy { JvmPart.service(LanguageFoldingCodec, LanguageFoldingCodec.IMPLEMENTATION) }

    actual val kotlinFolding: FoldingProvider? by lazy { folding?.let { JvmFolding("kotlin", it) } }

    actual val kotlinDialectExtensions: List<String> get() = emptyList()

    actual val rustFolding: FoldingProvider? by lazy { folding?.let { JvmFolding("rust", it) } }

    actual val yamlFolding: FoldingProvider? get() = ditto.ide.yaml.YamlFolding
}

/**
 * [language]'s folding as the JVM finds it. A provider is asked off the interface's thread ([FoldingProvider]), which
 * waits here for the JVM's answer.
 */
private class JvmFolding(private val language: String, private val folding: LanguageFolding) : FoldingProvider {
    override fun regions(text: CharSequence): List<FoldRegion> = runBlocking { folding.regions(language, text.toString()) }
}
