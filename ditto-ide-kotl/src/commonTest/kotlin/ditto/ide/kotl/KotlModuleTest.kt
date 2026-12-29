package ditto.ide.kotl

import ditto.ide.code.kotlin.KotlinDialectFiles
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Fallback in-process kotl intelligence rules for dialects, `.kotl` scripts, and ordinary Kotlin files. */
class KotlModuleTest {
    @AfterTest
    fun none() = KotlinDialectFiles.install(emptyList())

    @Test
    fun kotlsAnalyserSaysNothingOfADialect() {
        KotlinDialectFiles.install(listOf(KotlinDialectFiles("Ink", "ink")))
        assertNull(KotlModule.localIntelligence("Blur.ink"))
        assertNotNull(KotlModule.localIntelligence("hello.kotl"))
    }

    @Test
    fun kotlsAnalyserFindsNoMistakesInKotlinFiles() {
        val kotlin = "package game\n\nimport moonlit.api.Asset\n\nclass Tour(val asset: Asset)\n"
        assertTrue(assertNotNull(KotlModule.localIntelligence("tour.kotl")).diagnose(kotlin).isNotEmpty(), "no Kotlin it can read")
        for (name in listOf("Tour.kt", "build.gradle.kts", "Untitled-1")) {
            val local = assertNotNull(KotlModule.localIntelligence(name))
            assertEquals(emptyList(), local.diagnose(kotlin), name)
            assertTrue(local.complete("pr", 0, 2).any { it.text == "println" }, name)
        }
        assertTrue(assertNotNull(KotlModule.localIntelligence("a.KOTL")).diagnose("val x = unknownSymbol + 1").isNotEmpty())
    }
}
