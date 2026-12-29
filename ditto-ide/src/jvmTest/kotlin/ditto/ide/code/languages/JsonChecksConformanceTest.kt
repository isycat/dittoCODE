package ditto.ide.code.languages

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * JSON's problems as VS Code's JSON language server finds them: each case's problems were given by
 * vscode-json-languageservice 5.4.4's doValidation, run under Node with the settings VS Code's JSON extension passes
 * (`json`: comments and trailing commas errors; `jsonc`: comments allowed, trailing commas warnings).
 */
class JsonChecksConformanceTest {
    private class P(val start: Int, val end: Int, val error: Boolean, val message: String) {
        override fun toString() = "$start-$end ${if (error) "error" else "warning"} $message"
    }

    private class Case(val text: String, val jsonc: Boolean, val problems: List<P>)

    private val cases = listOf(
        Case("{\n  \"a\": 1,\n  \"b\": [1, 2]\n}\n", false, listOf()),
        Case("{\n  \"a\": 1\n  \"b\": 2\n}\n", false, listOf(P(13, 16, true, "Expected comma"))),
        Case("{\n  \"a\": 1,\n}\n", false, listOf(P(10, 11, true, "Trailing comma"))),
        Case("{\n  \"a\": 1,\n}\n", true, listOf(P(10, 11, false, "Trailing comma"))),
        Case("{\n  // note\n  \"a\": 1\n}\n", false, listOf(P(4, 11, true, "Comments are not permitted in JSON."))),
        Case("{\n  // note\n  \"a\": 1\n}\n", true, listOf()),
        Case("{\n  a: 1\n}\n", false, listOf(P(4, 5, true, "Property keys must be doublequoted"))),
        Case("{\n  \"a\" 1\n}\n", false, listOf(P(8, 9, true, "Colon expected"))),
        Case("{\n  \"a\": \n}\n", false, listOf(P(10, 11, true, "Value expected"))),
        Case("[1, 2,, 3]", false, listOf(P(6, 7, true, "Value expected"))),
        Case("[1 2]", false, listOf(P(3, 4, true, "Expected comma"))),
        Case("{\"a\": \"x\\q\"}", false, listOf(P(6, 11, true, "Invalid escape character in string."))),
        Case("{\"a\": \"\\u12\"}", false, listOf(P(6, 12, true, "Invalid unicode sequence in string."))),
        Case("{\"a\": \"open", false, listOf(P(6, 11, true, "Unexpected end of string."), P(10, 11, true, "Expected comma or closing brace"))),
        Case("{\"a\": 1.}", false, listOf(P(6, 8, true, "Unexpected end of number."))),
        Case("{\"a\": 1, \"a\": 2, \"a\": 3}", false, listOf(P(9, 12, false, "Duplicate object key"), P(1, 4, false, "Duplicate object key"), P(17, 20, false, "Duplicate object key"))),
        Case("{\"//\": 1, \"//\": 2}", false, listOf()),
        Case("{\"a\": 1} 2", false, listOf(P(9, 10, true, "End of file expected."))),
        Case("", false, listOf()),
        Case("  \n", false, listOf()),
        Case("/* open", false, listOf(P(0, 7, true, "Unexpected end of comment."), P(0, 7, true, "Comments are not permitted in JSON."))),
        Case("{\"a\": [1, 2}", false, listOf(P(11, 12, true, "Expected comma"))),
        Case("{\"a\": {\"b\": 1}", false, listOf(P(13, 14, true, "Expected comma or closing brace"))),
        Case("tru", false, listOf(P(0, 3, true, "Expected a JSON object, array or literal."))),
        Case("{\"a\": \"tab\there\"}", false, listOf(P(6, 16, true, "Invalid characters in string. Control characters must be escaped."))),
        Case("{\n  \"a\": 1,\n  \"b\"\n  \"c\": 2\n}", false, listOf(P(20, 23, true, "Colon expected"))),
        Case("{,}", false, listOf(P(1, 2, true, "Property expected"))),
        Case("[,]", false, listOf(P(1, 2, true, "Value expected"))),
        Case("{\"a\": -}", false, listOf(P(6, 7, true, "Value expected"))),
        Case("{\"a\": 1e}", false, listOf(P(6, 8, true, "Unexpected end of number."))),
    )

