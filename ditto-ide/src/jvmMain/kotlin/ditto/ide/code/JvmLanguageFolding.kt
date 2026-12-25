package ditto.ide.code

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** [LanguageFolding] on the JVM: each language's own folding ([Language.folding]) by the language's id, for the native program. */
class JvmLanguageFolding(
    private val folding: (language: String) -> FoldingProvider? = { id -> Language.all.firstOrNull { it.id == id }?.folding },
) : LanguageFolding {
    override suspend fun regions(language: String, text: String): List<FoldRegion> {
        val folding = folding(language) ?: return emptyList()
        return withContext(Dispatchers.Default) { folding.regions(text) }
    }
}
