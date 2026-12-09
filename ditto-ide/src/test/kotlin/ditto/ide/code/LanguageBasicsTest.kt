package ditto.ide.code

import ditto.ide.code.languages.DelimitedLanguage
import ditto.ide.code.languages.JsonLanguage
import ditto.ide.code.languages.KotlinLanguage
import ditto.ide.code.languages.MarkdownLanguage
import ditto.ide.code.languages.RustLanguage
import ditto.ide.code.languages.SlangLanguage
import ditto.ide.code.languages.TomlLanguage
import ditto.ide.code.languages.YamlLanguage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Every language the code editor knows has its basic interactions (IDE-32, docs/languages.md): its text coloured, Ctrl+/
 * commenting a line out and back in, brackets and quotes closed as they are typed, Enter indenting after an opener, and
 * its regions folding. Each reads a sample written as its files are.
 */
class LanguageBasicsTest {
    /**
     * A language's sample: its [text], whose first line Ctrl+/ comments; the [opener] Enter indents after; whether it
     * [folds]; and the fewest kinds of [colours] it is read in.
     */
    private class Sample(val text: String, val opener: String? = "{", val folds: Boolean = true, val colours: Int = 3)

    private val samples: Map<Language, Sample> = mapOf(
        KotlinLanguage to Sample("package a\n\nfun main() {\n    val greeting = \"hello\"\n    println(greeting)\n}\n"),
        RustLanguage to Sample("fn main() {\n    let greeting = \"hello\";\n    println!(\"{}\", greeting);\n}\n"),
        SlangLanguage to Sample("struct Light {\n    float3 colour;\n};\n\nfloat4 shade(Light light) {\n    return float4(light.colour, 1.0);\n}\n"),
        JsonLanguage to Sample("{\n  \"name\": \"ditto\",\n  \"tags\": [\n    \"code\",\n    1\n  ]\n}\n"),
        YamlLanguage to Sample("name: ditto\nsteps:\n  - run: build\n    with: 3\n", opener = ":"),
        TomlLanguage to Sample("[versions]\nkotlin = \"2.3.20\"\njvm = 21\n\n[libraries]\nstdlib = { module = \"org.jetbrains.kotlin:kotlin-stdlib\", version.ref = \"kotlin\" }\n", opener = "["),
        MarkdownLanguage to Sample("# Title\n\nSome *text* and `code`.\n\n## Part\n\n- one\n- two\n", opener = null),
        DelimitedLanguage.CSV to Sample("name,count\nditto,3\ncode,4\n", opener = null, folds = false, colours = 2),
        DelimitedLanguage.TSV to Sample("name\tcount\nditto\t3\n", opener = null, folds = false, colours = 2),
    )

    @Test
    fun everyLanguageHasASample() {
        assertEquals(Language.all.filter { it !== Language.PLAIN }.toSet(), samples.keys, "a sample for each language the editor knows")
    }

    @Test
    fun everyLanguagesTextIsColouredByItsKinds() {
        for ((language, sample) in samples) {
            val lexer = language.lexer()
            val keys = HashSet<Int>()
            var state = lexer.start
            for (line in sample.text.lines()) {
                val out = LineTokens()
                state = lexer.line(line, state, out)
                val tokens = out.toArray()
                for (i in tokens.indices step 3) keys += tokens[i + 2]
            }
            assertTrue(keys.size >= sample.colours, "$language colours its sample in ${keys.size} kinds, at least ${sample.colours}")
        }
    }

    @Test
    fun ctrlSlashCommentsTheLineOutAndBackIn() {
        for ((language, sample) in samples) {
            val editor = CodeEditor(sample.text, language)
            editor.selectOne(Place(0, 2))
            val first = editor.buffer.line(0)
            CodeActions.toggleComment(editor)
            val marker = language.lineComment ?: language.blockComment?.first
            if (marker == null) {
                assertEquals(first, editor.buffer.line(0), "$language has no comments: the line stays")
                continue
            }
            val line = editor.buffer.line(0)
            assertTrue(line.trimStart().startsWith(marker), "$language comments the line out: $line")
            language.blockComment?.takeIf { language.lineComment == null }?.let { (open, close) ->
                assertEquals("$open $first $close", line, "$language wraps the line in a block comment")
            }
            CodeActions.toggleComment(editor)
            assertEquals(first, editor.buffer.line(0), "$language comments it back in")
        }
    }

    @Test
    fun anOpeningBracketOrQuoteTypedClosesAndEnterIndentsAfterIt() {
        for ((language, sample) in samples) {
            val editor = CodeEditor("x\n", language)
            editor.selectOne(Place(0, 1))
            val pairs = language.brackets
            for (i in pairs.indices step 2) {
                editor.setText("x \n", EditKind.TYPING)
                editor.selectOne(Place(0, 2))
                CodeActions.type(editor, pairs[i].toString())
                assertEquals("x ${pairs[i]}${pairs[i + 1]}", editor.buffer.line(0), "$language closes ${pairs[i]}")
            }
            for (quote in language.quotes) {
                editor.setText("x \n", EditKind.TYPING)
                editor.selectOne(Place(0, 2))
                CodeActions.type(editor, quote.toString())
                assertEquals("x $quote$quote", editor.buffer.line(0), "$language closes $quote")
            }
            val opener = sample.opener ?: continue
            editor.setText("x = \n", EditKind.TYPING)
            editor.selectOne(Place(0, 4))
            CodeActions.type(editor, opener)
            CodeActions.newLine(editor)
            assertEquals(language.indent, editor.buffer.line(1).takeWhile { it == ' ' }, "$language indents after $opener")
        }
    }

    @Test
    fun everyLanguagesRegionsFold() {
        for ((language, sample) in samples) {
            val folding = language.folding
            if (!sample.folds) {
                assertEquals(null, folding, "$language has nothing to fold")
                continue
            }
            folding ?: fail("$language folds nothing")
            assertTrue(folding.regions(sample.text).isNotEmpty(), "$language folds its sample")
        }
    }
}
