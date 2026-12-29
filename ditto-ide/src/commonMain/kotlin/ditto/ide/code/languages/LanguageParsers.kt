package ditto.ide.code.languages

import ditto.ide.AnalysisServices
import ditto.ide.LanguageServices
import ditto.ide.code.FoldRegion
import ditto.ide.code.FoldingProvider
import ditto.ide.code.LanguageFolding
import ditto.ide.code.LanguageFoldingCodec
import ditto.ide.canWait
import ditto.ide.runBlockingDesktop

/** What languages take from the parsers a program has: Kotlin's own, where its analysis runs, and IntelliJ IDEA's YAML lexer. */
object LanguageParsers {
    private val kotlin by lazy { ServiceFolding("kotlin", AnalysisServices.of(LanguageFoldingCodec, LanguageFoldingCodec.IMPLEMENTATION)) }

    // Asked each time: a program may give its JVM part after Kotlin was first read.
    val kotlinFolding: FoldingProvider? get() = if (AnalysisServices.available) kotlin else null

    /** The extensions of the files of the Kotlin dialects on the class path. */
    val kotlinDialectExtensions: List<String> get() = LanguageServices.kotlinDialectExtensions

    val yamlFolding: FoldingProvider? get() = ditto.ide.yaml.YamlFolding
}

/** [language]'s folding as the program's analysis finds it ([LanguageFolding]). */
internal class ServiceFolding(private val language: String, private val folding: LanguageFolding) : FoldingProvider {
    /** None in a page, whose one thread can't wait for its worker: [found] has them. */
    override fun regions(text: CharSequence): List<FoldRegion> = if (canWait) runBlockingDesktop { found(text) } else emptyList()

    override suspend fun found(text: CharSequence): List<FoldRegion> = folding.regions(language, text.toString())
}
