package ditto.ide.yaml

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * YAML's problems as VS Code's YAML extension finds them: each case's problems were given by yaml-language-server 2.0.0's
 * `YAMLValidation.doValidation` (the code path behind redhat.vscode-yaml 2.0.0's diagnostics), run under Node on a text document
 * of the case's text without its leading byte order mark (VS Code takes it off), with a schema service that has no schemas and
 * the extension's defaults (no custom tags, YAML 1.2). Each diagnostic's range became offsets in the case's text: its start, and the
 * end of its line (an editor clamps the range's end to that). Only severity 1 diagnostics are kept: the server's information
 * notices (unused anchors, unresolved aliases) are not syntax. The generating scripts are in `yamlref/gen` of the session scratch
 * (cases.mjs, gen.mjs, kotlin.mjs).
 */
class YamlChecksConformanceTest {
    private class P(val start: Int, val end: Int, val message: String) {
        override fun toString() = "$start-$end error $message"
    }

    private class Case(val text: String, val problems: List<P>)

    private val cases = listOf(
        Case("a: 1\nb:\n  - x\n  - y\n", listOf()),
        Case("", listOf()),
        Case("  \n\n", listOf()),
        Case("\ufeffa: 1\n", listOf()),
        Case("\ufeffa: [1\n", listOf(P(7, 7, "Flow sequence in block collection must be sufficiently indented and end with a ]"))),
        Case("a: 1\r\nb: [2\r\nc: 3\r\n", listOf(P(13, 17, "Flow sequence in block collection must be sufficiently indented and end with a ]"))),
        Case(
            "a: 1\n b: 2\n",
            listOf(
                P(3, 4, "Nested mappings are not allowed in compact mappings"),
                P(3, 4, "Implicit keys need to be on a single line"),
            ),
        ),
        Case("a:\n  b: 1\n c: 2\n", listOf(P(10, 15, "All mapping items must start at the same column"))),
        Case("a:\n\tb: 1\n", listOf(P(3, 8, "Tabs are not allowed as indentation"))),
        Case("a: 1\n\tb: 2\n", listOf(P(5, 10, "Tabs are not allowed as indentation"))),
        Case("a: \"open\nb: 1\n", listOf(P(14, 14, "Missing closing \"quote"))),
        Case("a: 'open\nb: 1\n", listOf(P(14, 14, "Missing closing 'quote"))),
        Case("a: [1, 2\nb: 3\n", listOf(P(9, 13, "Flow sequence in block collection must be sufficiently indented and end with a ]"))),
        Case("a: {x: 1\n", listOf(P(9, 9, "Flow map in block collection must be sufficiently indented and end with a }"))),
        Case("a: [1, 2]]\n", listOf(P(9, 10, "Unexpected flow-seq-end token in YAML stream: \"]\""))),
        Case("a: {x: 1}}\n", listOf(P(9, 10, "Unexpected flow-map-end token in YAML stream: \"}\""))),
        Case(
            "a:\n  - 1\n  - 2\n b\n",
            listOf(
                P(15, 17, "All mapping items must start at the same column"),
                P(16, 17, "Implicit map keys need to be followed by map values"),
            ),
        ),
        Case("key\nother: 1\n", listOf(P(0, 3, "Implicit keys need to be on a single line"))),
        Case("a: 1\na: 2\n", listOf(P(5, 9, "Map keys must be unique"))),
        Case("a: 1\nb: 2\na: 3\na: 4\n", listOf(P(10, 14, "Map keys must be unique"), P(15, 19, "Map keys must be unique"))),
        Case("{a: 1, a: 2}\n", listOf(P(7, 12, "Map keys must be unique"))),
        Case("1: x\n1.0: y\n", listOf(P(5, 11, "Map keys must be unique"))),
        Case("a: *missing\n", listOf()),
        Case("a: &x 1\nb: *x\n", listOf()),
        Case("a: &x 1\nb: *x:\n", listOf(P(13, 14, "Alias ending in : is ambiguous"))),
        Case("&x: 1\n", listOf(P(2, 5, "Anchor ending in : is ambiguous"))),
        Case("a: 1\n---\nb: 2\n---\nc: [\n", listOf(P(23, 23, "Flow sequence in block collection must be sufficiently indented and end with a ]"))),
        Case("---\na: 1\n...\n---\nb: 2\n", listOf()),
        Case("...\n", listOf()),
        Case("%YAML 1.2\n---\na: 1\n", listOf()),
        Case("%YAML 1.1\n---\na: yes\n", listOf()),
        Case("%YAML 1.3\n---\na: 1\n", listOf(P(6, 9, "Unsupported YAML version 1.3"))),
        Case("%YAML 2.0\n---\na: 1\n", listOf(P(6, 9, "Unsupported YAML version 2.0"))),
        Case("%YAML\n---\na: 1\n", listOf(P(0, 5, "%YAML directive should contain exactly one part"))),
        Case("%TAG ! tag:example.com,2000:\n---\na: 1\n", listOf()),
        Case("%TAG !e!\n---\na: 1\n", listOf(P(0, 8, "%TAG directive should contain exactly two parts"))),
        Case("%FOO bar\n---\na: 1\n", listOf(P(0, 8, "Unknown directive %FOO"))),
        Case("%YAML 1.2\na: 1\n", listOf(P(10, 14, "Missing directives-end/doc-start indicator line"))),
        Case("a: |x\n  text\n", listOf(P(4, 5, "Block scalar header includes extra characters: |x"))),
        Case("a: |2-\n  text\n", listOf()),
        Case("a: |+-\n  text\n", listOf(P(5, 6, "Block scalar header includes extra characters: |+-"))),
        Case("a: |\ntext\n", listOf(P(5, 9, "Implicit map keys need to be followed by map values"))),
        Case(
            "a: |\n  one\n text\n",
            listOf(
                P(11, 16, "All mapping items must start at the same column"),
                P(12, 16, "Implicit map keys need to be followed by map values"),
            ),
        ),
        Case("a: |#c\n  text\n", listOf()),
        Case(
            "a: >\n\n    more\n  less\n",
            listOf(
                P(15, 21, "All mapping items must start at the same column"),
                P(17, 21, "Implicit map keys need to be followed by map values"),
            ),
        ),
        Case("a: 1 #ok\nb: 2#ok\nc: 'x'#bad\n", listOf()),
        Case("a: 1# not a comment\nb: \"x\"#c\n", listOf()),
        Case(
            "a: !!int x\nb: !!str 1\nc: !custom 1\nd: !!binary \"@@\"\n",
            listOf(
                P(3, 10, "Unresolved tag: tag:yaml.org,2002:int"),
                P(25, 34, "Unresolved tag: !custom"),
            ),
        ),
        Case("a: !!timestamp nope\n", listOf(P(3, 19, "!!timestamp expects a date, starting with yyyy-mm-dd"))),
        Case(
            "a: !!map [1]\nb: !!seq {x: 1}\nc: !!set\n  ? x\n",
            listOf(
                P(3, 12, "Unresolved tag: tag:yaml.org,2002:map"),
                P(16, 28, "Unresolved tag: tag:yaml.org,2002:seq"),
            ),
        ),
        Case(
            "a: !!set {x: 1}\nb: !!omap [a: 1, a: 2]\n",
            listOf(
                P(3, 15, "Set items must all have null values"),
                P(19, 38, "Ordered maps must not include duplicate keys: a"),
            ),
        ),
        Case("a: !include\nb: !include file.yaml\nc: !include   \n", listOf(P(3, 11, "!include without value"), P(37, 48, "!include without value"))),
        Case(
            "a: !<tag:x> 1\nb: !<!> 2\nc: !<bad 3\n",
            listOf(
                P(17, 23, "Verbatim tags aren't resolved, so !<!> is invalid."),
                P(27, 34, "Verbatim tags must end with a >"),
                P(3, 13, "Unresolved tag: tag:x"),
                P(27, 34, "Unresolved tag: ba"),
            ),
        ),
        Case(
            "a: !e!x 1\nb: !% 2\n",
            listOf(
                P(3, 9, "Could not resolve tag: !e!x"),
                P(14, 17, "Tags and anchors must be separated from the next token by white space"),
                P(14, 17, "Plain value cannot start with directive indicator character %"),
            ),
        ),
        Case("a: &x &y 1\n", listOf(P(6, 10, "A node can have at most one anchor"))),
        Case("a: !!str !!int 1\n", listOf(P(9, 16, "A node can have at most one tag"))),
        Case("a: !!str &x *y\n", listOf(P(12, 14, "An alias node must not specify any properties"))),
        Case("- &x\n- &y\n  - 1\n", listOf()),
        Case(
            "a: \"\\q \\x4 \\u12 \\U1234\"\n",
            listOf(
                P(4, 23, "Invalid escape sequence \\q"),
                P(7, 23, "Invalid escape sequence \\x4 "),
                P(11, 23, "Invalid escape sequence \\u12 \\"),
            ),
        ),
        Case("a: \"\\xZZ\"\n", listOf(P(4, 9, "Invalid escape sequence \\xZZ"))),
        Case(
            "a: @bad\nb: `bad\nc: %bad\nd: |x\ne: >y\n",
            listOf(
                P(3, 7, "Plain value cannot start with reserved character @"),
                P(11, 15, "Plain value cannot start with reserved character `"),
                P(19, 23, "Plain value cannot start with directive indicator character %"),
                P(28, 29, "Block scalar header includes extra characters: |x"),
                P(34, 35, "Block scalar header includes extra characters: >y"),
            ),
        ),
        Case("a: [,]\nb: [1,,2]\nc: [1 2]\n", listOf(P(4, 6, "Unexpected , in flow sequence"), P(13, 16, "Unexpected , in flow sequence"))),
        Case("a: [? x, y: 1, z]\n", listOf()),
        Case("a: [\n  1,\n  2\n]\nb: {\n  x: 1\n}\n", listOf()),
        Case("a: {x: 1 y: 2}\n", listOf(P(7, 14, "Block collections are not allowed within flow collections"))),
        Case("a: {x:1}\n", listOf()),
        Case(
            "a: [x: 1, y]\nb: [a\nb: c]\n",
            listOf(
                P(19, 24, "Flow sequence in block collection must be sufficiently indented and end with a ]"),
                P(19, 24, "Map keys must be unique"),
            ),
        ),
        Case(
            "a: [- x]\n",
            listOf(
                P(4, 8, "Block collections are not allowed within flow collections"),
                P(6, 8, "Missing , or : between flow sequence items"),
            ),
        ),
        Case("? a\n? b\n", listOf()),
        Case("? - 1\n: 2\n", listOf()),
        Case("- a\n b: 1\n", listOf(P(2, 3, "Implicit keys need to be on a single line"))),
        Case("- a\n- b\n - c\n", listOf()),
        Case(
            "a: - 1\n",
            listOf(
                P(3, 6, "Unexpected block-seq-ind on same line with key"),
                P(5, 6, "Implicit map keys need to be followed by map values"),
            ),
        ),
        Case("a: b: c\n", listOf(P(3, 7, "Nested mappings are not allowed in compact mappings"))),
        Case(
            "a: b\n  c: d\n",
            listOf(
                P(3, 4, "Nested mappings are not allowed in compact mappings"),
                P(3, 4, "Implicit keys need to be on a single line"),
            ),
        ),
        Case("? a\n  b: 1\n", listOf(P(2, 3, "Implicit keys need to be on a single line"))),
        Case("a: &x\n- 1\n", listOf()),
        Case("&x\n- 1\n", listOf()),
        Case("!!seq - 1\n", listOf(P(0, 9, "Missing newline after block sequence props"), P(8, 9, "Unexpected scalar at node end"))),
        Case("--- a: 1\n", listOf(P(4, 8, "Block collection cannot start on same line with directives-end marker"))),
        Case("--- |\n  text\n", listOf()),
        Case("--- !!map\na: 1\n", listOf()),
        Case("a: 1\n... # x\n", listOf()),
        Case("a: 1\n...x\n", listOf(P(5, 9, "Implicit map keys need to be followed by map values"))),
        Case("---\n...\n---\n", listOf()),
        Case("# only a comment\n", listOf()),
        Case("a: 1\n# yaml-language-server-disable\n  b: 2\n", listOf(P(5, 35, "All mapping items must start at the same column"))),
        Case("a: 1\n# yaml-language-server-disable\na: 2\n", listOf()),
        Case("a: 1\n# yaml-language-server-disable Map keys\na: 2\n", listOf()),
        Case("a: 1\n#yaml-language-server-disable other, MAP KEYS\na: 2\n", listOf()),
        Case("a: 1\n  # yaml-language-server-disable Nothing\na: 2\n", listOf(P(46, 50, "Map keys must be unique"))),
        Case("a: 1\n# yaml-language-server-disabled\na: 2\n", listOf(P(37, 41, "Map keys must be unique"))),
        Case("a: 1\r\n# yaml-language-server-disable\r\na: 2\r\n", listOf()),
        Case("{\n", listOf(P(2, 2, "Flow map must end with a }"))),
        Case("[\n", listOf(P(2, 2, "Flow sequence must end with a ]"))),
        Case(
            "{a: 1}\nb: 2\n",
            listOf(
                P(7, 11, "Unexpected scalar at node end"),
                P(8, 11, "Unexpected map-value-ind token in YAML stream: \":\""),
                P(10, 11, "Unexpected scalar token in YAML stream: \"2\""),
            ),
        ),
        Case(
            "[a]\n[b]\n",
            listOf(
                P(4, 7, "Unexpected flow-seq-start at node end"),
                P(5, 7, "Unexpected scalar at node end"),
                P(6, 7, "Unexpected flow-seq-end token in YAML stream: \"]\""),
            ),
        ),
        Case("a: 1\n - b\n", listOf()),
        Case("a: 'it''s'\nb: \"say \\\"x\\\"\"\n", listOf()),
        Case("a: 'x\n\n\n\n", listOf(P(9, 9, "Missing closing 'quote"))),
        Case("\t\n", listOf()),
        Case("\ufeff", listOf()),
        Case("\n\ufeff", listOf()),
        Case(
            "key: value\r\nlist:\r\n  - a\r\n  -b\r\n",
            listOf(
                P(26, 30, "All mapping items must start at the same column"),
                P(28, 30, "Implicit map keys need to be followed by map values"),
            ),
        ),
        Case("a: \"multi\n  line\"\nb: *\n", listOf(P(21, 22, "Alias cannot be an empty string"))),
        Case(
            "a: !!float x\nb: !!bool y\nc: !!null z\n",
            listOf(
                P(3, 12, "Unresolved tag: tag:yaml.org,2002:float"),
                P(16, 24, "Unresolved tag: tag:yaml.org,2002:bool"),
                P(28, 36, "Unresolved tag: tag:yaml.org,2002:null"),
            ),
        ),
        Case("a: 0x1G\nb: 0o9\nc: 1_000\n", listOf()),
        Case("<<: *a\n<<: *b\n", listOf(P(7, 13, "Map keys must be unique"))),
        Case("%YAML 1.1\n---\n<<: *a\n<<: *b\n", listOf()),
        Case("%YAML 1.1\n---\na: 1_0\nb: 0b2\nc: 1:30\n", listOf()),
        Case("a: &x [1]\nb: !!binary |\n  R0lG\n", listOf()),
        Case(
            "a: b #c\n  d\n",
            listOf(
                P(8, 11, "All mapping items must start at the same column"),
                P(10, 11, "Implicit map keys need to be followed by map values"),
            ),
        ),
        Case(
            "a: b\n# c\n  d\n",
            listOf(
                P(5, 8, "All mapping items must start at the same column"),
                P(11, 12, "Implicit map keys need to be followed by map values"),
            ),
        ),
        Case("- [a, b]\n- {c: d}\n-\n- ~\n- ?\n", listOf()),
        Case("a: ? b\n", listOf(P(3, 6, "Nested mappings are not allowed in compact mappings"))),
        Case("a:    \n", listOf()),
        Case("- - - x\n   - y\n", listOf(P(11, 14, "All sequence items must start at the same column"))),
        Case("a: |\n  x\n\n\n  y\n b: 1\n", listOf(P(15, 20, "All mapping items must start at the same column"))),
        Case("a:\n  |\n  x\n", listOf()),
        Case("a: !!str |\n x\n", listOf()),
        Case("\"a\": 1\n'a': 2\n", listOf(P(7, 13, "Map keys must be unique"))),
        Case("a: 1\r\nb: |x\r\n  y\r\n", listOf(P(10, 11, "Block scalar header includes extra characters: |x"))),
        Case("a: 'x' b\n", listOf(P(7, 8, "Unexpected scalar at node end"))),
        Case("a: \"x\" b\n", listOf(P(7, 8, "Unexpected scalar at node end"))),
        Case("a: [x] b\n", listOf(P(7, 8, "Unexpected scalar at node end"))),
        Case("a: {x: 1} b: 2\n", listOf(P(10, 14, "Unexpected scalar at node end"))),
        Case("[a, b]: c\n{x: 1}: d\n", listOf()),
        Case("[a,\nb]: c\n", listOf(P(0, 3, "Implicit keys need to be on a single line"))),
        Case("[[a, b]: c, d]\n", listOf()),
        Case("[a\n: b]\n", listOf()),
    )

    @Test
    fun everyCasesProblemsAreVsCodes() {
        for (case in cases) {
            val expected = case.problems.map { it.toString() }
            val label = case.text.replace("\n", "\\n").replace("\r", "\\r")
            for (flushAt in listOf(Int.MAX_VALUE, 3)) {
                val found = YamlChecks.problems(case.text, flushAt = flushAt).map {
                    P(it.start, it.end, it.message).also { p -> assertTrue(it.error, "$p is no error") }.toString()
                }
                assertEquals(expected, found, "problems (flushAt=$flushAt) of $label")
            }
            val buffer = ditto.ide.code.TextBuffer(case.text)
            val linesText = ditto.ide.code.LinesText(buffer.snapshot(), buffer.length)
            val expectedNormalized = if ('\r' in case.text) {
                YamlChecks.problems(buffer.text, flushAt = Int.MAX_VALUE).map { P(it.start, it.end, it.message).toString() }
            } else {
                expected
            }
            val fromLines = YamlChecks.problems(linesText, flushAt = 3).map { P(it.start, it.end, it.message).toString() }
            assertEquals(expectedNormalized, fromLines, "LinesText problems of $label")
        }
    }

    @Test
    fun streamingMatchesNonStreamingAcrossLargeMapsSequencesAndNestedCollections() {
        val yaml = buildString {
            append("header: ok\n")
            append("items:\n")
            for (i in 0 until 80) {
                append("  - id: $i\n")
                append("    name: item_$i\n")
                if (i == 42) append("    id: $i.0\n") // duplicate numeric key 42 === 42.0
            }
            append("flat:\n")
            for (i in 0 until 120) append("  k$i: $i\n")
            append("  k5: dup\n") // duplicate key across flushed batches
            append("  # trailing comment\n")
            append("header: dup_root\n") // duplicate root key after streamed child collection
        }
        val full = YamlChecks.problems(yaml, flushAt = Int.MAX_VALUE).map { P(it.start, it.end, it.message).toString() }
        val streamed = YamlChecks.problems(yaml, flushAt = 3).map { P(it.start, it.end, it.message).toString() }
        assertEquals(3, full.size, "expected 3 duplicate-key errors: $full")
        assertEquals(full, streamed, "streamed problems must match non-streamed exactly")

        // Cancelled LinesText job stops streaming cleanly via CancellationException.
        val job = kotlinx.coroutines.Job().apply { cancel() }
        val cancelledLines = ditto.ide.code.LinesText(ditto.ide.code.TextBuffer(yaml).snapshot(), yaml.length, job)
        kotlin.test.assertFailsWith<kotlinx.coroutines.CancellationException> {
            YamlChecks.problems(cancelledLines, flushAt = 3)
        }
    }
}
