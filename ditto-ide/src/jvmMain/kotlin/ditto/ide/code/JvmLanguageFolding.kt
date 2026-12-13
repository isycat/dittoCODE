package ditto.ide.code

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** [LanguageFolding] on the JVM: each language's own folding ([Language.folding]), for the native program. */
class JvmLanguageFolding : LanguageFolding {
    override suspend fun regions(language: String, text: String): List<FoldRegion> {
        val folding = Language.all.firstOrNull { it.id == language }?.folding ?: return emptyList()
        return withContext(Dispatchers.Default) { folding.regions(text) }
    }
}
