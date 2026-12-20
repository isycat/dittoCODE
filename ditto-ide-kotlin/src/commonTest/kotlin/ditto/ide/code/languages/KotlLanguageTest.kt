package ditto.ide.code.languages

import ditto.ide.code.LineTokens
import ditto.ide.modules.KotlinModule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class KotlLanguageTest {
    @Test
    fun kotlExtensionIsRecognisedAndHighlighted() {
        assertTrue("kotl" in KotlinLanguage.extensions)
        assertEquals("kotl", KotlinModule.nameIn(KotlinLanguage, "hello.kotl"))
        assertEquals("kotl", KotlinModule.nameIn(KotlinLanguage, "SCRIPT.KOTL"))
        assertEquals("Kotlin", KotlinModule.nameIn(KotlinLanguage, "Main.kt"))

        val lexer = KotlinLanguage.lexer()
        val tokens = LineTokens()
        lexer.line("fun greet(name: String) = \"Hello, \$name!\"", lexer.start, tokens)
        assertTrue(tokens.size > 0)
    }
}
