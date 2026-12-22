package ditto.ide.code

import ditto.ide.code.languages.JsonLanguage
import ditto.ide.code.languages.KotlinLanguage
import ditto.ide.code.languages.RustLanguage
import ditto.ide.code.languages.TomlLanguage
import ditto.ide.code.languages.YamlLanguage
import ditto.ide.csv.DelimitedLanguage
import ditto.ide.markdown.MarkdownLanguage
import ditto.ide.slang.SlangLanguage

/** A text of each language the code editor knows, written as its files are, for the tests of what every language has. */
internal object LanguageSamples {
    /**
     * A language's sample: its [text], whose first line Ctrl+/ comments; the [opener] Enter indents after; whether it
     * [folds]; and the fewest kinds of [colours] it is read in.
     */
    class Sample(val text: String, val opener: String? = "{", val folds: Boolean = true, val colours: Int = 3)

    val all: Map<Language, Sample> = mapOf(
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
}
