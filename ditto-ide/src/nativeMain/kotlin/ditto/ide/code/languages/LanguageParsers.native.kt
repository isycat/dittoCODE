package ditto.ide.code.languages

import ditto.ide.jvmPart
import ditto.ide.code.FoldRegion
import ditto.ide.code.FoldingProvider
import ditto.ide.code.LanguageFolding
import ditto.ide.code.LanguageFoldingCodec
import kotlinx.coroutines.runBlocking

actual object LanguageParsers {
    // Kotlin's parser runs in the JVM the program starts inside itself; YAML's here.
    // The JVM is never booted just to ask whether folding exists: only when a fold pass actually runs off-thread.
    private val folding: LanguageFolding? by lazy { jvmPart.service(LanguageFoldingCodec, LanguageFoldingCodec.IMPLEMENTATION) }

    private val kotlin = JvmFolding("kotlin") { folding }

    // Asked each time: the program may give its JVM part after Kotlin was first read.
    actual val kotlinFolding: FoldingProvider? get() = if (jvmPart.carried) kotlin else null

    actual val kotlinDialectExtensions: List<String> get() = emptyList()

    actual val yamlFolding: FoldingProvider? get() = ditto.ide.yaml.YamlFolding
}

/**
 * [language]'s folding as the JVM finds it. A provider is asked off the interface's thread ([FoldingProvider]), which
 * waits here for the JVM's answer.
 */
private class JvmFolding(private val language: String, private val folding: () -> LanguageFolding?) : FoldingProvider {
    override fun regions(text: CharSequence): List<FoldRegion> =
        folding()?.let { service -> runBlocking { service.regions(language, text.toString()) } }.orEmpty()
}
