// Ported from yaml-language-server 2.0.0 (redhat-developer/yaml-language-server: src/languageservice/parser/yamlParser07.ts `parse`,
// parser/yaml-documents.ts, services/yamlValidation.ts, utils/diagnostic-filter.ts), as redhat.vscode-yaml 2.0.0 checks a document
// without a schema (MIT, Copyright Red Hat, Inc. and Adam Voss), over yaml 2.9.0 (eemeli/yaml, ISC, Copyright Eemeli Aro).
// Notices: ditto/ide/licenses/THIRD-PARTY.txt.
package ditto.ide.yaml

import ditto.ide.yaml.format.YamlComposeOptions
import ditto.ide.yaml.format.YamlComposer
import ditto.ide.yaml.format.YamlProblem
import ditto.ide.yaml.format.isJsWhitespace

/**
 * YAML's problems, as VS Code's YAML extension (yaml-language-server) finds them without a schema: every error and warning of
 * yaml's parser and composer, read with `strict: false`, unique keys, no merge keys and the `!include` tag the server adds. The
 * server gives a yaml warning the severity of an error, so every problem here is an error. Left out, as they are not syntax: its
 * information notices (an unused anchor, an unresolved alias) and its schema checks.
 *
 * A problem runs from where yaml puts it to the end of its line, as the server gives it. The offsets are in the text as given, a
 * byte order mark and `\r\n` included; the server is given the text without a leading byte order mark.
 */
object YamlChecks {
    /** One problem: the text it is about, from [start] to [end], what it says, and whether it is an error or a warning. */
    class Problem(val start: Int, val end: Int, val message: String, val error: Boolean = true)

    private const val DISABLE = "yaml-language-server-disable"

    /** [text]'s problems, in the order the server gives them: each document's errors, then its warnings. */
    fun problems(text: String): List<Problem> = problems(text as CharSequence)

    /** Streams [text]'s problems directly over [CharSequence] (e.g. `LinesText`) without copying the whole text or retaining the CST/AST. */
    fun problems(text: CharSequence): List<Problem> = problems(text, flushAt = 16)

    internal fun problems(text: CharSequence, flushAt: Int): List<Problem> {
        val bom = text.isNotEmpty() && text[0] == '\uFEFF'
        val source: CharSequence = if (bom) TailSequence(text, 1) else text
        val found = try {
            parse(source, flushAt)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: RuntimeException) {
            // The server catches what its parser throws and gives nothing then.
            return emptyList()
        } catch (failure: Error) {
            if (!isStackOverflow(failure)) throw failure
            return emptyList()
        }
        if (found.isEmpty()) return emptyList()
        val shift = if (bom) 1 else 0
        val signatures = HashSet<Pair<Int, String>>()
        val problems = ArrayList<Problem>()
        for (problem in found) {
            val start = problem.start.coerceIn(0, source.length)
            // The server's first of a line's problems with one message and position is the only one it gives.
            if (!signatures.add(start to problem.message)) continue
            if (suppressed(source, start, problem.message)) continue
            val end = lineContentEnd(source, start)
            problems += Problem(minOf(start, end) + shift, end + shift, problem.message)
        }
        return problems
    }

    /** What yaml finds in [source]: as the server reads it, a text with only white space as `{` and `}` around it, to select a schema. */
    private fun parse(source: CharSequence, flushAt: Int): List<YamlProblem> {
        val allBlank = run {
            var i = 0
            while (i < source.length) {
                if (!isJsWhitespace(source[i])) return@run false
                i++
            }
            true
        }
        val text: CharSequence = if (allBlank) "{$source}" else source
        val options = YamlComposeOptions(strict = false, uniqueKeys = true, merge = false, includeTag = true, collect = true, buffer = true, checkOnly = true)
        return YamlComposer(options).composeProblems(text, flushAt = flushAt)
    }

    /** Zero-copy view of [text] starting at [from]. */
    private class TailSequence(private val text: CharSequence, private val from: Int) : CharSequence {
        override val length: Int get() = text.length - from
        override fun get(index: Int): Char = text[from + index]
        override fun subSequence(startIndex: Int, endIndex: Int): CharSequence = text.subSequence(from + startIndex, from + endIndex)
        override fun toString(): String = text.subSequence(from, text.length).toString()
    }

    /** Offset of the line start (just after `\r\n`, `\r`, or `\n`) containing [offset]. */
    private fun lineStart(source: CharSequence, offset: Int): Int {
        var i = offset
        while (i > 0) {
            val prev = source[i - 1]
            if (prev == '\n' || prev == '\r') break
            i--
        }
        return i
    }

    /** Offset of the end of the line containing [offset], before its `\r`/`\n` line break. */
    private fun lineContentEnd(source: CharSequence, offset: Int): Int {
        var i = offset
        while (i < source.length && source[i] != '\n' && source[i] != '\r') i++
        return i
    }

    /** Whether a `# yaml-language-server-disable` comment on the line before [offset] silences a problem saying [message]. */
    private fun suppressed(source: CharSequence, offset: Int, message: String): Boolean {
        val curStart = lineStart(source, offset)
        if (curStart == 0) return false
        var prevEnd = curStart - 1
        if (prevEnd > 0 && source[prevEnd] == '\n' && source[prevEnd - 1] == '\r') prevEnd--
        val prevStart = lineStart(source, prevEnd)
        val specifiers = disableSpecifiers(source.subSequence(prevStart, prevEnd).toString()) ?: return false
        if (specifiers.isEmpty()) return true
        val lower = message.lowercase()
        return specifiers.any { it in lower }
    }

    /** The message parts a disable comment names (none: all of them), or null where [line] is no disable comment. */
    private fun disableSpecifiers(line: String): List<String>? {
        var i = line.indexOfFirst { !isJsWhitespace(it) }
        if (i < 0 || line[i] != '#') return null
        i++
        while (i < line.length && isJsWhitespace(line[i])) i++
        if (!line.startsWith(DISABLE, i)) return null
        i += DISABLE.length
        if (i < line.length && (line[i] in 'a'..'z' || line[i] in 'A'..'Z' || line[i] in '0'..'9' || line[i] == '_')) return null
        val rest = line.substring(i)
        if (rest.any { it == '\n' || it == '\r' || it == '\u2028' || it == '\u2029' }) return null
        return rest.trim(::isJsWhitespace).split(',').map { it.trim(::isJsWhitespace).lowercase() }.filter { it.isNotEmpty() }
    }
}