    @Test
    fun everyCasesProblemsAreVsCodes() {
        for (case in cases) {
            val expected = case.problems.map { it.toString() }
            val found = JsonChecks.problems(case.text, comments = case.jsonc).map { P(it.start, it.end, it.error, it.message).toString() }
            assertEquals(expected, found, "problems of ${case.text}${if (case.jsonc) " (jsonc)" else ""}")
            val lines = ditto.ide.code.LinesText(case.text.split('\n'), case.text.length)
            val streamed = JsonChecks.problems(lines, comments = case.jsonc).map { P(it.start, it.end, it.error, it.message).toString() }
            assertEquals(expected, streamed, "streamed LinesText problems of ${case.text}${if (case.jsonc) " (jsonc)" else ""}")
        }
    }

    @Test
    fun escapedKeysAndCancelledLinesTextWork() {
        val dupEscaped = "{\"a\\u0062\": 1, \"ab\": 2}"
        val problems = JsonChecks.problems(ditto.ide.code.LinesText(dupEscaped.split('\n'), dupEscaped.length))
        assertEquals(2, problems.size, "escaped \\u0062 equals literal 'b': $problems")
        val job = kotlinx.coroutines.Job().apply { cancel() }
        val big = "{\n" + (1..2000).joinToString(",\n") { "  \"k$it\": true" } + "\n}"
        val lines = ditto.ide.code.LinesText(big.split('\n'), big.length, job)
        kotlin.test.assertFailsWith<kotlinx.coroutines.CancellationException> { JsonChecks.problems(lines) }
    }

    @Test
    fun filesVsCodeReadsWithCommentsAllowThem() {
        for (path in listOf(
            "p/.vscode/settings.json", "p/tsconfig.json", "p/tsconfig.base.json", "p/jsconfig-app.json", "p/.devcontainer/devcontainer.json",
            "p/a.jsonc", "p/.eslintrc.json", "p/my.code-workspace", "p/language-configuration.json", "p/.github/hooks/pre.json",
            "C:\\Users\\a\\AppData\\Code\\User\\snippets\\kotlin.json", "p/snippets-kotlin.json",
        )) assertTrue(JsonChecks.allowsComments(path), path)
        for (path in listOf("p/package.json", "p/data.json", "p/composer.lock", "p/my-settings.json", "p/.github/data.json"))
            assertFalse(JsonChecks.allowsComments(path), path)
    }

    @Test
    fun largeAndNestedObjectsDetectDuplicatesAcrossTablePromotion() {
        val entries = (1..100).map { "\"k$it\": {\"inner\": $it, \"other\": $it}" }.toMutableList()
        entries += "\"k\\u00342\": 999" // escaped "k42"
        entries += "\"k42\": 1000"
        entries += "\"//\": 1"
        entries += "\"//\": 2"
        entries += "\"nested\": {" + (1..40).joinToString(", ") { "\"n$it\": $it" } + ", \"n10\": 0}"
        val text = "{" + entries.joinToString(", ") + "}"
        val problems = JsonChecks.problems(text)
        assertEquals(
            listOf(
                "Duplicate object key", "Duplicate object key", "Duplicate object key",
                "Duplicate object key", "Duplicate object key",
            ),
            problems.map { it.message },
            "expected 3 marks for k42 + 2 marks for nested n10: $problems",
        )
        assertTrue(problems.all { !it.error })
    }

    @Test
    fun deepNestingStopsReadingInsteadOfOverflowing() {
        val text = "[".repeat(100_000)
        assertTrue(JsonChecks.problems(text).isEmpty())
        assertEquals(listOf("Colon expected"), JsonChecks.problems("{\"a\" 1}").map { it.message })
    }
}
