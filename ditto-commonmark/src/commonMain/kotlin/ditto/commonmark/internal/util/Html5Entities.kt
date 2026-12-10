// Ported line for line from commonmark-java 0.32.0 (BSD 2-Clause, Copyright (c) 2015, Robin Stocker).
// Notices: ditto/commonmark/THIRD-PARTY.txt.

package ditto.commonmark.internal.util

import ditto.commonmark.text.Characters

object Html5Entities {
    /** The text an entity (`&amp;`, `&#35;`, `&#x22;`) stands for; [input] itself where it names none. */
    fun entityToString(input: String): String {
        if (!input.startsWith("&") || !input.endsWith(";")) return input
        var value = input.substring(1, input.length - 1)
        if (value.startsWith("#")) {
            value = value.substring(1)
            var base = 10
            if (value.startsWith("x") || value.startsWith("X")) {
                value = value.substring(1)
                base = 16
            }
            val codePoint = parseInt(value, base) ?: return "\uFFFD"
            if (codePoint == 0) return "\uFFFD"
            if (codePoint !in 0..0x10FFFF) return "\uFFFD"
            return Characters.appendCodePoint(StringBuilder(), codePoint).toString()
        }
        return Html5EntitiesData.NAMED[value] ?: input
    }

    /** As Java's Integer.parseInt: an optional sign, digits of [radix]; null where that fails or overflows. */
    private fun parseInt(s: String, radix: Int): Int? = s.toIntOrNull(radix)
}
