package ditto.ide.code.kotlin

import ditto.ide.code.DefaultKeys
import ditto.ide.code.HighlightKey
import ditto.ide.code.SemanticTokenClasses

/** The lexer and compiler paint keywords with the same key. */
val kotlinKeyword = HighlightKey.of("KOTLIN_KEYWORD", HighlightKey.of("JAVA_KEYWORD", DefaultKeys.KEYWORD))

/** An import nothing uses: as a JetBrains scheme styles what is unused; a VS Code theme fades it ([unusedImportsOf]). */
val unusedImport = HighlightKey.of("KOTLIN_UNUSED_IMPORT", HighlightKey.of("NOT_USED_ELEMENT_ATTRIBUTES"))

/** Of an analysis' [lines] of marks, the imports nothing uses, as [ditto.ide.code.CodeEditor.markSemantic] takes marks. */
internal fun unusedImportsOf(lines: List<IntArray?>): List<IntArray?> = lines.map { line ->
    if (line == null) return@map null
    val out = ArrayList<Int>()
    for (i in line.indices step 3) if (line[i + 2] == unusedImport.id) out += listOf(line[i], line[i + 1], SemanticTokenClasses.UNNECESSARY.id)
    out.toIntArray().takeIf { it.isNotEmpty() }
}
