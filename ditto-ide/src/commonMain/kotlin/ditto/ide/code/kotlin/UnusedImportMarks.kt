package ditto.ide.code.kotlin

import ditto.ide.code.SemanticTokenClasses

/** Of an analysis' [lines] of marks, the imports nothing uses, as [ditto.ide.code.CodeEditor.markSemantic] takes marks. */
internal fun unusedImportsOf(lines: List<IntArray?>): List<IntArray?> = lines.map { line ->
    if (line == null) return@map null
    val out = ArrayList<Int>()
    for (i in line.indices step 3) if (line[i + 2] == unusedImport.id) out += listOf(line[i], line[i + 1], SemanticTokenClasses.UNNECESSARY.id)
    out.toIntArray().takeIf { it.isNotEmpty() }
}
