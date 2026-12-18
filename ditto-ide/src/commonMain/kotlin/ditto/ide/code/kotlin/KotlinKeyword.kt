package ditto.ide.code.kotlin

import ditto.ide.code.DefaultKeys
import ditto.ide.code.HighlightKey

/** The lexer and compiler paint keywords with the same key. */
val kotlinKeyword = HighlightKey.of("KOTLIN_KEYWORD", HighlightKey.of("JAVA_KEYWORD", DefaultKeys.KEYWORD))
