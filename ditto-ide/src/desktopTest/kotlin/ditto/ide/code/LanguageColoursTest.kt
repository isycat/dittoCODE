package ditto.ide.code

import ditto.ide.installTestLanguages
import kotlin.test.Test
import kotlin.test.assertTrue

/** Every language the code editor knows colours its text (IDE-32, docs/languages.md); a browser has no engine for the TextMate grammars some read through. */
class LanguageColoursTest {
    init {
        installTestLanguages()
    }

    @Test
    fun everyLanguagesTextIsColouredByItsKinds() {
        for ((language, sample) in LanguageSamples.all) {
            val lexer = language.lexer()
            val keys = HashSet<Int>()
            var state = lexer.start
            for (line in sample.text.lines()) {
                val out = LineTokens()
                state = lexer.line(line, state, out)
                val tokens = out.toArray()
                for (i in tokens.indices step 3) keys += tokens[i + 2]
            }
            assertTrue(keys.size >= sample.colours, "$language colours its sample in ${keys.size} kinds, at least ${sample.colours}")
        }
    }
}
