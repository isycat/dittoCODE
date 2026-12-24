package ditto.ide.code.languages

import ditto.ide.code.LineTokens
import ditto.ide.code.kotlin.KotlinDialectFiles
import ditto.ide.modules.KotlinModule
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The Kotlin dialects a program names ([KotlinDialectFiles]), on every platform the editor is built for. */
class KotlinDialectFilesTest {
    @AfterTest
    fun none() = KotlinDialectFiles.install(emptyList())

    @Test
    fun aDialectsFilesAreKotlinUnderItsOwnName() {
        assertFalse("ink" in KotlinLanguage.extensions)
        KotlinDialectFiles.install(listOf(KotlinDialectFiles("Ink", "ink", "INK2"), KotlinDialectFiles("Glow", "glow")))
        assertTrue(KotlinLanguage.extensions.containsAll(listOf("kt", "kts", "kotl", "ink", "ink2", "glow")))
        assertEquals("Ink", KotlinModule.nameIn(KotlinLanguage, "Blur.ink"))
        assertEquals("Ink", KotlinModule.nameIn(KotlinLanguage, "Blur.INK2"))
        assertEquals("Glow", KotlinModule.nameIn(KotlinLanguage, "a.b.glow"))
        assertEquals("Kotlin", KotlinModule.nameIn(KotlinLanguage, "Main.kt"))
        assertEquals("kotl", KotlinModule.nameIn(KotlinLanguage, "hello.kotl"))
        assertTrue(KotlinLanguage.lexer().let { lexer -> LineTokens().also { lexer.line("val name = \"text\"", lexer.start, it) } }.size > 1)
    }

    @Test
    fun kotlinsOwnFilesStayKotlins() {
        KotlinDialectFiles.install(listOf(KotlinDialectFiles("Mine", "kt", "kts", "mine")))
        assertNull(KotlinDialectFiles.of("Main.kt"))
        assertNull(KotlinDialectFiles.of("build.gradle.kts"))
        assertEquals("Mine", KotlinDialectFiles.of("a.mine")?.displayName)
        assertEquals(1, KotlinLanguage.extensions.count { it == "kt" })
    }

    @Test
    fun kotlsAnalyserSaysNothingOfADialect() {
        KotlinDialectFiles.install(listOf(KotlinDialectFiles("Ink", "ink")))
        assertNull(KotlinModule.localIntelligence("Blur.ink"))
        assertNotNull(KotlinModule.localIntelligence("hello.kotl"))
    }

    @Test
    fun kotlsAnalyserFindsNoMistakesInKotlinFiles() {
        val kotlin = "package game\n\nimport moonlit.api.Asset\n\nclass Tour(val asset: Asset)\n"
        assertTrue(assertNotNull(KotlinModule.localIntelligence("tour.kotl")).diagnose(kotlin).isNotEmpty(), "no Kotlin it can read")
        for (name in listOf("Tour.kt", "build.gradle.kts", "Untitled-1")) {
            val local = assertNotNull(KotlinModule.localIntelligence(name))
            assertEquals(emptyList(), local.diagnose(kotlin), name)
            assertTrue(local.complete("pr", 0, 2).any { it.text == "println" }, name)
        }
        assertTrue(assertNotNull(KotlinModule.localIntelligence("a.KOTL")).diagnose("val x = unknownSymbol + 1").isNotEmpty())
    }

    @Test
    fun anExtensionHasNoDot() {
        assertFailsWith<IllegalArgumentException> { KotlinDialectFiles("Ink", ".ink") }
        assertFailsWith<IllegalArgumentException> { KotlinDialectFiles("Ink") }
    }
}
