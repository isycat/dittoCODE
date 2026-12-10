package ditto.ide.code

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import ditto.ide.code.kotlin.KotlinFormat
import ditto.ide.code.languages.JsonFormat
import ditto.ide.code.languages.JsonLanguage
import ditto.ide.code.languages.KotlinLanguage
import ditto.ide.code.languages.MarkdownLanguage
import ditto.ide.code.languages.RustLanguage
import ditto.ide.code.languages.SlangFormat
import ditto.ide.code.languages.SlangLanguage
import ditto.ide.code.languages.TomlLanguage
import ditto.ide.code.languages.YamlLanguage
import ditto.ide.code.rust.RustFormat
import toolkit.files.Preferences
import java.nio.file.Path

/**
 * Formatting in the code editor: each language's formatter (Kotlin's is ktlint, JSON's VS Code's, Rust's rustfmt, Slang's clang-format, Markdown's Markdown All in One's, YAML's Prettier, as Red Hat's extension runs it, TOML's Taplo) for Reformat Code (Ctrl+Alt+L) and,
 * where chosen in Preferences ▸ Code, on every save, in every language that has one; and the edits that bring the
 * editor's text to what a formatter made, so the code that stays keeps its place.
 */
object CodeFormat {
    /** One language's formatter. */
    interface Formatter {
        /** Its name, to say. */
        val name: String

        /**
         * [text] of the file at [path] (whose settings it may read) formatted, with `\n` line breaks, where the editor
         * indents with [indent] (a tab, or so many spaces), as a formatter that takes the editor's indent is told; a
         * failure where it cannot.
         */
        fun format(text: String, path: Path?, indent: String): Result<String>

        /** [format], off the interface's thread, with the edits that make the result of [text] (worked out there too). */
        suspend fun formatOffThread(text: String, path: Path?, indent: String): Result<Pair<String, List<Edit>>>

        /** Why [failure] left the text as it was, to say. */
        fun reason(failure: Throwable): String

        /** Gets ready to format, off the caller's thread, so the first format does not wait. */
        fun warm() {}
    }

    /** [language]'s formatter; null where it has none. */
    fun formatterFor(language: Language): Formatter? = when (language) {
        KotlinLanguage -> KotlinFormat
        JsonLanguage -> JsonFormat
        RustLanguage -> RustFormat
        SlangLanguage -> SlangFormat
        MarkdownLanguage -> ditto.ide.markdown.MarkdownFormat
        YamlLanguage -> ditto.ide.yaml.format.YamlFormat
        TomlLanguage -> ditto.ide.toml.TomlFormat
        else -> null
    }

    /** Where the choice is kept: the program's preferences or dittoCODE's ([ditto.ide.IdeSettings]). */
    private val preferences: Preferences? get() = ditto.ide.IdeSettings.store
    private const val ON_SAVE_KEY = "ide-format-on-save"

    /**
     * Whether each file is formatted as it is saved (Preferences ▸ Code), in every language with a formatter; off unless
     * chosen. Set, it holds for this run alone, as a test sets it; [chooseOnSave] keeps the choice.
     */
    var onSave: Boolean by mutableStateOf(kept())

    private fun kept(): Boolean = (preferences?.read(ON_SAVE_KEY) ?: preferences?.read("ide-format-kotlin-on-save"))?.trim() == "true"

    /** Reads the choice again from where it is kept now ([ditto.ide.IdeSettings.store]). */
    fun reload() {
        onSave = kept()
    }

    fun chooseOnSave(value: Boolean) {
        onSave = value
        preferences?.write(ON_SAVE_KEY, value.toString())
        if (value) KotlinFormat.warm()
    }

    /** A part of the text, from [start] to just before [end], put as [text]. */
    class Edit(val start: Int, val end: Int, val text: String)

    /** Past this many lines changed, the lines between the first and last that differ are replaced as one. */
    private const val MAX_DIFF = 2_000

