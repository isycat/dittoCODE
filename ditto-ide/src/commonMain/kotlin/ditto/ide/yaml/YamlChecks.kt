// Ported from yaml-language-server 2.0.0 (redhat-developer/yaml-language-server: src/languageservice/parser/yamlParser07.ts `parse`,
// parser/yaml-documents.ts, services/yamlValidation.ts, utils/diagnostic-filter.ts), as redhat.vscode-yaml 2.0.0 checks a document
// without a schema (MIT, Copyright Red Hat, Inc. and Adam Voss), over yaml 2.9.0 (eemeli/yaml, ISC, Copyright Eemeli Aro).
// Notices: ditto/ide/licenses/THIRD-PARTY.txt.
package ditto.ide.yaml

import ditto.ide.yaml.format.LineCounter
import ditto.ide.yaml.format.YamlComposeOptions
import ditto.ide.yaml.format.YamlComposer
import ditto.ide.yaml.format.YamlParser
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
    fun problems(text: String): List<Problem> {
        val bom = text.startsWith('﻿')
        val source = if (bom) text.substring(1) else text
        val found = try {
            parse(source)
        } catch (_: RuntimeException) {
            // The server catches what its parser throws and gives nothing then.
            return emptyList()
        } catch (failure: Error) {
            if (!isStackOverflow(failure)) throw failure
            return emptyList()
        }
        val lines = Lines(source)
        val shift = if (bom) 1 else 0
        val signatures = HashSet<Triple<Int, Int, String>>()
        val problems = ArrayList<Problem>()
        for (problem in found) {
            val start = problem.start.coerceIn(0, source.length)
            val line = lines.lineAt(start)
            // The server's first of a line's problems with one message and position is the only one it gives.
            if (!signatures.add(Triple(line, start - lines.starts[line], problem.message))) continue
            if (suppressed(lines, line, problem.message)) continue
            val end = lines.contentEnd(line)
            problems += Problem(minOf(start, end) + shift, end + shift, problem.message)
        }
        return problems
    }

    /** What yaml finds in [source]: as the server reads it, a text with only white space as `{` and `}` around it, to select a schema. */
    private fun parse(source: String): List<YamlProblem> {
        val text = if (source.all(::isJsWhitespace)) "{$source}" else source
        val tokens = YamlParser(LineCounter()).parse(text)
        val options = YamlComposeOptions(strict = false, uniqueKeys = true, merge = false, includeTag = true, collect = true, buffer = true)
        return YamlComposer(options).compose(tokens, text.length).flatMap { it.errors + it.warnings }
    }

    /** Whether a `# yaml-language-server-disable` comment on the line before [line] silences a problem saying [message]. */
    private fun suppressed(lines: Lines, line: Int, message: String): Boolean {
        if (line == 0) return false
        val specifiers = disableSpecifiers(lines.content(line - 1)) ?: return false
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
        if (rest.any { it == '\n' || it == '\r' || it == ' ' || it == ' ' }) return null
        return rest.trim(::isJsWhitespace).split(',').map { it.trim(::isJsWhitespace).lowercase() }.filter { it.isNotEmpty() }
    }

    /** The lines of a text as vscode-languageserver-textdocument cuts it: at `\r\n`, `\r` and `\n`. */
    private class Lines(private val text: String) {
        val starts: IntArray = run {
            val found = arrayListOf(0)
            var i = 0
            while (i < text.length) {
                val c = text[i]
                if (c == '\r' && text.getOrNull(i + 1) == '\n') i++
                if (c == '\r' || c == '\n') found.add(i + 1)
                i++
            }
            found.toIntArray()
        }

        fun lineAt(offset: Int): Int {
            var low = 0
            var high = starts.size
            while (low < high) {
                val mid = (low + high) / 2
                if (starts[mid] > offset) high = mid else low = mid + 1
            }
            return low - 1
        }

        /** Where [line]'s text ends, before its line break. */
        fun contentEnd(line: Int): Int {
            var end = if (line + 1 < starts.size) starts[line + 1] else text.length
            while (end > starts[line] && (text[end - 1] == '\n' || text[end - 1] == '\r')) end--
            return end
        }

        fun content(line: Int) = text.substring(starts[line], contentEnd(line))
    }
}
