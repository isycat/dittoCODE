package ditto.ide.code

/**
 * Names matched as IntelliJ's Go to Symbol matches them: the pattern's letters in order, case ignored, each run of them
 * starting a word of the name (its start, a capital after a small letter or a digit, a letter or digit after `_`, `-`
 * or `$`, a digit after a letter) or going on straight after the letter before. So `GTS`, `goToSym` and `symbol` all
 * match `GoToSymbolState`; `oTo` does not. Spaces and `*` in the pattern are left out.
 */
object SymbolMatch {
    /** Where [pattern]'s letters fall in [name], in order; null where it does not match. */
    fun indices(name: String, pattern: String): IntArray? {
        val letters = pattern.filter { it != ' ' && it != '*' }
        if (letters.isEmpty() || letters.length > name.length) return null
        val at = IntArray(letters.length)
        return if (from(name, letters, 0, -1, at)) at else null
    }

    /** How well [name] matches [pattern], its letters at [at]: whole, then in fewer runs, then from the start, then shorter. */
    fun score(name: String, pattern: String, at: IntArray): Int {
        var score = 0
        if (name.equals(pattern, ignoreCase = true)) score += 100_000
        if (at[0] == 0) score += 500
        var runs = 1
        for (i in 1 until at.size) if (at[i] != at[i - 1] + 1) runs++
        score -= runs * 1_000
        val letters = pattern.filter { it != ' ' && it != '*' }
        for (i in at.indices) if (name[at[i]] == letters[i]) score += 10
        return score - name.length
    }

    // The pattern's letters from [p] on, the one before at [last]; tries going straight on first, then each later word.
    private fun from(name: String, letters: String, p: Int, last: Int, at: IntArray): Boolean {
        if (p == letters.length) return true
        val c = letters[p]
        if (p > 0 && last + 1 < name.length && name[last + 1].equals(c, ignoreCase = true)) {
            at[p] = last + 1
            if (from(name, letters, p + 1, last + 1, at)) return true
        }
        for (i in (if (p == 0) 0 else last + 2) until name.length - (letters.length - p - 1)) {
            if (!name[i].equals(c, ignoreCase = true) || !startsWord(name, i)) continue
            at[p] = i
            if (from(name, letters, p + 1, i, at)) return true
        }
        return false
    }

    /** Whether a word of [name] starts at [i]. */
    fun startsWord(name: String, i: Int): Boolean {
        if (i == 0) return true
        val c = name[i]
        val before = name[i - 1]
        return when {
            before == '_' || before == '-' || before == '$' || before == '.' -> c != '_'
            c.isUpperCase() -> !before.isUpperCase() || (i + 1 < name.length && name[i + 1].isLowerCase())
            c.isDigit() -> !before.isDigit()
            else -> false
        }
    }
}
