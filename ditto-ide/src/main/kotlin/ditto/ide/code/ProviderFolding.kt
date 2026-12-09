// Ported from Visual Studio Code 1.144 (syntaxRangeProvider), MIT, Copyright (c) 2015 - present Microsoft Corporation.
// Notices: ditto/ide/licenses/THIRD-PARTY.txt.
package ditto.ide.code

/**
 * Fold regions from a language's own folding, given as whole lines (the first and last of each, counted from 0, one
 * after another), taken as VS Code takes a folding range provider's (its `syntaxRangeProvider`, read from VS Code
 * 1.144): ranges that don't fold a line, or run past the text, are dropped; the rest are ordered by first line; a range
 * that overlaps the one it starts in without nesting in it stays, nested as deep as it starts; past the limit
 * (`editor.foldingMaximumRegions`) the deepest go first. A region folds its first line's end to its last line's end,
 * showing `...` there, as VS Code does.
 */
class ProviderFolding(private val limit: Int = 5000, private val lines: (String) -> IntArray) : FoldingProvider {
    private class Range(val start: Int, val end: Int)

    override fun regions(given: CharSequence): List<FoldRegion> {
        val text = given.toString()
        val starts = ArrayList<Int>().apply {
            add(0)
            for (i in text.indices) if (text[i] == '\n') add(i + 1)
        }
        val lineCount = starts.size
        fun lineEnd(line: Int) = if (line < lineCount) starts[line] - 1 else text.length
        val given = lines(text)
        // VS Code's lines are counted from 1; what does not fold, or ends past the text, goes.
        val ranges = (0 until given.size / 2).map { Range(given[2 * it] + 1, given[2 * it + 1] + 1) }
            .filter { it.start > 0 && it.end > it.start && it.end <= lineCount }
            .sortedBy { it.start }
        val kept = ArrayList<Range>()
        val levels = ArrayList<Int>()
        var top: Range? = null
        val previous = ArrayList<Range>()
        for (range in ranges) {
            val current = top
            if (current == null) {
                top = range
                kept += range; levels += previous.size
            } else if (range.start > current.start) {
                if (range.end <= current.end) {
                    previous += current
                    top = range
                    kept += range; levels += previous.size
                } else {
                    if (range.start > current.end) {
                        var t: Range?
                        do t = previous.removeLastOrNull() while (t != null && range.start > t.end)
                        if (t != null) previous += t
                        top = range
                    }
                    kept += range; levels += previous.size
                }
            }
        }
        return limited(kept, levels).map { FoldRegion(lineEnd(it.start), lineEnd(it.end), "...") }
    }

    /** VS Code's limit on regions: the shallowest kept whole while they fit, then the next level's first. */
    private fun limited(ranges: List<Range>, levels: List<Int>): List<Range> {
        if (ranges.size <= limit) return ranges
        val counts = IntArray(30)
        for (level in levels) if (level < 30) counts[level]++
        var taken = 0
        var deepest = (levels.filter { it < 30 }.maxOrNull() ?: -1) + 1
        for (level in counts.indices) {
            val count = counts[level]
            if (count == 0) continue
            if (count + taken > limit) { deepest = level; break }
            taken += count
        }
        return ranges.filterIndexed { i, _ -> levels[i] < deepest || levels[i] == deepest && taken++ < limit }
    }
}
