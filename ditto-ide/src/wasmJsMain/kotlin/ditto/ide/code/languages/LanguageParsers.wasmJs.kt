package ditto.ide.code.languages

import ditto.ide.code.FoldRegion
import ditto.ide.code.FoldingProvider
import ditto.ide.code.LanguageFoldingCodec
import ditto.ide.code.kotlin.PageKotlin
import ditto.ide.code.kotlin.PageWorker
import ditto.ide.code.kotlin.kotlinInPage

actual object LanguageParsers {
    actual val kotlinFolding: FoldingProvider? = if (kotlinInPage) KotlinInWorker else null
    actual val kotlinDialectExtensions: List<String> = emptyList()
    actual val yamlFolding: FoldingProvider? get() = ditto.ide.yaml.YamlFolding
}

/** Kotlin's folding as the desktop's parser finds it, in the page's worker: nothing on the page's own thread, which can't wait. */
private object KotlinInWorker : FoldingProvider {
    private val folding = LanguageFoldingCodec.client(PageWorker.service(PageKotlin.FOLDING))

    override fun regions(text: CharSequence): List<FoldRegion> = emptyList()

    override suspend fun found(text: CharSequence): List<FoldRegion> = folding.regions("kotlin", text.toString())
}