    /**
     * What turns [before] into [after], as the lines that differ (Myers' diff of lines, within the lines both share at
     * their ends), so the text that stays keeps its place and the caret and selections on it stay put.
     */
    fun edits(before: String, after: String): List<Edit> {
        if (before == after) return emptyList()
        val a = lines(before)
        val b = lines(after)
        var head = 0
        while (head < a.size && head < b.size && a[head] == b[head]) head++
        var tail = 0
        while (tail < a.size - head && tail < b.size - head && a[a.size - 1 - tail] == b[b.size - 1 - tail]) tail++
        val aStarts = starts(a)
        val bStarts = starts(b)
        val shared = common(a.subList(head, a.size - tail), b.subList(head, b.size - tail))
            ?: return listOf(Edit(aStarts[head], aStarts[a.size - tail], after.substring(bStarts[head], bStarts[b.size - tail])))
        // Runs of lines that differ, between lines the diff keeps.
        val edits = ArrayList<Edit>()
        var i = head
        var j = head
        for ((ki, kj) in shared.map { (x, y) -> x + head to y + head } + (a.size - tail to b.size - tail)) {
            if (ki > i || kj > j) edits += Edit(aStarts[i], aStarts[ki], after.substring(bStarts[j], bStarts[kj]))
            i = ki + 1
            j = kj + 1
        }
        return edits
    }

    /** [offset] of [before] where it stands after [edits]: inside a changed part, by what is not white space before it there. */
    fun map(before: String, edits: List<Edit>, after: String, offset: Int): Int {
        var shift = 0
        for (edit in edits) {
            if (offset < edit.start) break
            if (offset < edit.end) {
                // Within a reformatted part: after as many visible characters as stood before it there, and before
                // the next one where it stood before one.
                val visible = (edit.start until offset).count { !before[it].isWhitespace() }
                val beforeText = !before[offset].isWhitespace()
                var at = edit.start + shift
                val end = at + edit.text.length
                var seen = 0
                while (at < end && seen < visible) {
                    if (!after[at].isWhitespace()) seen++
                    at++
                }
                if (beforeText) while (at < end && after[at].isWhitespace()) at++
                return at.coerceIn(0, after.length)
            }
            shift += edit.text.length - (edit.end - edit.start)
        }
        return (offset + shift).coerceIn(0, after.length)
    }

    /** The lines of [text], each with its line break. */
    private fun lines(text: String): List<String> {
        val result = ArrayList<String>()
        var start = 0
        while (start < text.length) {
            val end = text.indexOf('\n', start).let { if (it < 0) text.length else it + 1 }
            result += text.substring(start, end)
            start = end
        }
        return result
    }

    private fun starts(lines: List<String>): IntArray {
        val result = IntArray(lines.size + 1)
        for (k in lines.indices) result[k + 1] = result[k] + lines[k].length
        return result
    }

    /**
     * The pairs of indices of the lines [a] and [b] share, in order: a longest common subsequence (Myers), keeping of
     * each step only the diagonals it reached; null past [MAX_DIFF] steps.
     */
    private fun common(a: List<String>, b: List<String>): List<Pair<Int, Int>>? {
        val n = a.size
        val m = b.size
        if (n == 0 || m == 0) return emptyList()
        val max = n + m
        val v = IntArray(2 * max + 3)
        val o = max + 1
        // Each step's furthest x on diagonals -d-1..d+1, as the step before it left them.
        val trace = ArrayList<IntArray>()
        var done = false
        var d = 0
        while (d <= max && !done) {
            if (d > MAX_DIFF) return null
            trace += v.copyOfRange(o - d - 1, o + d + 2)
            var k = -d
            while (k <= d) {
                var x = if (k == -d || k != d && v[o + k - 1] < v[o + k + 1]) v[o + k + 1] else v[o + k - 1] + 1
                var y = x - k
                while (x < n && y < m && a[x] == b[y]) {
                    x++
                    y++
                }
                v[o + k] = x
                if (x >= n && y >= m) {
                    done = true
                    break
                }
                k += 2
            }
            d++
        }
        // Back through the steps, collecting the diagonal moves (shared lines).
        val pairs = ArrayList<Pair<Int, Int>>()
        var x = n
        var y = m
        for (step in trace.size - 1 downTo 0) {
            val vd = trace[step]
            fun at(diagonal: Int) = vd[diagonal + step + 1]
            val k = x - y
            val prevK = if (k == -step || k != step && at(k - 1) < at(k + 1)) k + 1 else k - 1
            val prevX = at(prevK)
            val prevY = prevX - prevK
            while (x > prevX && y > prevY) {
                x--
                y--
                pairs += x to y
            }
            if (step > 0) {
                x = prevX
                y = prevY
            }
        }
        return pairs.reversed()
    }
}
