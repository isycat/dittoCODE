package ditto.commonmark

import ditto.commonmark.text.UnicodeClasses
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The generated character classes (UnicodeClasses, from Java 25's Unicode 16 data) answer as java.lang.Character does,
 * which commonmark-java asks, for every code point the running Java has assigned.
 */
class UnicodeClassesTest {
    @Test
    fun classesAreJavasForEveryAssignedCodePoint() {
        val wrong = ArrayList<String>()
        for (cp in 0..Character.MAX_CODE_POINT) {
            val type = Character.getType(cp)
            if (type == Character.UNASSIGNED.toInt()) continue
            val punctuationOrSymbol = when (type.toByte()) {
                Character.CONNECTOR_PUNCTUATION, Character.DASH_PUNCTUATION, Character.START_PUNCTUATION,
                Character.END_PUNCTUATION, Character.INITIAL_QUOTE_PUNCTUATION, Character.FINAL_QUOTE_PUNCTUATION,
                Character.OTHER_PUNCTUATION, Character.MATH_SYMBOL, Character.CURRENCY_SYMBOL,
                Character.MODIFIER_SYMBOL, Character.OTHER_SYMBOL -> true
                else -> false
            }
            if (UnicodeClasses.isPunctuationOrSymbol(cp) != punctuationOrSymbol) wrong.add("punctuation or symbol U+%04X".format(cp))
            if (UnicodeClasses.isSpaceSeparator(cp) != (type == Character.SPACE_SEPARATOR.toInt())) wrong.add("space U+%04X".format(cp))
            if (UnicodeClasses.isLetter(cp) != Character.isLetter(cp)) wrong.add("letter U+%04X".format(cp))
        }
        assertEquals(emptyList(), wrong.take(20), "${wrong.size} code points answered differently")
    }
}
