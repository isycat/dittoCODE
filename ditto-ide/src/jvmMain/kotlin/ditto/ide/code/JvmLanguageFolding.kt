package ditto.ide.code

import ditto.ide.code.kotlin.KotlinFolding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** [LanguageFolding] on the JVM: Kotlin's, by its own parser. Every other language's folding is common code. */
class JvmLanguageFolding : LanguageFolding {
    override suspend fun regions(language: String, text: String): List<FoldRegion> = withContext(Dispatchers.Default) { KotlinFolding.regions(text) }
}
