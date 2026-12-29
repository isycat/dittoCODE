package ditto.ide.code

import ditto.ide.installTestLanguages
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/** Every language the code editor knows folds its regions (IDE-32, docs/languages.md); Kotlin's are found on a JVM alone. */
class LanguageFoldsTest {
    init {
        installTestLanguages()
    }

    @Test
    fun everyLanguagesRegionsFold() {
        for ((language, sample) in LanguageSamples.all) {
            val folding = language.folding
            if (!sample.folds) {
                assertEquals(null, folding, "$language has nothing to fold")
                continue
            }
            folding ?: fail("$language folds nothing")
            assertTrue(folding.regions(sample.text).isNotEmpty(), "$language folds its sample")
        }
    }
}
