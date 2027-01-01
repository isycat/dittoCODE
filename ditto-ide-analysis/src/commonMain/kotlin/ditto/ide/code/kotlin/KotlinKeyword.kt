package ditto.ide.code.kotlin

import ditto.ide.code.DefaultKeys
import ditto.ide.code.HighlightKey

/** The lexer and compiler paint keywords with the same key. */
val kotlinKeyword = HighlightKey.of("KOTLIN_KEYWORD", HighlightKey.of("JAVA_KEYWORD", DefaultKeys.KEYWORD))

/** An import nothing uses: as a JetBrains scheme styles what is unused; a VS Code theme fades it ([unusedImportsOf]). */
val unusedImport = HighlightKey.of("KOTLIN_UNUSED_IMPORT", HighlightKey.of("NOT_USED_ELEMENT_ATTRIBUTES"))
